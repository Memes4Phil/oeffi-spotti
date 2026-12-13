package io.github.memes4phil.oeffispotti.store

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.engine.EngineState
import io.github.memes4phil.oeffispotti.core.engine.IncidentEngine
import io.github.memes4phil.oeffispotti.core.engine.IncidentState
import io.github.memes4phil.oeffispotti.core.engine.LoggedPoll
import io.github.memes4phil.oeffispotti.core.engine.PartState
import io.github.memes4phil.oeffispotti.core.engine.PollDelta
import io.github.memes4phil.oeffispotti.core.engine.Replay
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.store.db.AppDb
import io.github.memes4phil.oeffispotti.store.db.EngineMetaRow
import io.github.memes4phil.oeffispotti.store.db.HealthHourRow
import io.github.memes4phil.oeffispotti.store.db.IncidentRow
import io.github.memes4phil.oeffispotti.store.db.PartRow
import io.github.memes4phil.oeffispotti.store.db.ReadDao
import io.github.memes4phil.oeffispotti.store.db.WriteDao

/**
 * The engine's state in Room (incident rules, section 6): [write] stores what one poll changed in one
 * transaction, [load] gives back what the engine needs, [prune] drops what nothing needs any more, and
 * [loggedPolls] is the log a rebuild folds over. Every function suspends and runs on Room's query
 * context, never on the caller's thread.
 *
 * [checkpoint] is called between the steps of a write with the name of the step that comes next, and with
 * "load" before a load; a test throws there to prove that a write is all or nothing.
 */
class EngineStore(
    val db: AppDb,
    private val rules: Rules = Rules.V1,
    private val checkpoint: (String) -> Unit = {},
) {
    private val read: ReadDao get() = db.read()
    private val write: WriteDao get() = db.write()

    // ---------- transactions ----------

    /** One write transaction on the writer connection; the DAO calls inside run on it. Rolled back when [block] throws. */
    private suspend fun <R> inWriteTransaction(block: suspend () -> R): R =
        db.useWriterConnection { connection -> connection.immediateTransaction { block() } }

    /** One read transaction: a consistent snapshot even while a poll is being written. */
    private suspend fun <R> inReadTransaction(block: suspend () -> R): R =
        db.useReaderConnection { connection -> connection.deferredTransaction { block() } }

    // ---------- write ----------

    /**
     * Writes one poll: log, payloads, parts, members, incidents with their lines, places and new timeline
     * entries, feed events, source state, anomalies, line table, the hour counter and the counters of the
     * engine. All of it or nothing.
     */
    suspend fun write(delta: PollDelta) {
        inWriteTransaction { writeInTransaction(delta) }
    }

    private suspend fun writeInTransaction(delta: PollDelta) {
        val poll = delta.poll
        if (poll.sent) {
            checkpoint("poll")
            write.insertPoll(Mapping.pollRow(poll))
            checkpoint("log")
            if (delta.rawChanges.isNotEmpty()) write.insertRawChanges(delta.rawChanges.map { Mapping.rawChangeRow(it) })
            if (delta.payloads.isNotEmpty()) {
                write.insertPayloads(delta.payloads.map { Mapping.payloadRow(it, poll.id, poll.at) })
                for (chunk in delta.payloads.map { it.contentHash }.distinct().chunked(CHUNK)) write.touchPayloads(chunk, poll.at)
            }
            if (delta.anomalies.isNotEmpty()) write.insertAnomalies(delta.anomalies.map { Mapping.anomalyRow(it, poll.id) })
        }
        checkpoint("parts")
        writeParts(delta.parts, poll.rulesVersion)
        checkpoint("incidents")
        writeIncidents(delta.incidentStates, timeline = delta.incidentStates.map { s -> s.newTimeline.map { poll.id to it } })
        checkpoint("events")
        if (delta.events.isNotEmpty()) write.insertEvents(delta.events.map { Mapping.eventRow(it) })
        checkpoint("source")
        // A skipped or cancelled poll leaves the source as it was.
        if (poll.sent) write.upsertSourceState(Mapping.sourceStateRow(delta.sourceState))
        val lineRows = delta.lineRefs.mapNotNull { Mapping.lineRefRow(it) }
        if (lineRows.isNotEmpty()) write.upsertLineRefs(lineRows)
        checkpoint("health")
        countHour(delta)
        checkpoint("meta")
        val meta = meta()
        write.upsertMeta(
            meta.copy(
                nextPollId = maxOf(meta.nextPollId, poll.id + 1),
                nextEventId = maxOf(meta.nextEventId, (delta.events.maxOfOrNull { it.id } ?: 0) + 1),
                rulesVersion = rules.version,
            ),
        )
    }

    private suspend fun writeParts(parts: List<PartState>, rulesVersion: Int) {
        if (parts.isEmpty()) return
        write.upsertParts(parts.map { Mapping.partRow(it, rulesVersion) })
        val members = parts.flatMap { Mapping.memberRows(it) }
        if (members.isNotEmpty()) write.upsertMembers(members)
    }

    /** [timeline] holds, per incident, the entries to append with the id of the poll that wrote each. */
    private suspend fun writeIncidents(incidents: List<IncidentState>, timeline: List<List<Pair<Long, TimelineEntry>>>) {
        if (incidents.isEmpty()) return
        write.upsertIncidents(incidents.map { Mapping.incidentRow(it) })
        for (chunk in incidents.map { it.incident.id }.chunked(CHUNK)) {
            write.deleteLines(chunk)
            write.deletePlaces(chunk)
        }
        val lines = incidents.flatMap { Mapping.lineRows(it.incident) }
        if (lines.isNotEmpty()) write.insertLines(lines)
        val places = incidents.flatMap { Mapping.placeRows(it) }
        if (places.isNotEmpty()) write.insertPlaces(places)
        val rows = incidents.zip(timeline).flatMap { (s, entries) ->
            entries.flatMap { (pollId, entry) -> Mapping.timelineRows(s.incident.id, pollId, listOf(entry)) }
        }
        if (rows.isNotEmpty()) write.insertTimeline(rows)
    }

    private suspend fun countHour(delta: PollDelta) {
        val counter = delta.hourCounter ?: return
        val source = delta.poll.source.token
        val hour = Math.floorDiv(delta.poll.at, Rules.HOUR) * Rules.HOUR
        val row = write.healthHour(source, hour) ?: HealthHourRow(source, hour, 0, 0, 0, 0, 0, 0, 0)
        val next = when (counter) {
            "ok" -> row.copy(ok = row.ok + 1)
            "partial" -> row.copy(partial = row.partial + 1)
            "refused" -> row.copy(refused = row.refused + 1)
            "noAnswer" -> row.copy(noAnswer = row.noAnswer + 1)
            "skipped" -> row.copy(skipped = row.skipped + 1)
            "cancelled" -> row.copy(cancelled = row.cancelled + 1)
            else -> row
        }
        write.upsertHealthHour(next.copy(maxOkGapMs = maxOf(next.maxOkGapMs, delta.okGapMs ?: 0)))
    }

    private suspend fun meta(): EngineMetaRow = read.meta() ?: EngineMetaRow(nextPollId = 1, nextEventId = 1, rulesVersion = 0, prunedAt = 0)

    /** The counters as stored; a fresh database gives poll id 1, event id 1 and rules version 0. */
    suspend fun counters(): EngineMetaRow = meta()

    /** Notes that the log was pruned at [at]. */
    suspend fun markPruned(at: Long) {
        inWriteTransaction { write.upsertMeta(meta().copy(prunedAt = at)) }
    }

    // ---------- load ----------

    /**
     * The state the engine needs for a poll at [now]: the source states with the items listed in their
     * last successful poll, every incident that is not resolved, every resolved incident one of whose
     * parts can still come back or has a member still listed (each with all its parts), the line table and
     * the counters. Exactly what [EngineState.prune] would keep at [now]; nothing else is needed for the
     * polls that follow (pruning never changes what later polls produce).
     */
    suspend fun load(now: Long): EngineState = inReadTransaction {
        checkpoint("load")
        val meta = meta()
        val sources = read.sourceStates().map { Mapping.sourceState(it) }
        val current = read.currentItems().map { Mapping.rawItem(it.source, it.rawId, it.contentHash, it.category, it.json) }
        // A superset first (the longest reopen window), then exactly what prune keeps at [now].
        val window = maxOf(rules.reopenWindowIdMs, rules.reopenWindowTextMs)
        val ids = read.incidentIdsToLoad(now - window).distinct().sorted()
        val (incidents, parts) = incidentsAndParts(ids, withTimeline = true, withMembers = true)
        val state = EngineState.of(
            sources = sources, currentItems = current, parts = parts, incidents = incidents,
            lineTable = read.lineRefs().map { Mapping.lineRef(it) }, nextPollId = meta.nextPollId, nextEventId = meta.nextEventId,
        )
        state.prune(now, rules)
        state
    }

    /** Incident states (without parts) and part states of [ids], read in chunks. */
    private suspend fun incidentsAndParts(
        ids: List<String>,
        withTimeline: Boolean,
        withMembers: Boolean,
    ): Pair<List<IncidentState>, List<PartState>> {
        val incidents = ArrayList<IncidentState>()
        val parts = ArrayList<PartState>()
        for (chunk in ids.chunked(CHUNK)) {
            val rows = read.incidents(chunk)
            val lines = read.lines(chunk).groupBy { it.incidentId }
            val places = read.places(chunk).groupBy { it.incidentId }
            val timeline = if (withTimeline) read.timeline(chunk).groupBy { it.incidentId } else null
            for (row in rows) {
                incidents += Mapping.incidentState(
                    row, lines[row.id].orEmpty(), places[row.id].orEmpty(),
                    if (timeline != null) timeline[row.id].orEmpty() else null,
                )
            }
            val partRows = read.partsOf(chunk)
            parts += partStates(partRows, withMembers)
        }
        return incidents to parts
    }

    private suspend fun partStates(rows: List<PartRow>, withMembers: Boolean): List<PartState> {
        val members = if (withMembers) {
            rows.map { it.id }.chunked(CHUNK).flatMap { read.membersOf(it) }.groupBy { it.partId }
        } else {
            emptyMap()
        }
        return rows.map { Mapping.partState(it, members[it.id].orEmpty()) }
    }

    // ---------- reads for the screens and the tests ----------

    /** Incidents assembled as the engine has them. Without timeline and members when [full] is false (enough for the board). */
    suspend fun incidents(ids: List<String>, full: Boolean): List<IncidentState> = inReadTransaction {
        val (incidents, parts) = incidentsAndParts(ids, withTimeline = full, withMembers = full)
        Mapping.assemble(incidents, parts).incidents
    }

    suspend fun openIncidentIds(): List<String> = read.openIncidentIds()

    suspend fun allIncidentIds(): List<String> = read.allIncidentIds()

    /** Every incident, complete, sorted by id. */
    suspend fun allIncidents(): List<IncidentState> = incidents(allIncidentIds(), full = true)

    /** Every part, complete. */
    suspend fun allParts(): List<PartState> = partStates(read.allParts(), withMembers = true)

    suspend fun sourceStates(): List<SourceState> = read.sourceStates().map { Mapping.sourceState(it) }

    suspend fun lineTable(): List<LineRef> = read.lineRefs().map { Mapping.lineRef(it) }

    suspend fun allEvents(): List<FeedEvent> = read.allEvents().map { Mapping.event(it) }

    suspend fun eventsOf(incidentId: String): List<FeedEvent> = read.eventsOf(incidentId).map { Mapping.event(it) }

    /** A page of events with an id below [before], newest first. */
    suspend fun eventsBefore(before: Long, limit: Int): List<FeedEvent> = read.eventsBefore(before, limit).map { Mapping.event(it) }

    suspend fun allRawChanges(): List<RawChange> = read.allRawChanges().map { Mapping.rawChange(it) }

    suspend fun healthHours(since: Long) = read.healthHours(since)

    // ---------- the log ----------

    /** Every stored poll in id order with its raw changes and their payloads. Loads the whole log; see [forEachLoggedPoll]. */
    suspend fun loggedPolls(): Sequence<LoggedPoll> {
        val out = ArrayList<LoggedPoll>()
        forEachLoggedPoll { out += it }
        return out.asSequence()
    }

    /** The log, one poll after the other, read in pages so that it never has to fit in memory at once. */
    suspend fun forEachLoggedPoll(block: suspend (LoggedPoll) -> Unit) {
        var offset = 0
        while (true) {
            val polls = read.polls(PAGE, offset)
            if (polls.isEmpty()) return
            offset += polls.size
            val changes = read.loggedChanges(polls.first().id, polls.last().id).groupBy { it.pollId }
            for (row in polls) {
                val poll = Mapping.poll(row)
                val rows = changes[row.id].orEmpty()
                val payloads = rows.mapNotNull { c ->
                    if (c.json == null || c.category == null || c.contentHash == null) null
                    else Mapping.rawItem(c.source, c.rawId, c.contentHash, c.category, c.json)
                }
                val rawChanges = rows.map { c ->
                    RawChange(c.pollId, Mapping.source(c.source), c.rawId, ChangeKind.valueOf(c.change), c.contentHash)
                }
                block(LoggedPoll(poll, rawChanges, payloads))
            }
        }
    }

    // ---------- prune ----------

    /** What [prune] deleted. */
    data class Pruned(val polls: Int, val payloads: Int, val anomalies: Int)

    /**
     * Section 6: poll rows that changed nothing and that nothing refers to, after 30 days; payloads 30
     * days after their last use unless a member of an open part or an item that is still listed has that
     * content; anomalies after 90 days. Every row that something refers to stays.
     */
    suspend fun prune(now: Long): Pruned = inWriteTransaction {
        val anomalies = write.pruneAnomalies(now - ANOMALY_DAYS * Rules.DAY)
        val polls = write.prunePolls(now - LOG_DAYS * Rules.DAY)
        val payloads = write.prunePayloads(now - LOG_DAYS * Rules.DAY)
        write.upsertMeta(meta().copy(prunedAt = now))
        Pruned(polls, payloads, anomalies)
    }

    // ---------- rebuild ----------

    /**
     * Rebuilds the derived tables by folding the reducer over the log (section 3.5, "Rules change").
     * Incidents first seen before the first logged poll are older than the log and keep the rules version
     * that made them; everything from the first logged poll on is replaced by the replay. `notifiedAt` is
     * carried over by incident id, and on events by (poll, type, incident). Returns the number of polls
     * replayed. Exact when the log is complete (no payload pruned yet).
     */
    suspend fun rebuild(): Int {
        val engine = IncidentEngine(EngineState.empty(), rules)
        val current = HashMap<SourceId, LinkedHashMap<String, RawItem>>()
        val events = ArrayList<FeedEvent>()
        val timelinePolls = HashMap<String, MutableList<Long>>()
        var first: LoggedPoll? = null
        var count = 0
        forEachLoggedPoll { logged ->
            if (first == null) first = logged
            engine.state().nextPollId = logged.poll.id
            val delta = engine.apply(Replay.input(logged, current.getOrPut(logged.poll.source) { LinkedHashMap() }))
            events += delta.events
            for (s in delta.incidentStates) {
                val list = timelinePolls.getOrPut(s.incident.id) { ArrayList() }
                repeat(s.newTimeline.size) { list += logged.poll.id }
            }
            count++
        }
        val start = first ?: return 0
        val state = engine.state()
        inWriteTransaction {
            val from = start.poll.at
            val notifiedIncidents = read.notifiedIncidents().associate { it.id to it.notifiedAt }
            val notifiedEvents = read.notifiedEvents().associate { Triple(it.pollId, it.type, it.incidentId) to it.notifiedAt }
            write.deleteMembersFrom(from)
            write.deletePartsFrom(from)
            write.deleteLinesFrom(from)
            write.deletePlacesFrom(from)
            write.deleteTimelineFrom(from)
            write.deleteIncidentsFrom(from)
            write.deleteEventsFrom(start.poll.id)
            write.deleteSourceStates()
            write.deleteLineRefs()
            val kept = read.allIncidentIds().toSet()
            val incidents = state.incidents().filter { it.incident.id !in kept }.map { s ->
                val notified = notifiedIncidents[s.incident.id]
                if (notified == null) s else s.copy(incident = s.incident.copy(times = s.incident.times.copy(notified = notified)))
            }
            val incidentIds = incidents.mapTo(HashSet()) { it.incident.id }
            writeParts(state.parts().filter { it.incidentId in incidentIds }, rules.version)
            writeIncidents(
                incidents,
                timeline = incidents.map { s ->
                    val polls = timelinePolls[s.incident.id].orEmpty()
                    s.incident.timeline.mapIndexed { k, entry -> (polls.getOrNull(k) ?: start.poll.id) to entry }
                },
            )
            // Events of polls before the log stay; the replayed ones are numbered after them.
            val offset = read.maxEventId() ?: 0
            val rows = events.map { e ->
                val notified = notifiedEvents[Triple(e.pollId, e.type.name, e.incidentId)]
                Mapping.eventRow(e.copy(id = e.id + offset, notifiedAt = notified ?: e.notifiedAt))
            }
            if (rows.isNotEmpty()) write.insertEvents(rows)
            for (s in state.sourceStates()) if (s.lastAttemptAt != null) write.upsertSourceState(Mapping.sourceStateRow(s))
            val lineRows = state.lineTable().mapNotNull { Mapping.lineRefRow(it) }
            if (lineRows.isNotEmpty()) write.upsertLineRefs(lineRows)
            val meta = meta()
            write.upsertMeta(
                meta.copy(
                    nextPollId = maxOf(meta.nextPollId, state.nextPollId),
                    nextEventId = state.nextEventId + offset,
                    rulesVersion = rules.version,
                ),
            )
        }
        return count
    }

    /** True when the derived tables were made with older rules than [rules] and the log can rebuild them. */
    suspend fun needsRebuild(): Boolean {
        val stored = meta().rulesVersion
        return stored in 1 until rules.version && read.pollCount() > 0
    }

    /** Raw rows, for tests that compare tables. */
    suspend fun incidentRows(): List<IncidentRow> = read.allIncidentIds().chunked(CHUNK).flatMap { read.incidents(it) }.sortedBy { it.id }

    suspend fun currentItems(): List<RawItem> = read.currentItems().map { Mapping.rawItem(it.source, it.rawId, it.contentHash, it.category, it.json) }

    companion object {
        /** Bound for IN lists: SQLite allows 999 variables on old versions. */
        private const val CHUNK = 500
        private const val PAGE = 500
        const val LOG_DAYS = 30L
        const val ANOMALY_DAYS = 90L
    }
}
