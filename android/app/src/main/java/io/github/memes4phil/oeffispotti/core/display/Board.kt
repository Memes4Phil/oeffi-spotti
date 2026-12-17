package io.github.memes4phil.oeffispotti.core.display

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.source.RawCategory
import io.github.memes4phil.oeffispotti.core.source.text
import io.github.memes4phil.oeffispotti.core.text.CauseWords
import io.github.memes4phil.oeffispotti.core.text.Normalize

/**
 * Incident rules, section 2.6: the board is a pure function of the open incidents. It can change at any time without
 * touching stored data.
 */
object Board {
    /** What a PARTIAL answer must not lack for the list of line disruptions to be trusted. */
    private val LINE_CATEGORIES = setOf(RawCategory.MESSAGE, RawCategory.DISPLAY, RawCategory.HIM, "cap")

    private val U_LINE = Regex("^U([0-9]+)$")
    private val NUMBERED = Regex("^([0-9]+)([A-Z]?)$")
    private val LETTER = Regex("^[A-Z]$")
    private val NIGHT = Regex("^N([0-9]+)$")

    /**
     * @param open the incidents to show. Resolved incidents and incidents with scope ELSEWHERE are left
     * out without being counted, and so are those of [goneAfterPause]
     * @param hiddenCount the number of stored open incidents that are hidden (scope ELSEWHERE)
     * @param stationNames ÖBB station id to name, for the station groups
     */
    fun build(
        open: List<Incident>,
        health: List<SourceHealth>,
        hiddenCount: Int,
        now: Long,
        stationNames: Map<String, String> = emptyMap(),
        rules: Rules = Rules.V1,
    ): BoardModel {
        // Sort: severity descending, then stated start descending (unknown last), then id.
        val bySection = open.filterNot { goneAfterPause(it, rules) }.sortedWith(INCIDENT_ORDER).groupBy { section(it, now, rules) }
        val sections = SectionId.entries.map { id ->
            val incidents = bySection[id].orEmpty()
            if (id == SectionId.FACILITIES) {
                BoardSection(id, incidents.size, emptyList(), stations(incidents, stationNames))
            } else {
                BoardSection(id, incidents.size, rows(incidents), emptyList())
            }
        }
        val affected = (bySection[SectionId.NOW].orEmpty() + bySection[SectionId.PLANNED].orEmpty()).filter { it.status == Status.ACTIVE }
        return BoardModel(
            asOf = now,
            sections = sections,
            lineStatus = lineStatus(affected),
            hiddenCount = hiddenCount,
            allFresh = SourceId.entries.all { id -> health.firstOrNull { it.source == id }?.let { fresh(it, now, rules) } ?: false },
        )
    }

    /**
     * The engine ends a part only at the second good answer without it. That bridges a short dropout, but after a
     * pause the first answer would show what ended hours ago as current. So an incident is left out when the newest
     * good answer lists none of its open parts and each was last seen longer ago than the freshness limit.
     */
    private fun goneAfterPause(incident: Incident, rules: Rules): Boolean {
        val live = incident.parts.filter { it.open }
        return live.isNotEmpty() && live.all { part -> part.firstAbsent?.let { it - part.lastSeen > rules.boardFreshMs } ?: false }
    }

    /** The section of an incident; null when it is shown nowhere (resolved, or outside Vienna). */
    fun section(incident: Incident, now: Long, rules: Rules = Rules.V1): SectionId? = when {
        incident.status == Status.RESOLVED || incident.scope == Scope.ELSEWHERE -> null
        incident.category == Category.FACILITY -> SectionId.FACILITIES
        incident.category == Category.DISRUPTION -> SectionId.NOW
        // Works that were first seen long ago count as long-running even when the source states no period.
        incident.longRunning || now - incident.times.firstSeen >= rules.longRunningMs -> SectionId.LONG_RUNNING
        else -> SectionId.PLANNED
    }

    /**
     * A source is fresh when its last request gave a good answer that lacks no line category, the source
     * is not marked down, and the last good answer is not older than the freshness limit.
     */
    fun fresh(health: SourceHealth, now: Long, rules: Rules = Rules.V1): Boolean =
        !health.down && health.lastOkAt > 0 && now - health.lastOkAt <= rules.boardFreshMs &&
            (health.outcome == "OK" || health.outcome == "PARTIAL") && health.partial.none { it in LINE_CATEGORIES }

    private val INCIDENT_ORDER: Comparator<Incident> =
        compareByDescending<Incident> { it.severity.ordinal }
            .thenBy { if (it.times.statedStart == null) 1 else 0 }
            .thenByDescending { it.times.statedStart ?: 0L }
            .thenBy { it.id }

    /**
     * Row fold: incidents whose live parts are all display texts and whose sets of text hashes are equal
     * form one row with all their line badges. The rows keep the order of [incidents]; a folded row stands
     * where its first incident stands and takes severity, effect and expected end from it.
     */
    private fun rows(incidents: List<Incident>): List<BoardRow> {
        val groups = LinkedHashMap<String, MutableList<Incident>>()
        for (incident in incidents) {
            val live = incident.parts.filter { it.open }
            val key = if (live.isNotEmpty() && live.all { it.type == PartType.DISPLAY }) {
                "T:" + live.map { Normalize.textHash(it.text?.body) }.distinct().sorted().joinToString("+")
            } else {
                "I:" + incident.id
            }
            groups.getOrPut(key) { ArrayList() } += incident
        }
        return groups.values.map { row(it) }
    }

    private fun row(group: List<Incident>): BoardRow {
        val first = group.first()
        val lines = LinkedHashMap<String, LineRef>()
        for (incident in group) for (line in incident.lines) if (!lines.containsKey(line.name)) lines[line.name] = line
        val sortedLines = lines.values.sortedBy { it.name }
        val title = if (group.size > 1 && sortedLines.isNotEmpty()) {
            val text = first.parts.filter { it.open && it.type == PartType.DISPLAY }.minByOrNull { it.key }?.text?.body
            "${sortedLines.joinToString(", ") { it.name }}: ${CauseWords.ofDisplay(Normalize.n1(text)).cause}"
        } else {
            first.title
        }
        val stops = group.flatMap { it.stops }.distinct().sorted()
        return BoardRow(
            rowId = first.id,
            incidentIds = group.map { it.id },
            operator = first.operator,
            kind = first.kind,
            lines = sortedLines,
            title = title,
            severity = first.severity,
            effect = first.effect,
            effectRule = first.effectRule,
            status = first.status,
            scope = first.scope,
            since = group.mapNotNull { it.times.statedStart }.minOrNull(),
            expectedEnd = first.expectedEnd,
            displayUntil = group.mapNotNull { it.displayUntil }.maxOrNull(),
            stopCount = stops.size,
            stops = stops,
            firstSeenKind = first.firstSeenDetail.kind,
        )
    }

    /** Lifts and escalators grouped by station; a station of each operator is its own group. */
    private fun stations(incidents: List<Incident>, stationNames: Map<String, String>): List<StationGroup> {
        val groups = LinkedHashMap<Pair<String, Operator>, MutableList<Incident>>()
        for (incident in incidents) {
            val station = if (incident.operator == Operator.WL) {
                incident.extra["station"].text() ?: incident.title
            } else {
                incident.stations.firstOrNull()?.extId?.let { stationNames[it] ?: it } ?: incident.id
            }
            groups.getOrPut(station to incident.operator) { ArrayList() } += incident
        }
        return groups.map { (key, list) ->
            val rows = list.map { row(listOf(it)) }
            StationGroup(
                station = key.first,
                operator = key.second,
                lifts = rows.filter { it.kind != Kind.ESCALATOR },
                escalators = rows.filter { it.kind == Kind.ESCALATOR },
            )
        }.sortedWith(compareBy<StationGroup> { it.station }.thenBy { it.operator.name })
    }

    /** One chip per line affected by an active incident; sorted by line name (see [LINE_ORDER] for a natural order). */
    private fun lineStatus(incidents: List<Incident>): List<LineStatus> {
        val refs = LinkedHashMap<String, LineRef>()
        val worst = HashMap<String, Severity>()
        val ids = HashMap<String, MutableList<String>>()
        for (incident in incidents.sortedBy { it.id }) {
            for (line in incident.lines) {
                if (!refs.containsKey(line.name)) refs[line.name] = line
                val before = worst[line.name]
                if (before == null || incident.severity > before) worst[line.name] = incident.severity
                ids.getOrPut(line.name) { ArrayList() } += incident.id
            }
        }
        return refs.values.sortedBy { it.name }.map { LineStatus(it, worst.getValue(it.name), ids.getValue(it.name)) }
    }

    /** U1 to U6, then numbered lines by number, then letter lines, then night lines, then the rest. */
    val LINE_ORDER: Comparator<LineRef> = compareBy<LineRef> { lineGroup(it.name) }.thenBy { lineNumber(it.name) }.thenBy { it.name }

    private fun lineGroup(name: String): Int = when {
        U_LINE.matches(name) -> 0
        NUMBERED.matches(name) -> 1
        LETTER.matches(name) -> 2
        NIGHT.matches(name) -> 3
        else -> 4
    }

    private fun lineNumber(name: String): Int =
        (U_LINE.find(name) ?: NUMBERED.find(name) ?: NIGHT.find(name))?.groupValues?.get(1)?.toIntOrNull() ?: 0
}
