package io.github.memes4phil.oeffispotti.core.json

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.BoardRow
import io.github.memes4phil.oeffispotti.core.model.End
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Part
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.SourceRef
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.core.text.Normalize
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The fixed serialization of the golden files, so that two implementations in two languages can agree
 * byte for byte: UTF-8, LF, two-space indent, keys in model order, nulls written, instants as ISO-8601
 * with milliseconds and the local offset, lists without meaningful order sorted, strings escaped as
 * ECMAScript's JSON.stringify does. A text ends with one line feed.
 *
 * Deliberately left out: the content hash of a raw item (it only has to be stable inside one
 * implementation) and what is no function of the log (rules for freshness, notification times).
 */
open class GoldenJson(private val zone: ZoneId = ZoneId.of(Rules.ZONE)) {
    /** incidents.json: all incidents, sorted by id. */
    fun incidents(incidents: List<Incident>): String = encode(JsonArray(incidents.sortedBy { it.id }.map { incident(it) }))

    /** events.json: the feed events in the order they were written. */
    fun events(events: List<FeedEvent>): String = encode(JsonArray(events.map { event(it) }))

    /** log.json: the raw changes in the order of the polls, inside a poll by raw id. */
    fun log(changes: List<RawChange>): String = encode(
        JsonArray(
            changes.sortedWith(compareBy<RawChange> { it.pollId }.thenBy { it.rawId }).map { change ->
                obj(
                    "poll" to JsonPrimitive(change.pollId),
                    "source" to JsonPrimitive(change.source.token),
                    "rawId" to JsonPrimitive(change.rawId),
                    "change" to JsonPrimitive(change.change.name),
                )
            },
        ),
    )

    /**
     * health.json: outcome and reason token of every poll (also skipped and cancelled ones), and the state
     * at the end of every source that was polled at all.
     */
    fun health(polls: List<PollRecord>, sources: List<SourceState>): String {
        val polled = polls.map { it.source }.toSet()
        return encode(
            obj(
                "polls" to JsonArray(
                    polls.map { poll ->
                        obj(
                            "pollId" to JsonPrimitive(poll.id),
                            "at" to instant(poll.at),
                            "source" to JsonPrimitive(poll.source.token),
                            "outcome" to JsonPrimitive(poll.outcome.name),
                            "why" to JsonPrimitive(poll.why),
                            "itemCount" to number(poll.itemCount),
                            "changed" to JsonPrimitive(poll.changed),
                        )
                    },
                ),
                "sources" to JsonArray(sources.filter { it.source in polled }.sortedBy { it.source.token }.map { sourceState(it) }),
            ),
        )
    }

    /** board.json: sections and rows as the display functions build them. */
    fun board(model: BoardModel): String = encode(
        obj(
            "asOf" to instant(model.asOf),
            "sections" to JsonArray(
                model.sections.map { section ->
                    obj(
                        "id" to JsonPrimitive(section.id.name),
                        "incidentCount" to JsonPrimitive(section.incidentCount),
                        "rows" to JsonArray(section.rows.map { boardRow(it) }),
                        "stations" to JsonArray(
                            section.stations.map { group ->
                                obj(
                                    "station" to JsonPrimitive(group.station),
                                    "operator" to JsonPrimitive(group.operator.name),
                                    "lifts" to JsonArray(group.lifts.map { boardRow(it) }),
                                    "escalators" to JsonArray(group.escalators.map { boardRow(it) }),
                                )
                            },
                        ),
                    )
                },
            ),
            "lineStatus" to JsonArray(
                model.lineStatus.map { status ->
                    obj(
                        "line" to line(status.line),
                        "worst" to JsonPrimitive(status.worst.name),
                        "incidentIds" to strings(status.incidentIds),
                    )
                },
            ),
            "hiddenCount" to JsonPrimitive(model.hiddenCount),
        ),
    )

    fun incident(i: Incident): JsonObject = obj(
        "id" to JsonPrimitive(i.id),
        "key" to JsonPrimitive(i.key),
        "rulesVersion" to JsonPrimitive(i.rulesVersion),
        "operator" to JsonPrimitive(i.operator.name),
        "kind" to JsonPrimitive(i.kind.name),
        "category" to JsonPrimitive(i.category.name),
        "status" to JsonPrimitive(i.status.name),
        "longRunning" to JsonPrimitive(i.longRunning),
        "scope" to JsonPrimitive(i.scope.name),
        "cause" to JsonPrimitive(i.cause.name),
        "causeRaw" to (i.causeRaw ?: JsonNull),
        "effect" to JsonPrimitive(i.effect.name),
        "effectRule" to string(i.effectRule),
        "severity" to JsonPrimitive(i.severity.name),
        "title" to JsonPrimitive(i.title),
        "lines" to JsonArray(i.lines.sortedBy { it.name }.map { line(it) }),
        "stops" to JsonArray(i.stops.sorted().map { JsonPrimitive(it) }),
        "stations" to JsonArray(
            i.stations.sortedBy { it.extId }.map { obj("extId" to JsonPrimitive(it.extId), "inVienna" to JsonPrimitive(it.inVienna)) },
        ),
        "activePeriod" to obj("start" to instant(i.activePeriod.start), "end" to instant(i.activePeriod.end)),
        "expectedEnd" to expectedEnd(i.expectedEnd),
        "displayUntil" to instant(i.displayUntil),
        "followUp" to JsonPrimitive(i.followUp),
        "text" to text(i.text),
        "parts" to JsonArray(i.parts.sortedWith(compareBy<Part> { it.key }.thenBy { it.id }).map { part(it) }),
        "sources" to JsonArray(
            i.sources.sortedWith(compareBy<SourceRef> { it.rawId }.thenBy { it.firstSeen }.thenBy { it.part }).map { source(it) },
        ),
        "times" to obj(
            "statedStart" to instant(i.times.statedStart),
            "sourceCreated" to instant(i.times.sourceCreated),
            "firstSeen" to instant(i.times.firstSeen),
            "notified" to instant(i.times.notified),
        ),
        "firstSeenDetail" to obj(
            "kind" to JsonPrimitive(i.firstSeenDetail.kind.name),
            "previousOkPoll" to instant(i.firstSeenDetail.previousOkPoll),
            "pollGapMs" to number(i.firstSeenDetail.pollGapMs),
        ),
        "end" to end(i.end),
        "extra" to i.extra,
        "timeline" to JsonArray(i.timeline.map { timelineEntry(it) }),
    )

    fun part(p: Part): JsonObject = obj(
        "id" to JsonPrimitive(p.id),
        "key" to JsonPrimitive(p.key),
        "type" to JsonPrimitive(p.type.name),
        "link" to obj(
            "rule" to JsonPrimitive(p.link.rule.name),
            "pollAt" to instant(p.link.pollAt),
            "evidence" to (p.link.evidence ?: JsonNull),
        ),
        "open" to JsonPrimitive(p.open),
        "line" to string(p.line),
        "text" to (p.text?.let { text(it) } ?: JsonNull),
        "category" to JsonPrimitive(p.category.name),
        "effect" to JsonPrimitive(p.effect.name),
        "effectRule" to string(p.effectRule),
        "severity" to JsonPrimitive(p.severity.name),
        "stops" to JsonArray(p.stops.sorted().map { JsonPrimitive(it) }),
        "copies" to JsonPrimitive(p.copies),
        "statedStart" to instant(p.statedStart),
        "displayUntil" to instant(p.displayUntil),
        "firstSeen" to instant(p.firstSeen),
        "lastSeen" to instant(p.lastSeen),
        "firstAbsent" to instant(p.firstAbsent),
        "end" to (
            p.end?.let { obj("at" to instant(it.at), "evidence" to JsonPrimitive(it.evidence.name), "statedEnd" to instant(it.statedEnd)) }
                ?: JsonNull
            ),
    )

    fun event(e: FeedEvent): JsonObject = obj(
        "id" to JsonPrimitive(e.id),
        "at" to instant(e.at),
        "pollId" to JsonPrimitive(e.pollId),
        "type" to JsonPrimitive(e.type.name),
        "source" to JsonPrimitive(e.source.token),
        "incidentId" to string(e.incidentId),
        "kind" to string(e.kind?.name),
        "category" to string(e.category?.name),
        "severity" to string(e.severity?.name),
        "audience" to JsonPrimitive(e.audience.name),
        "catchUp" to JsonPrimitive(e.catchUp),
        "wouldNotify" to JsonPrimitive(e.wouldNotify),
        "notifiedAt" to instant(e.notifiedAt),
        "title" to string(e.title),
        "lines" to strings(e.lines),
        "detail" to e.detail,
    )

    fun sourceState(s: SourceState): JsonObject = obj(
        "source" to JsonPrimitive(s.source.token),
        "seeded" to JsonPrimitive(s.seeded),
        "lastAttemptAt" to instant(s.lastAttemptAt),
        "lastOkAt" to instant(s.lastOkAt),
        "outcome" to string(s.outcome?.name),
        "why" to string(s.why.takeIf { s.outcome != null }),
        "consecutiveFails" to JsonPrimitive(s.consecutiveFails),
        "down" to JsonPrimitive(s.down),
        "lastItemCount" to number(s.lastItemCount.takeIf { s.lastOkAt != null }),
        "prevCounts" to JsonObject(s.prevCounts.toSortedMap().mapValues { JsonPrimitive(it.value) }),
        "holds" to JsonObject(s.holds.toSortedMap().mapValues { JsonPrimitive(it.value) }),
    )

    fun boardRow(r: BoardRow): JsonObject = obj(
        "rowId" to JsonPrimitive(r.rowId),
        "incidentIds" to strings(r.incidentIds),
        "operator" to JsonPrimitive(r.operator.name),
        "kind" to JsonPrimitive(r.kind.name),
        "lines" to JsonArray(r.lines.map { line(it) }),
        "title" to JsonPrimitive(r.title),
        "severity" to JsonPrimitive(r.severity.name),
        "effect" to JsonPrimitive(r.effect.name),
        "effectRule" to string(r.effectRule),
        "status" to JsonPrimitive(r.status.name),
        "scope" to JsonPrimitive(r.scope.name),
        "since" to instant(r.since),
        "expectedEnd" to expectedEnd(r.expectedEnd),
        "displayUntil" to instant(r.displayUntil),
        "stopCount" to JsonPrimitive(r.stopCount),
        "firstSeenKind" to JsonPrimitive(r.firstSeenKind.name),
    )

    private fun source(s: SourceRef): JsonObject = obj(
        "feed" to JsonPrimitive(s.feed),
        "category" to JsonPrimitive(s.category),
        "rawId" to JsonPrimitive(s.rawId),
        "part" to JsonPrimitive(s.part),
        "role" to JsonPrimitive(s.role),
        "n" to JsonPrimitive(s.n),
        "firstSeen" to instant(s.firstSeen),
        "lastSeen" to instant(s.lastSeen),
        "present" to JsonPrimitive(s.present),
    )

    private fun timelineEntry(e: TimelineEntry): JsonObject = obj(
        "at" to instant(e.at),
        "type" to JsonPrimitive(e.type),
        "rawId" to string(e.rawId),
        "part" to string(e.part),
        "n" to number(e.n),
        "sourceAt" to instant(e.sourceAt),
        "rule" to string(e.rule),
        "evidence" to string(e.evidence),
        "facets" to (e.facets?.let { strings(it) } ?: JsonNull),
        "text" to (e.text?.let { text(it) } ?: JsonNull),
    )

    private fun end(e: End?): JsonElement = if (e == null) {
        JsonNull
    } else {
        obj(
            "confirmedAt" to instant(e.confirmedAt),
            "evidence" to JsonPrimitive(e.evidence.name),
            "statedEnd" to instant(e.statedEnd),
            "lastSeen" to instant(e.lastSeen),
            "firstAbsent" to instant(e.firstAbsent),
        )
    }

    private fun expectedEnd(e: ExpectedEnd): JsonObject = obj(
        "kind" to JsonPrimitive(e.kind.name),
        "at" to instant(e.at),
        "precision" to string(e.precision?.name),
        "from" to string(e.from),
        "raw" to string(e.raw),
    )

    private fun text(t: SourceText): JsonObject =
        obj("lang" to JsonPrimitive(t.lang), "title" to string(t.title), "body" to string(t.body), "headRawId" to JsonPrimitive(t.headRawId))

    private fun line(l: LineRef): JsonObject = obj("id" to number(l.id), "name" to JsonPrimitive(l.name), "type" to string(l.type))

    /** An instant as ISO-8601 with milliseconds and offset; JSON null for an absent one. */
    fun instant(at: Long?): JsonElement = if (at == null) JsonNull else JsonPrimitive(SourceTime.iso(at, zone))

    private fun string(value: String?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

    private fun number(value: Number?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

    private fun strings(values: List<String>): JsonArray = JsonArray(values.map { JsonPrimitive(it) })

    private fun obj(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(linkedMapOf(*pairs))

    /** The serialization with the offsets of Vienna: `GoldenJson.incidents(list)`. Another zone: `GoldenJson(zone)`. */
    companion object : GoldenJson() {
        /** The text of a JSON value in the fixed format; equal to JSON.stringify(value, null, 2) plus a line feed. */
        fun encode(element: JsonElement): String = StringBuilder().also {
            write(element, 0, it)
            it.append('\n')
        }.toString()

        private fun write(element: JsonElement, depth: Int, out: StringBuilder) {
            when (element) {
                is JsonNull -> out.append("null")
                is JsonPrimitive -> if (element.isString) Normalize.quote(element.content, out) else out.append(element.content)
                is JsonArray -> {
                    if (element.isEmpty()) {
                        out.append("[]")
                        return
                    }
                    out.append("[\n")
                    element.forEachIndexed { index, item ->
                        if (index > 0) out.append(",\n")
                        indent(depth + 1, out)
                        write(item, depth + 1, out)
                    }
                    out.append('\n')
                    indent(depth, out)
                    out.append(']')
                }
                is JsonObject -> {
                    if (element.isEmpty()) {
                        out.append("{}")
                        return
                    }
                    out.append("{\n")
                    var first = true
                    for ((key, value) in element) {
                        if (!first) out.append(",\n")
                        first = false
                        indent(depth + 1, out)
                        Normalize.quote(key, out)
                        out.append(": ")
                        write(value, depth + 1, out)
                    }
                    out.append('\n')
                    indent(depth, out)
                    out.append('}')
                }
            }
        }

        private fun indent(depth: Int, out: StringBuilder) {
            repeat(depth) { out.append("  ") }
        }
    }
}
