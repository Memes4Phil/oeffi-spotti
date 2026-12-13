package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.End
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.FirstSeenDetail
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Link
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Part
import io.github.memes4phil.oeffispotti.core.model.PartEnd
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Period
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceRef
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.StationRef
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.core.model.Times
import io.github.memes4phil.oeffispotti.core.source.HimAdapter
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.core.source.WlAdapter
import kotlinx.serialization.json.JsonObject

internal class MemberRec(
    val rawId: String,
    var role: String,
    var n: Int,
    val firstSeen: Long,
    var lastSeen: Long,
    var present: Boolean,
    var contentHash: String,
) {
    fun toState() = MemberState(rawId, role, n, firstSeen, lastSeen, present, contentHash)
}

internal class PartRec(
    val id: String,
    val key: String,
    val type: PartType,
    val source: SourceId,
    val rawCategory: String,
    val firstSeen: Long,
    var facts: PartFacts,
) {
    var incidentId: String? = null
    var link: Link? = null
    var linkPollId: Long = 0
    var open: Boolean = true
    var miss: Int = 0
    var lastSeen: Long = firstSeen
    var firstAbsent: Long? = null
    var end: PartEnd? = null
    var minStart: Long? = null
    val members = LinkedHashMap<String, MemberRec>()

    /** False between the creation of a part and its first description. */
    var hasFacts = true

    // Valid during one poll only.
    var presentNow = false
    var missed = false
    var pending: MutableList<TimelineEntry>? = null

    fun text(): SourceText? = when (type) {
        PartType.MESSAGE, PartType.HIM -> SourceText(title = facts.title, body = facts.body, headRawId = facts.headRawId)
        PartType.DISPLAY -> SourceText(title = null, body = facts.body, headRawId = facts.headRawId)
        PartType.DEVICE -> SourceText(title = facts.station, body = facts.body, headRawId = facts.headRawId)
    }

    fun toPart() = Part(
        id = id, key = key, type = type,
        link = link ?: Link(LinkRule.FOUNDER, firstSeen, null),
        open = open,
        line = if (type == PartType.DISPLAY) facts.label else null,
        text = text(),
        category = facts.category, effect = facts.effect, effectRule = facts.effectRule, severity = facts.severity,
        stops = facts.stops, copies = facts.copies,
        statedStart = facts.statedStart,
        displayUntil = if (type == PartType.DISPLAY) facts.displayUntil else null,
        firstSeen = firstSeen, lastSeen = lastSeen, firstAbsent = firstAbsent, end = end,
    )

    fun toState() = PartState(
        part = toPart(),
        incidentId = incidentId.orEmpty(),
        source = source,
        rawCategory = rawCategory,
        missStreak = miss,
        members = members.values.sortedBy { it.rawId }.map { it.toState() },
        facts = facts,
        minStart = minStart,
        linkPollId = linkPollId,
    )

    fun copy(): PartRec = of(toState())

    companion object {
        fun of(state: PartState): PartRec {
            val p = state.part
            val rec = PartRec(p.id, p.key, p.type, state.source, state.rawCategory, p.firstSeen, state.facts)
            rec.incidentId = state.incidentId
            rec.link = p.link
            rec.linkPollId = state.linkPollId
            rec.open = p.open
            rec.miss = state.missStreak
            rec.lastSeen = p.lastSeen
            rec.firstAbsent = p.firstAbsent
            rec.end = p.end
            rec.minStart = state.minStart
            for (m in state.members) rec.members[m.rawId] = MemberRec(m.rawId, m.role, m.n, m.firstSeen, m.lastSeen, m.present, m.contentHash)
            return rec
        }
    }
}

internal class IncRec(
    val id: String,
    val key: String,
    val source: SourceId,
    val kind: Kind,
    val firstSeen: Long,
    val firstSeenDetail: FirstSeenDetail,
    var rulesVersion: Int,
) {
    val operator: Operator get() = source.operator
    val partIds = ArrayList<String>()
    var status: Status = Status.ACTIVE
    var category: Category = Category.DISRUPTION
    var longRunning = false
    var scope: Scope = Scope.LOCAL
    var cause: Cause = Cause.UNKNOWN_CAUSE
    var causeRaw: JsonObject? = null
    var effect: Effect = Effect.UNKNOWN_EFFECT
    var effectRule: String? = null
    var severity: Severity = Severity.INFO
    var title: String = ""
    var lines: List<LineRef> = emptyList()
    var stops: List<Int> = emptyList()
    var stations: List<StationRef> = emptyList()
    var statedStart: Long? = null
    var sourceCreated: Long? = null
    var notified: Long? = null
    var periodEnd: Long? = null
    var expectedEnd: ExpectedEnd = ExpectedEnd.UNKNOWN
    var displayUntil: Long? = null
    var followUp = 0
    var text: SourceText = SourceText(title = null, body = null, headRawId = "")
    var end: End? = null
    var extra: JsonObject = JsonObject(emptyMap())
    val timeline = ArrayList<TimelineEntry>()
    var facets: Map<String, String>? = null
    var announced = false
    var messageTitle: String? = null
    var stationNames: Map<String, String> = emptyMap()

    // Valid during one poll only.
    var createdPollId: Long = -1
    var prevStatus: Status? = null
    var timelineMark = 0

    fun toIncident(parts: List<PartRec>): Incident {
        val sorted = parts.sortedWith(compareBy<PartRec> { it.key }.thenBy { it.id })
        val sources = sorted.flatMap { part ->
            part.members.values.map { m ->
                SourceRef(
                    feed = if (part.source == SourceId.WL) WlAdapter.FEED else HimAdapter.FEED,
                    category = part.rawCategory, rawId = m.rawId, part = part.key, role = m.role, n = m.n,
                    firstSeen = m.firstSeen, lastSeen = m.lastSeen, present = m.present, contentHash = m.contentHash,
                )
            }
        }.sortedWith(compareBy<SourceRef> { it.rawId }.thenBy { it.firstSeen }.thenBy { it.part })
        // End as stated by the source: the period end of an ÖBB message, else the stated end the incident ended with.
        val statedPeriodEnd = periodEnd ?: end?.statedEnd
        return Incident(
            id = id, key = key, rulesVersion = rulesVersion, operator = operator, kind = kind, category = category, status = status,
            longRunning = longRunning, scope = scope, cause = cause, causeRaw = causeRaw, effect = effect, effectRule = effectRule,
            severity = severity, title = title, lines = lines, stops = stops, stations = stations,
            activePeriod = Period(statedStart, statedPeriodEnd),
            expectedEnd = expectedEnd, displayUntil = displayUntil, followUp = followUp, text = text,
            parts = sorted.map { it.toPart() },
            sources = sources,
            times = Times(statedStart, sourceCreated, firstSeen, notified),
            firstSeenDetail = firstSeenDetail, end = end, extra = extra, timeline = timeline.toList(),
        )
    }

    fun toState(parts: List<PartRec>, newTimeline: List<TimelineEntry> = emptyList()) = IncidentState(
        incident = toIncident(parts),
        source = source,
        announced = announced,
        facets = facets.orEmpty(),
        messageTitle = messageTitle,
        stationNames = stationNames,
        newTimeline = newTimeline,
    )

    companion object {
        fun of(state: IncidentState): IncRec {
            val i = state.incident
            val rec = IncRec(i.id, i.key, state.source, i.kind, i.times.firstSeen, i.firstSeenDetail, i.rulesVersion)
            rec.status = i.status
            rec.category = i.category
            rec.longRunning = i.longRunning
            rec.scope = i.scope
            rec.cause = i.cause
            rec.causeRaw = i.causeRaw
            rec.effect = i.effect
            rec.effectRule = i.effectRule
            rec.severity = i.severity
            rec.title = i.title
            rec.lines = i.lines
            rec.stops = i.stops
            rec.stations = i.stations
            rec.statedStart = i.times.statedStart
            rec.sourceCreated = i.times.sourceCreated
            rec.notified = i.times.notified
            rec.periodEnd = if (state.source == SourceId.OEBB) i.activePeriod.end else null
            rec.expectedEnd = i.expectedEnd
            rec.displayUntil = i.displayUntil
            rec.followUp = i.followUp
            rec.text = i.text
            rec.end = i.end
            rec.extra = i.extra
            rec.timeline.addAll(i.timeline)
            rec.facets = state.facets.takeIf { it.isNotEmpty() }
            rec.announced = state.announced
            rec.messageTitle = state.messageTitle
            rec.stationNames = state.stationNames
            return rec
        }
    }
}

internal class SourceRec(var state: SourceState) {
    /** The items of the previous successful poll (items of a held category and of a capped answer stay). */
    val prev = LinkedHashMap<String, RawItem>()
}

/**
 * Everything the reducer needs: the state of each source with the items of its previous successful poll,
 * the parts with their members and facts, the incidents, and the learned line table.
 *
 * The engine never forgets anything by itself; [prune] drops what can no longer matter. A store may
 * load less than everything, as long as it loads what [prune] would keep: every incident that is not
 * RESOLVED and every RESOLVED incident with a part that can still come back (its reopen window is
 * running: 24 hours for control-centre and ÖBB messages, 30 minutes for display texts and devices,
 * counted from its first absence) or that has a member still listed, each with all its parts; the
 * items listed in the last successful poll of each source (the last log row of a raw id that is not
 * GONE, with its payload); and the line table.
 */
class EngineState internal constructor() {
    internal val sources = LinkedHashMap<SourceId, SourceRec>()
    internal val parts = LinkedHashMap<String, PartRec>()
    internal val incidents = LinkedHashMap<String, IncRec>()
    internal val lineTable = LinkedHashMap<Int, LineRef>()
    internal val openByKey = HashMap<String, PartRec>()
    internal val endedByKey = HashMap<String, PartRec>()

    /** Id the next poll gets. Every poll takes one, also a skipped or cancelled poll that is not stored. */
    var nextPollId: Long = 1

    /** Id the next feed event gets. */
    var nextEventId: Long = 1

    internal fun source(id: SourceId): SourceRec = sources.getOrPut(id) { SourceRec(SourceState(id)) }

    internal fun partsOf(incident: IncRec): List<PartRec> = incident.partIds.mapNotNull { parts[it] }

    internal fun addPart(part: PartRec) {
        parts[part.id] = part
        if (part.open) {
            openByKey[part.key] = part
        } else {
            val known = endedByKey[part.key]
            if (known == null || endOrder(part) >= endOrder(known)) endedByKey[part.key] = part
        }
    }

    private fun endOrder(part: PartRec): Long = part.end?.at ?: part.lastSeen

    fun sourceState(source: SourceId): SourceState = sources[source]?.state ?: SourceState(source)

    fun sourceStates(): List<SourceState> = SourceId.entries.map { sourceState(it) }

    /** The items listed in the last successful poll of [source], sorted by raw id. */
    fun currentItems(source: SourceId): List<RawItem> = sources[source]?.prev?.values?.sortedBy { it.rawId }.orEmpty()

    /** Every part the state holds, in the order the reducer created them. */
    fun parts(): List<PartState> = parts.values.map { it.toState() }

    /** Every incident the state holds, sorted by id. */
    fun incidents(): List<IncidentState> = incidents.values.sortedBy { it.id }.map { it.toState(partsOf(it)) }

    fun lineTable(): List<LineRef> = lineTable.values.sortedBy { it.id }

    /**
     * Forgets what can no longer matter: every RESOLVED incident none of whose parts can come back, with
     * its parts. A part can come back while its reopen window is running; a part with a member that is
     * still listed is kept too, so that the member row gets cleared when the item leaves the list.
     * Pruning never changes what later polls produce. Returns the number of incidents dropped.
     */
    fun prune(now: Long, rules: Rules = Rules.V1): Int {
        fun needed(part: PartRec): Boolean {
            if (part.open || part.members.values.any { it.present }) return true
            if (part.end?.evidence == EndEvidence.GAP_SUPERSEDED) return false
            val window = if (part.type == PartType.MESSAGE || part.type == PartType.HIM) rules.reopenWindowIdMs else rules.reopenWindowTextMs
            return now - (part.firstAbsent ?: part.end?.at ?: part.lastSeen) <= window
        }
        val drop = incidents.values.filter { it.status == Status.RESOLVED && partsOf(it).none(::needed) }
        if (drop.isEmpty()) return 0
        for (incident in drop) {
            for (id in incident.partIds) parts.remove(id)
            incidents.remove(incident.id)
        }
        openByKey.clear()
        endedByKey.clear()
        for (part in parts.values.toList()) addPart(part)
        return drop.size
    }

    /** An independent copy: applying polls to it leaves this state as it is. */
    fun copy(): EngineState = of(
        sources = sources.values.map { it.state },
        currentItems = sources.values.flatMap { it.prev.values },
        parts = parts(),
        incidents = incidents(),
        lineTable = lineTable(),
        nextPollId = nextPollId,
        nextEventId = nextEventId,
    )

    companion object {
        fun empty(): EngineState = EngineState()

        /**
         * Builds a state from stored rows.
         *
         * @param currentItems for each source the items listed in its last successful poll, with payload
         * @param parts the parts to keep in memory; each names its incident in [PartState.incidentId]
         * @param incidents the incidents of those parts. The parts and sources inside [IncidentState.incident]
         * are not read: [parts] is the truth
         */
        fun of(
            sources: List<SourceState>,
            currentItems: List<RawItem>,
            parts: List<PartState>,
            incidents: List<IncidentState>,
            lineTable: List<LineRef>,
            nextPollId: Long = 1,
            nextEventId: Long = 1,
        ): EngineState {
            val state = EngineState()
            for (s in sources) state.sources[s.source] = SourceRec(s)
            for (item in currentItems) state.source(item.source).prev[item.rawId] = item
            for (i in incidents) state.incidents[i.incident.id] = IncRec.of(i)
            // The order the reducer created them in: by first sight, then MESSAGE, HIM, DISPLAY, DEVICE, then key.
            for (p in parts.sortedWith(PART_ORDER)) {
                val rec = PartRec.of(p)
                state.addPart(rec)
                state.incidents[p.incidentId]?.partIds?.add(rec.id)
            }
            // The founding part first.
            for (i in state.incidents.values) {
                val founder = i.partIds.firstOrNull { state.parts[it]?.link?.rule == LinkRule.FOUNDER }
                if (founder != null && i.partIds.first() != founder) {
                    i.partIds.remove(founder)
                    i.partIds.add(0, founder)
                }
            }
            for (l in lineTable) l.id?.let { state.lineTable[it] = l }
            state.nextPollId = nextPollId
            state.nextEventId = nextEventId
            return state
        }

        internal fun typeOrder(type: PartType): Int = when (type) {
            PartType.MESSAGE -> 0
            PartType.HIM -> 1
            PartType.DISPLAY -> 2
            PartType.DEVICE -> 3
        }

        private val PART_ORDER: Comparator<PartState> =
            compareBy<PartState> { it.part.firstSeen }.thenBy { typeOrder(it.part.type) }.thenBy { it.part.key }.thenBy { it.part.id }

        internal val REC_ORDER: Comparator<PartRec> =
            compareBy<PartRec> { it.firstSeen }.thenBy { typeOrder(it.type) }.thenBy { it.key }.thenBy { it.id }
    }
}
