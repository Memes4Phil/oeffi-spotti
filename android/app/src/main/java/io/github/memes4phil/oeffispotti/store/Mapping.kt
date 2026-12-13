package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.display.HealthHour
import io.github.memes4phil.oeffispotti.core.engine.EngineState
import io.github.memes4phil.oeffispotti.core.engine.IncidentState
import io.github.memes4phil.oeffispotti.core.engine.MemberState
import io.github.memes4phil.oeffispotti.core.engine.PartFacts
import io.github.memes4phil.oeffispotti.core.engine.PartState
import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.End
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.FirstSeenDetail
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Link
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.Part
import io.github.memes4phil.oeffispotti.core.model.PartEnd
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Period
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.core.model.Precision
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.StationRef
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.core.model.Times
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.store.db.AnomalyRow
import io.github.memes4phil.oeffispotti.store.db.FeedEventRow
import io.github.memes4phil.oeffispotti.store.db.HealthHourRow
import io.github.memes4phil.oeffispotti.store.db.IncidentLineRow
import io.github.memes4phil.oeffispotti.store.db.IncidentPlaceRow
import io.github.memes4phil.oeffispotti.store.db.IncidentRow
import io.github.memes4phil.oeffispotti.store.db.LineRefRow
import io.github.memes4phil.oeffispotti.store.db.PartMemberRow
import io.github.memes4phil.oeffispotti.store.db.PartRow
import io.github.memes4phil.oeffispotti.store.db.PollRow
import io.github.memes4phil.oeffispotti.store.db.RawChangeRow
import io.github.memes4phil.oeffispotti.store.db.RawPayloadRow
import io.github.memes4phil.oeffispotti.store.db.SourceStateRow
import io.github.memes4phil.oeffispotti.store.db.TimelineRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Model and delta to rows and back. Every function here is pure; [IncidentState] and [PartState] come
 * back in the canonical form the engine itself produces (see [assemble]).
 */
object Mapping {
    const val PLACE_STOP = "wl_stop"
    const val PLACE_STATION = "oebb_station"

    /** An ÖBB station name of the incident whose station is not (or no longer) in its station list. */
    const val PLACE_STATION_NAME = "oebb_station_name"

    private val json = Json { ignoreUnknownKeys = true }

    // ---------- small helpers ----------

    fun source(token: String): SourceId = SourceId.ofToken(token) ?: error("unknown source $token")

    fun obj(text: String?): JsonObject? = text?.let { json.parseToJsonElement(it).jsonObject }

    private fun strings(values: List<String>): String = JsonArray(values.map { JsonPrimitive(it) }).toString()

    private fun strings(text: String?): List<String>? = text?.let { t -> json.parseToJsonElement(t).jsonArray.map { it.jsonPrimitive.content } }

    private fun stringMap(map: Map<String, String>): String = JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()

    private fun stringMap(text: String): Map<String, String> =
        json.parseToJsonElement(text).jsonObject.entries.associateTo(LinkedHashMap()) { it.key to it.value.jsonPrimitive.content }

    private fun intMap(map: Map<String, Int>): String = JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()

    private fun intMap(text: String): Map<String, Int> =
        json.parseToJsonElement(text).jsonObject.entries.associateTo(LinkedHashMap()) { it.key to it.value.jsonPrimitive.int }

    fun facts(facts: PartFacts): String = json.encodeToString(PartFacts.serializer(), facts)

    fun facts(text: String): PartFacts = json.decodeFromString(PartFacts.serializer(), text)

    // ---------- poll, log, payload ----------

    fun pollRow(p: PollRecord) = PollRow(
        id = p.id, source = p.source.token, startedAt = p.startedAt, at = p.at, trigger = p.trigger, outcome = p.outcome.name,
        why = p.why, httpCode = p.httpCode, bytes = p.bytes, durationMs = p.durationMs, itemCount = p.itemCount,
        skippedItems = p.skippedItems, itemsHash = p.itemsHash, serverTime = p.serverTime, changed = p.changed,
        rulesVersion = p.rulesVersion, appVersion = p.appVersion,
    )

    fun poll(r: PollRow) = PollRecord(
        id = r.id, source = source(r.source), startedAt = r.startedAt, at = r.at, trigger = r.trigger,
        outcome = PollOutcomeKind.valueOf(r.outcome), why = r.why, httpCode = r.httpCode, bytes = r.bytes, durationMs = r.durationMs,
        itemCount = r.itemCount, skippedItems = r.skippedItems, itemsHash = r.itemsHash, serverTime = r.serverTime,
        changed = r.changed, rulesVersion = r.rulesVersion, appVersion = r.appVersion,
    )

    fun rawChangeRow(c: RawChange) =
        RawChangeRow(pollId = c.pollId, source = c.source.token, rawId = c.rawId, change = c.change.name, contentHash = c.contentHash)

    fun rawChange(r: RawChangeRow) =
        RawChange(pollId = r.pollId, source = source(r.source), rawId = r.rawId, change = ChangeKind.valueOf(r.change), contentHash = r.contentHash)

    fun payloadRow(item: RawItem, pollId: Long, at: Long) = RawPayloadRow(
        contentHash = item.contentHash, source = item.source.token, category = item.category, json = item.json.toString(),
        firstPollId = pollId, lastUsedAt = at,
    )

    /** The raw id is not a column of the payload: it comes from the log row that names the payload. */
    fun rawItem(source: String, rawId: String, contentHash: String, category: String, text: String) =
        RawItem(source(source), rawId, category, contentHash, obj(text) ?: JsonObject(emptyMap()))

    // ---------- parts ----------

    fun partRow(s: PartState, rulesVersion: Int): PartRow {
        val p = s.part
        return PartRow(
            id = p.id, key = p.key, incidentId = s.incidentId, source = s.source.token, type = p.type.name, rawCategory = s.rawCategory,
            open = p.open, missStreak = s.missStreak, firstSeenAt = p.firstSeen, lastSeenAt = p.lastSeen, firstAbsentAt = p.firstAbsent,
            endedAt = p.end?.at, endEvidence = p.end?.evidence?.name, statedEndAt = p.end?.statedEnd, minStartAt = s.minStart,
            linkRule = p.link.rule.name, linkPollId = s.linkPollId, linkAt = p.link.pollAt, linkEvidenceJson = p.link.evidence?.toString(),
            factsJson = facts(s.facts), rulesVersion = rulesVersion,
        )
    }

    fun memberRows(s: PartState): List<PartMemberRow> = s.members.map { m ->
        PartMemberRow(
            partId = s.part.id, rawId = m.rawId, role = m.role, n = m.n, firstSeenAt = m.firstSeen, lastSeenAt = m.lastSeen,
            present = m.present, contentHash = m.contentHash,
        )
    }

    /**
     * A part as stored. Its display fields (line, text, category, effect, stops, copies, ...) are not
     * columns: they are the facts, and [assemble] fills them in exactly as the engine does.
     */
    fun partState(r: PartRow, members: List<PartMemberRow>): PartState {
        val facts = facts(r.factsJson)
        val part = Part(
            id = r.id, key = r.key, type = PartType.valueOf(r.type),
            link = Link(LinkRule.valueOf(r.linkRule), r.linkAt, obj(r.linkEvidenceJson)),
            open = r.open, line = null, text = null, category = facts.category, effect = facts.effect, effectRule = facts.effectRule,
            severity = facts.severity, stops = facts.stops, copies = facts.copies, statedStart = facts.statedStart, displayUntil = null,
            firstSeen = r.firstSeenAt, lastSeen = r.lastSeenAt, firstAbsent = r.firstAbsentAt,
            end = r.endedAt?.let { PartEnd(it, EndEvidence.valueOf(r.endEvidence ?: EndEvidence.ABSENT_2.name), r.statedEndAt) },
        )
        return PartState(
            part = part, incidentId = r.incidentId, source = source(r.source), rawCategory = r.rawCategory, missStreak = r.missStreak,
            members = members.map { m -> MemberState(m.rawId, m.role, m.n, m.firstSeenAt, m.lastSeenAt, m.present, m.contentHash) }
                .sortedBy { it.rawId },
            facts = facts, minStart = r.minStartAt, linkPollId = r.linkPollId,
        )
    }

    // ---------- incidents ----------

    fun incidentRow(s: IncidentState): IncidentRow {
        val i = s.incident
        return IncidentRow(
            id = i.id, key = i.key, source = s.source.token, kind = i.kind.name, category = i.category.name, status = i.status.name,
            longRunning = i.longRunning, scope = i.scope.name, cause = i.cause.name, causeRawJson = i.causeRaw?.toString(),
            effect = i.effect.name, effectRule = i.effectRule, severity = i.severity.name, title = i.title,
            textTitle = i.text.title, textBody = i.text.body, headRawId = i.text.headRawId, followUp = i.followUp,
            statedStartAt = i.times.statedStart, periodEndAt = i.activePeriod.end, sourceCreatedAt = i.times.sourceCreated,
            firstSeenAt = i.times.firstSeen, firstSeenKind = i.firstSeenDetail.kind.name, previousOkPollAt = i.firstSeenDetail.previousOkPoll,
            notifiedAt = i.times.notified,
            lastSeenAt = i.end?.lastSeen ?: i.parts.maxOfOrNull { it.lastSeen } ?: i.times.firstSeen,
            expectedEndKind = i.expectedEnd.kind.name, expectedEndAt = i.expectedEnd.at, expectedEndPrecision = i.expectedEnd.precision?.name,
            expectedEndFrom = i.expectedEnd.from, expectedEndRaw = i.expectedEnd.raw, displayUntilAt = i.displayUntil,
            resolvedAt = i.end?.confirmedAt, firstAbsentAt = i.end?.firstAbsent, statedEndAt = i.end?.statedEnd,
            endEvidence = i.end?.evidence?.name, announced = s.announced, facetsJson = stringMap(s.facets), extraJson = i.extra.toString(),
            messageTitle = s.messageTitle, rulesVersion = i.rulesVersion,
        )
    }

    fun lineRows(i: Incident): List<IncidentLineRow> = i.lines.map { IncidentLineRow(i.id, it.name, it.id, it.type) }

    fun placeRows(s: IncidentState): List<IncidentPlaceRow> {
        val i = s.incident
        val stops = i.stops.mapIndexed { k, stop -> IncidentPlaceRow(i.id, PLACE_STOP, stop.toString(), null, null, k) }
        val stations = i.stations.mapIndexed { k, st -> IncidentPlaceRow(i.id, PLACE_STATION, st.extId, s.stationNames[st.extId], st.inVienna, k) }
        val listed = i.stations.mapTo(HashSet()) { it.extId }
        val names = s.stationNames.entries.filter { it.key !in listed }.mapIndexed { k, (id, name) ->
            IncidentPlaceRow(i.id, PLACE_STATION_NAME, id, name, null, k)
        }
        return stops + stations + names
    }

    fun timelineRows(incidentId: String, pollId: Long, entries: List<TimelineEntry>): List<TimelineRow> = entries.map { e ->
        TimelineRow(
            incidentId = incidentId, at = e.at, pollId = pollId, type = e.type, rawId = e.rawId, partKey = e.part, n = e.n,
            sourceAt = e.sourceAt, rule = e.rule, evidence = e.evidence, facetsJson = e.facets?.let { strings(it) },
            title = e.text?.title, body = e.text?.body, textHeadRawId = e.text?.headRawId,
        )
    }

    fun timelineEntry(r: TimelineRow) = TimelineEntry(
        at = r.at, type = r.type, rawId = r.rawId, part = r.partKey, n = r.n, sourceAt = r.sourceAt, rule = r.rule,
        evidence = r.evidence, facets = strings(r.facetsJson),
        text = r.textHeadRawId?.let { SourceText(title = r.title, body = r.body, headRawId = it) },
    )

    /**
     * An incident as stored, without its parts and sources ([assemble] adds them from the part rows).
     * The timeline is left empty when [timeline] is null.
     */
    fun incidentState(
        r: IncidentRow,
        lines: List<IncidentLineRow>,
        places: List<IncidentPlaceRow>,
        timeline: List<TimelineRow>?,
    ): IncidentState {
        val source = source(r.source)
        val stations = places.filter { it.placeKind == PLACE_STATION }.sortedBy { it.ord }
        val names = LinkedHashMap<String, String>()
        for (p in stations) p.name?.let { names[p.placeId] = it }
        for (p in places.filter { it.placeKind == PLACE_STATION_NAME }.sortedBy { it.ord }) p.name?.let { names[p.placeId] = it }
        val incident = Incident(
            id = r.id, key = r.key, rulesVersion = r.rulesVersion, operator = source.operator, kind = Kind.valueOf(r.kind),
            category = Category.valueOf(r.category), status = Status.valueOf(r.status), longRunning = r.longRunning,
            scope = Scope.valueOf(r.scope), cause = Cause.valueOf(r.cause), causeRaw = obj(r.causeRawJson),
            effect = Effect.valueOf(r.effect), effectRule = r.effectRule, severity = Severity.valueOf(r.severity), title = r.title,
            lines = lines.map { LineRef(it.lineId, it.lineName, it.type) }.sortedBy { it.name },
            stops = places.filter { it.placeKind == PLACE_STOP }.sortedBy { it.ord }.map { it.placeId.toInt() },
            stations = stations.map { StationRef(it.placeId, it.inVienna ?: false) },
            activePeriod = Period(r.statedStartAt, r.periodEndAt),
            expectedEnd = ExpectedEnd(
                ExpectedEndKind.valueOf(r.expectedEndKind), r.expectedEndAt, r.expectedEndPrecision?.let { Precision.valueOf(it) },
                r.expectedEndFrom, r.expectedEndRaw,
            ),
            displayUntil = r.displayUntilAt, followUp = r.followUp,
            text = SourceText(title = r.textTitle, body = r.textBody, headRawId = r.headRawId),
            parts = emptyList(), sources = emptyList(),
            times = Times(r.statedStartAt, r.sourceCreatedAt, r.firstSeenAt, r.notifiedAt),
            firstSeenDetail = FirstSeenDetail(FirstSeenKind.valueOf(r.firstSeenKind), r.previousOkPollAt, r.previousOkPollAt?.let { r.firstSeenAt - it }),
            end = r.resolvedAt?.let {
                End(it, EndEvidence.valueOf(r.endEvidence ?: EndEvidence.ABSENT_2.name), r.statedEndAt, r.lastSeenAt, r.firstAbsentAt)
            },
            extra = obj(r.extraJson) ?: JsonObject(emptyMap()),
            timeline = timeline.orEmpty().map { timelineEntry(it) },
        )
        return IncidentState(
            incident = incident, source = source, announced = r.announced, facets = stringMap(r.facetsJson),
            messageTitle = r.messageTitle, stationNames = names,
        )
    }

    /**
     * Puts incidents and parts together the way the engine does (parts sorted by key, sources from the
     * members, display fields of the parts from their facts). Parts of incidents not in [incidents] are
     * returned in [Assembled.parts] only.
     */
    fun assemble(incidents: List<IncidentState>, parts: List<PartState>): Assembled {
        val state = EngineState.of(
            sources = emptyList(), currentItems = emptyList(), parts = parts, incidents = incidents, lineTable = emptyList(),
        )
        return Assembled(state.incidents(), state.parts())
    }

    class Assembled(val incidents: List<IncidentState>, val parts: List<PartState>)

    // ---------- feed, health, line table, anomalies ----------

    fun eventRow(e: FeedEvent) = FeedEventRow(
        id = e.id, at = e.at, pollId = e.pollId, type = e.type.name, source = e.source.token, incidentId = e.incidentId,
        kind = e.kind?.name, category = e.category?.name, severity = e.severity?.name, audience = e.audience.name,
        catchUp = e.catchUp, wouldNotify = e.wouldNotify, notifiedAt = e.notifiedAt, title = e.title,
        linesJson = strings(e.lines), detailJson = e.detail.toString(),
    )

    fun event(r: FeedEventRow) = FeedEvent(
        id = r.id, at = r.at, pollId = r.pollId, type = FeedType.valueOf(r.type), source = source(r.source), incidentId = r.incidentId,
        kind = r.kind?.let { Kind.valueOf(it) }, category = r.category?.let { Category.valueOf(it) },
        severity = r.severity?.let { Severity.valueOf(it) }, audience = Audience.valueOf(r.audience), catchUp = r.catchUp,
        wouldNotify = r.wouldNotify, notifiedAt = r.notifiedAt, title = r.title, lines = strings(r.linesJson).orEmpty(),
        detail = obj(r.detailJson) ?: JsonObject(emptyMap()),
    )

    fun sourceStateRow(s: SourceState) = SourceStateRow(
        source = s.source.token, seeded = s.seeded, lastAttemptAt = s.lastAttemptAt, lastOkAt = s.lastOkAt, outcome = s.outcome?.name,
        why = s.why, consecutiveFails = s.consecutiveFails, down = s.down, lastItemCount = s.lastItemCount,
        lastItemsHash = s.lastItemsHash, prevCountsJson = intMap(s.prevCounts), holdsJson = intMap(s.holds), rulesVersion = s.rulesVersion,
    )

    fun sourceState(r: SourceStateRow) = SourceState(
        source = source(r.source), seeded = r.seeded, lastAttemptAt = r.lastAttemptAt, lastOkAt = r.lastOkAt,
        outcome = r.outcome?.let { PollOutcomeKind.valueOf(it) }, why = r.why, consecutiveFails = r.consecutiveFails, down = r.down,
        lastItemCount = r.lastItemCount, lastItemsHash = r.lastItemsHash, prevCounts = intMap(r.prevCountsJson),
        holds = intMap(r.holdsJson), rulesVersion = r.rulesVersion,
    )

    /** Only entries with a line id are stored: the line table is keyed by it. */
    fun lineRefRow(l: LineRef): LineRefRow? = l.id?.let { LineRefRow(it, l.name, l.type, "learned") }

    fun lineRef(r: LineRefRow) = LineRef(r.lineId, r.name, r.type)

    fun anomalyRow(a: Anomaly, pollId: Long) = AnomalyRow(pollId = pollId, source = a.source.token, rawId = a.rawId, code = a.code)

    fun anomaly(r: AnomalyRow) = Anomaly(source = source(r.source), rawId = r.rawId, code = r.code, pollId = r.pollId)

    fun healthHour(r: HealthHourRow) = HealthHour(
        hourStart = r.hourStart, ok = r.ok, partial = r.partial, refused = r.refused, noAnswer = r.noAnswer,
        skipped = r.skipped, cancelled = r.cancelled, maxOkGapMs = r.maxOkGapMs,
    )
}
