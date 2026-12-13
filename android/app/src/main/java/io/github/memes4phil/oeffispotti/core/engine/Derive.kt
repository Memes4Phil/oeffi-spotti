package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.Status
import kotlinx.serialization.json.JsonObject

/** Names of the material facets (incident rules, section 3.3), in the order they are listed in an UPDATED event. */
object Facets {
    const val TEXT = "TEXT"
    const val SEVERITY = "SEVERITY"
    const val EFFECT = "EFFECT"
    const val EXPECTED_END = "EXPECTED_END"
    const val LINES = "LINES"
    const val FOLLOW_UP = "FOLLOW_UP"
    const val CATEGORY = "CATEGORY"
    const val PERIOD = "PERIOD"
    const val SCOPE = "SCOPE"

    /**
     * The instant inside an EXPECTED_END value. The values are "UNKNOWN", "NOT_FORESEEABLE" or "AT:" followed
     * by whole minutes since the epoch; null when the value carries no instant.
     */
    fun expectedEndInstant(value: String?): Long? = value?.substringAfter(':', "")?.toLongOrNull()?.let { it * Rules.MINUTE }
}

/** Step 6 of a poll: the facts of an incident come from its live parts. */
internal object Derive {
    /**
     * @param live the parts the incident is derived from (its open parts; for an incident that was first
     * seen already resolved, the parts it was seen with)
     * @param all every part of the incident the state holds
     */
    fun derive(inc: IncRec, live: List<PartRec>, all: List<PartRec>, t: Long, rules: Rules) {
        val messages = live.filter { it.type == PartType.MESSAGE }.sortedByDescending { it.key }
        val displays = live.filter { it.type == PartType.DISPLAY }.sortedBy { it.key }
        val single = live.firstOrNull { it.type == PartType.HIM || it.type == PartType.DEVICE }
        val message = messages.firstOrNull()
        val him = single?.takeIf { it.type == PartType.HIM }
        val device = single?.takeIf { it.type == PartType.DEVICE }

        // Severity is the highest of the live parts; ties: the earlier table row, then the smaller key.
        val top = live.sortedWith(
            compareByDescending<PartRec> { it.facts.severity.ordinal }.thenBy { it.facts.effectRow }.thenBy { it.key },
        ).first()
        inc.prevStatus = inc.status
        inc.severity = top.facts.severity
        inc.effect = top.facts.effect
        inc.effectRule = top.facts.effectRule

        val lines = LinkedHashMap<String, LineRef>()
        for (p in messages) for (l in p.facts.lines) lines[l.name] = l
        for (p in displays) {
            val label = p.facts.label ?: continue
            if (!lines.containsKey(label)) lines[label] = LineRef(p.facts.lineId?.takeIf { it != 0 }, label, null)
        }
        for (p in live) if (p.type == PartType.DEVICE) for (l in p.facts.lines) lines[l.name] = l
        inc.lines = lines.values.sortedBy { it.name }
        inc.stops = live.flatMap { it.facts.stops }.distinct().sorted()
        inc.stations = him?.facts?.stations.orEmpty()
        inc.stationNames = him?.facts?.stationNames ?: inc.stationNames

        inc.category = when {
            messages.isNotEmpty() -> if (messages.all { it.facts.category == Category.WORKS }) Category.WORKS else Category.DISRUPTION
            single != null -> single.facts.category
            else -> if (displays.all { it.facts.category == Category.WORKS }) Category.WORKS else Category.DISRUPTION
        }
        inc.scope = him?.facts?.scope ?: Scope.LOCAL
        inc.cause = (message ?: single ?: displays.first()).facts.cause
        inc.causeRaw = (message ?: single)?.facts?.causeRaw

        // Title: the live message, else the single part, else the last message title, else "<labels>: <cause line>".
        if (message?.facts?.title != null) inc.messageTitle = message.facts.title
        inc.title = message?.facts?.title
            ?: single?.facts?.title
            ?: single?.facts?.station
            ?: inc.messageTitle
            ?: displays.firstOrNull()?.let { first ->
                if (first.facts.label != null) {
                    "${inc.lines.joinToString(", ") { it.name }}: ${first.facts.causeText.orEmpty()}"
                } else {
                    first.facts.normText.orEmpty().substringBefore('\n')
                }
            }
            ?: inc.title
        val textPart = message ?: single ?: displays.first()
        inc.text = SourceText(
            title = if (textPart.type == PartType.DISPLAY) null else textPart.facts.title,
            body = textPart.facts.body,
            headRawId = textPart.facts.headRawId,
        )
        inc.followUp = maxOf(inc.followUp, all.filter { it.type == PartType.MESSAGE }.maxOfOrNull { it.facts.followUp } ?: 0)
        inc.extra = single?.facts?.extra ?: JsonObject(emptyMap())

        // Times. The start of the control-centre message; once the incident had a message its start stays when the
        // message leaves (like the title). Without a message: the earliest start ever seen on a display copy, so the
        // start never moves later when the text with the earliest start leaves.
        val hadMessage = all.any { it.type == PartType.MESSAGE }
        inc.statedStart = message?.facts?.statedStart
            ?: single?.facts?.statedStart
            ?: inc.statedStart.takeIf { hadMessage }
            ?: (live.mapNotNull { it.facts.statedStart } + listOfNotNull(inc.statedStart)).minOrNull()
        inc.sourceCreated = if (him != null) {
            him.facts.sourceCreated ?: inc.sourceCreated
        } else {
            inc.sourceCreated ?: messages.firstNotNullOfOrNull { it.facts.sourceCreated }
        }
        inc.periodEnd = him?.facts?.periodEnd
        val start = inc.statedStart
        inc.status = if (start != null && start > t + rules.plannedLeadMs) Status.PLANNED else Status.ACTIVE

        // Expected end: the message, else the single part, else the latest clock time of a display text.
        inc.expectedEnd = when {
            message != null && message.facts.expectedEnd.kind != ExpectedEndKind.UNKNOWN -> message.facts.expectedEnd
            single != null -> single.facts.expectedEnd
            else -> displays.map { it.facts.expectedEnd }.filter { it.kind == ExpectedEndKind.AT && it.at != null }.maxByOrNull { it.at!! }
                ?: ExpectedEnd.UNKNOWN
        }
        inc.displayUntil = displays.mapNotNull { it.facts.displayUntil }.maxOrNull()

        // Long-running.
        val period = maxOf(0L, live.maxOf { it.facts.periodMs })
        inc.longRunning = if (inc.category == Category.FACILITY && device != null) {
            val end = device.facts.expectedEnd
            device.facts.construction || (end.kind == ExpectedEndKind.AT && end.at != null && end.at - inc.firstSeen >= rules.longRunningMs)
        } else {
            inc.category != Category.DISRUPTION && period >= rules.longRunningMs
        }

        // The material facets.
        val facets = LinkedHashMap<String, String>()
        (message?.facts?.textHash ?: him?.facts?.textHash)?.let { facets[Facets.TEXT] = it }
        facets[Facets.SEVERITY] = inc.severity.name
        facets[Facets.EFFECT] = inc.effect.name
        facets[Facets.EXPECTED_END] = expectedEndFacet(inc.expectedEnd)
        if (inc.kind == Kind.LINE) {
            facets[Facets.LINES] = inc.lines.joinToString(",") { it.name }
            facets[Facets.FOLLOW_UP] = inc.followUp.toString()
        }
        facets[Facets.CATEGORY] = inc.category.name
        if (him != null) {
            facets[Facets.PERIOD] = him.facts.periodSig.orEmpty()
            facets[Facets.SCOPE] = him.facts.scopeSig.orEmpty()
        }
        inc.facets = facets
    }

    /** The kind, and the instant as whole minutes since the epoch: "UNKNOWN", "NOT_FORESEEABLE", "AT:29951771". */
    fun expectedEndFacet(end: ExpectedEnd): String {
        val at = end.at ?: return end.kind.name
        return end.kind.name + ":" + Math.floorDiv(at, Rules.MINUTE)
    }

    /**
     * The facets that differ materially. TEXT counts only when both states have a text; a change of the
     * expected end to UNKNOWN is never listed.
     */
    fun diff(before: Map<String, String>?, after: Map<String, String>): List<String> {
        if (before == null) return emptyList()
        return after.keys.filter { key ->
            val old = before[key]
            val new = after[key]
            when {
                old == new -> false
                key == Facets.TEXT && (old == null || new == null) -> false
                key == Facets.EXPECTED_END && new == ExpectedEndKind.UNKNOWN.name -> false
                key == Facets.LINES && onlyNamesLearned(old, new) -> false
                else -> true
            }
        }
    }

    private val PLACEHOLDER = Regex("^#[0-9]+$")

    /**
     * True when the only difference is that "#<lineId>" labels got their names from the line table: as many
     * placeholders left as names came, and nothing else changed. Learning a name is not news.
     */
    fun onlyNamesLearned(old: String?, new: String?): Boolean {
        if (old == null || new == null) return false
        val before = old.split(',').filter { it.isNotEmpty() }
        val after = new.split(',').filter { it.isNotEmpty() }
        val gone = before - after.toSet()
        val came = after - before.toSet()
        return gone.isNotEmpty() && gone.all { PLACEHOLDER.matches(it) } && came.size == gone.size
    }
}
