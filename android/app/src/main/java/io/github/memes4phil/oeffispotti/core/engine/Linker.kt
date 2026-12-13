package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Status
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Incident rules, section 2.3: a new part joins an existing incident when a link rule matches. Candidates are the open
 * incidents of the same source, and only parts present in the current poll count: a part that is merely
 * held over an absence never attracts a link. One exception: L2 also counts a display text that became absent
 * in this very poll (and was seen within the gap split), so that an edited text (new text, new key) continues its
 * incident. A rule matches only when exactly one incident qualifies.
 */
internal object Linker {
    class Hit(val incident: IncRec, val rule: LinkRule, val evidence: JsonObject)

    /**
     * @param t the time of the current poll
     * @param gapSplitMs a text absent for the first time counts for L2 only when it was seen no longer ago than this
     */
    fun find(part: PartRec, state: EngineState, t: Long, gapSplitMs: Long): Hit? {
        // An incident whose part reopened in this poll is open again, although its status is derived only after linking.
        val open = state.incidents.values.filter { incident ->
            incident.source == part.source && (incident.status != Status.RESOLVED || state.partsOf(incident).any { it.open })
        }
        fun present(incident: IncRec, type: PartType): List<PartRec> = state.partsOf(incident).filter {
            it !== part && it.open && it.presentNow && it.type == type && (type != PartType.MESSAGE || it.facts.live)
        }

        /** A live message part in the sense of section 3.2 step 6: open, and present and live or held over one absence. */
        fun hasLiveMessage(incident: IncRec): Boolean =
            state.partsOf(incident).any { it !== part && it.open && it.type == PartType.MESSAGE && it.facts.live }

        val facts = part.facts
        val label = facts.label
        if (part.type == PartType.DISPLAY && label != null) {
            val text = facts.normText.orEmpty().lowercase()
            // L1: the display text names the reason of a live message on its line.
            var by = "reason"
            val named = open.filter { incident ->
                present(incident, PartType.MESSAGE).any { m ->
                    val reason = m.facts.reasonName?.lowercase()
                    val tail = m.facts.titleTail?.lowercase()
                    val byReason = !reason.isNullOrEmpty() && text.contains(reason)
                    val byTitle = !tail.isNullOrEmpty() && text.contains(tail)
                    val hit = m.facts.lines.any { it.name == label } && (byReason || byTitle)
                    if (hit) by = if (byReason) "reason" else "title"
                    hit
                }
            }
            if (named.size == 1) {
                return Hit(named[0], LinkRule.L1, JsonObject(linkedMapOf("line" to JsonPrimitive(label), "by" to JsonPrimitive(by))))
            }
            // L1G: a generic text joins the only open disruption with a live message on its line.
            if (named.isEmpty() && facts.generic && facts.category == Category.DISRUPTION) {
                val any = open.filter { incident ->
                    incident.category == Category.DISRUPTION &&
                        present(incident, PartType.MESSAGE).any { m -> m.facts.lines.any { it.name == label } }
                }
                if (any.size == 1) {
                    return Hit(
                        any[0], LinkRule.L1G,
                        JsonObject(linkedMapOf("line" to JsonPrimitive(label), "by" to JsonPrimitive("only_message_on_line"))),
                    )
                }
            }
            // L2: display texts of one line and cause; a text that became absent in this very poll counts too
            // (first absence now), so that the source editing its text does not write NEW and ENDED. Not after a
            // blind gap: a text last seen longer ago than the gap split left at some time during the gap.
            fun sameText(k: PartRec) = k !== part && k.open && k.type == PartType.DISPLAY &&
                k.facts.label == label && k.facts.causeSlug == facts.causeSlug
            fun absentNow(k: PartRec) = k.miss == 1 && k.firstAbsent == t && t - k.lastSeen <= gapSplitMs
            val same = open.filter { incident -> state.partsOf(incident).any { sameText(it) && (it.presentNow || absentNow(it)) } }
            if (same.size == 1) {
                val evidence = linkedMapOf<String, JsonElement>("line" to JsonPrimitive(label), "cause" to JsonPrimitive(facts.causeSlug.orEmpty()))
                // The link row says why: the only matching text is the one that became absent in this poll.
                if (state.partsOf(same[0]).none { sameText(it) && it.presentNow }) evidence["via"] = JsonPrimitive("absent")
                return Hit(same[0], LinkRule.L2, JsonObject(evidence))
            }
            return null
        }
        if (part.type == PartType.MESSAGE && facts.live) {
            // L3: the message arrives after its display texts.
            val names = facts.lines.map { it.name }
            val reason = facts.reasonName?.lowercase()
            val tail = facts.titleTail?.lowercase()
            val candidates = open.filter { incident ->
                !hasLiveMessage(incident) && present(incident, PartType.DISPLAY).any { k ->
                    val text = k.facts.normText.orEmpty().lowercase()
                    k.facts.label in names && (
                        (!reason.isNullOrEmpty() && text.contains(reason)) ||
                            (!tail.isNullOrEmpty() && text.contains(tail)) ||
                            (k.facts.generic && k.facts.category == Category.DISRUPTION)
                        )
                }
            }
            if (candidates.size == 1) {
                return Hit(
                    candidates[0], LinkRule.L3,
                    JsonObject(
                        linkedMapOf(
                            "lines" to JsonArray(names.map { JsonPrimitive(it) }),
                            "reason" to (facts.reasonName?.let { JsonPrimitive(it) } ?: JsonNull),
                        ),
                    ),
                )
            }
        }
        return null
    }
}
