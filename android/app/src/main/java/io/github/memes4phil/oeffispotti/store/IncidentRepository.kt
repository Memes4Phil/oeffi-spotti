package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.FeedFilter
import io.github.memes4phil.oeffispotti.core.display.FeedRow
import io.github.memes4phil.oeffispotti.core.display.FeedView
import io.github.memes4phil.oeffispotti.core.display.IncidentDetail
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.display.toHealth
import io.github.memes4phil.oeffispotti.core.engine.IncidentEngine
import io.github.memes4phil.oeffispotti.core.engine.PollDelta
import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollSink
import io.github.memes4phil.oeffispotti.core.engine.PollSummary
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one owner of the [IncidentEngine] and the store's only writer (incident rules, sections 3 and 6).
 *
 * The poller hands in every outcome of every source ([onPoll]); the engine turns it into a [PollDelta]
 * and [EngineStore.write] stores it in one transaction. If [IncidentEngine.apply] throws or the write
 * fails, the engine is dropped and the next poll loads it again from the database, so memory never runs
 * ahead of what is stored. The engine is loaded on the first poll, after a rebuild of the derived tables
 * when they were made with older rules.
 *
 * The screens read through [IncidentReads]. Every flow emits once when collected and then once after
 * each committed poll, never before the commit. All disk work runs on [io].
 */
class IncidentRepository(
    private val store: EngineStore,
    private val rules: Rules = Rules.V1,
    private val io: CoroutineContext = Dispatchers.IO,
    /** Wall clock, for the board's "now" and the hours of the health view. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** Earliest time the rate gate of a source allows the next request (wall clock). */
    private val nextAllowedAt: (SourceId) -> Long = { 0L },
    private val listener: Listener = object : Listener {},
) : PollSink, IncidentReads {

    /** What the app logs about the store; ids and counts only. */
    interface Listener {
        /** A poll was stored. */
        fun committed(delta: PollDelta) {}

        /** [where] is store_load, store_write, store_prune or engine_apply. */
        fun error(where: String, e: Throwable) {}
    }

    private val mutex = Mutex()
    private var engine: IncidentEngine? = null
    private var prunedDay: LocalDate? = null
    private val zone: ZoneId = ZoneId.of(rules.zone)
    private val commits = MutableStateFlow(0L)

    /** Number of committed polls since this object was made; every read flow follows it. */
    val committed: StateFlow<Long> = commits

    // ---------- write side ----------

    /** Never throws. A poll whose result has arrived is stored to the end even when the caller is cancelled. */
    override suspend fun onPoll(input: PollInput): PollSummary = withContext(io + NonCancellable) {
        mutex.withLock { pollLocked(input) }
    }

    private suspend fun pollLocked(input: PollInput): PollSummary {
        val engine = engine ?: try {
            open(input.at)
        } catch (e: Exception) {
            listener.error("store_load", e)
            return NOTHING
        }
        val delta = try {
            engine.apply(input)
        } catch (e: Exception) {
            // The state may be half advanced: forget it, the database is the truth.
            this.engine = null
            listener.error("engine_apply", e)
            return NOTHING
        }
        try {
            store.write(delta)
        } catch (e: Exception) {
            // The transaction rolled back, but the engine has moved on: load it again next time.
            this.engine = null
            listener.error("store_write", e)
            return NOTHING
        }
        engine.state().prune(input.at, rules)
        commits.update { it + 1 }
        try {
            listener.committed(delta)
        } catch (e: Exception) {
            // Logging never stops the store.
        }
        if (delta.poll.sent) pruneOncePerDay(input.at)
        return delta.summary()
    }

    private suspend fun open(at: Long): IncidentEngine {
        if (store.needsRebuild()) store.rebuild()
        val state = store.load(at)
        val prunedAt = store.counters().prunedAt
        prunedDay = if (prunedAt > 0) day(prunedAt) else null
        return IncidentEngine(state, rules).also { engine = it }
    }

    /** Section 6: the log is pruned once a day, on the first poll of the day. */
    private suspend fun pruneOncePerDay(at: Long) {
        val today = day(at)
        if (prunedDay == today) return
        prunedDay = today
        try {
            store.prune(at)
        } catch (e: Exception) {
            listener.error("store_prune", e)
        }
    }

    private fun day(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** Forgets the engine; the next poll loads it from the database. For tests and for a cleared database. */
    suspend fun dropEngine() {
        mutex.withLock { engine = null }
    }

    // ---------- read side ----------

    override val board: Flow<BoardModel> = commits.map { loadBoard() }.flowOn(io)

    override val health: Flow<List<SourceHealth>> = commits.map { loadHealth() }.flowOn(io)

    /** Newest first; [limit] counts events before the lift and escalator events of one poll fold into one row. */
    override fun feed(filter: FeedFilter, limit: Int): Flow<List<FeedRow>> = commits.map { loadFeed(filter, limit) }.flowOn(io)

    override fun incident(id: String): Flow<IncidentDetail?> = commits.map { loadDetail(id) }.flowOn(io)

    suspend fun loadBoard(): BoardModel {
        val open = store.incidents(store.openIncidentIds(), full = false)
        val names = HashMap<String, String>()
        for (s in open) names.putAll(s.stationNames)
        val incidents = open.map { it.incident }
        return Board.build(
            open = incidents,
            health = loadHealth(),
            hiddenCount = incidents.count { it.scope == Scope.ELSEWHERE },
            now = clock(),
            stationNames = names,
            rules = rules,
        )
    }

    suspend fun loadHealth(): List<SourceHealth> {
        val states = store.sourceStates().associateBy { it.source }
        val hours = store.healthHours(clock() - HEALTH_HOURS * Rules.HOUR).groupBy { it.source }
        return SourceId.entries.map { id ->
            (states[id] ?: SourceState(id)).toHealth(nextAllowedAt(id), hours[id.token].orEmpty().map { Mapping.healthHour(it) })
        }
    }

    /**
     * The pages are read by key (ids below the last one seen), so a poll committed between two pages cannot
     * make an event appear twice: the screen keys its rows by event id.
     */
    suspend fun loadFeed(filter: FeedFilter, limit: Int, pageSize: Int = FEED_PAGE): List<FeedRow> {
        val picked = ArrayList<FeedEvent>()
        var before = Long.MAX_VALUE
        while (picked.size < limit) {
            val page = store.eventsBefore(before, pageSize)
            if (page.isEmpty()) break
            before = page.last().id
            for (event in page) if (picked.size < limit && FeedView.matches(filter, event)) picked += event
        }
        return FeedView.rows(picked)
    }

    suspend fun loadDetail(id: String): IncidentDetail? {
        val state = store.incidents(listOf(id), full = true).firstOrNull() ?: return null
        return IncidentDetail(state.incident, store.eventsOf(id), state.stationNames)
    }

    private companion object {
        val NOTHING = PollSummary(newIncidents = 0, events = 0)
        const val FEED_PAGE = 500
        const val HEALTH_HOURS = 24L
    }
}
