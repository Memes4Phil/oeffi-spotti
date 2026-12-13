package io.github.memes4phil.oeffispotti.poll

import android.content.Context
import io.github.memes4phil.oeffispotti.BuildConfig
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.core.engine.PollDelta
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.evidence.Probe
import io.github.memes4phil.oeffispotti.evidence.RawRecorder
import io.github.memes4phil.oeffispotti.store.EngineStore
import io.github.memes4phil.oeffispotti.store.IncidentRepository
import io.github.memes4phil.oeffispotti.store.db.AppDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The one set of polling and storage objects of the process. Built once in Application.onCreate. */
object Graph {
    /** Application scope. Off the main thread: gates and stores write to disk. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** How long a refresh asked for by a screen may wait for a gate before the source is skipped. */
    const val REFRESH_GATE_WAIT_MS = Ticker.MAX_GATE_WAIT_MS

    lateinit var clock: Clock
        private set
    lateinit var poller: Poller
        private set
    lateinit var repository: IncidentRepository
        private set

    /** Read side for the screens: board, feed, incident detail and source health. */
    val reads: IncidentReads get() = repository

    @Volatile
    private var refreshJob: Job? = null

    private lateinit var app: Context

    fun init(context: Context, clock: Clock) {
        val app = context.applicationContext
        this.app = app
        this.clock = clock
        fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

        val gates = Gates.build(PrefsGateStore(prefs("gate")), clock) { key, call ->
            Evidence.http(HttpLine.of(key, call, clock))
        }
        val http = GatedHttp.okHttp(gates, userAgent(BuildConfig.VERSION_NAME))
        val config = OebbConfigSource(http, PrefsOebbConfigStore(prefs("oebb")), onDiff = Evidence::oebbConfig)
        val wl = WlTrafficInfoSource(http)
        val oebb = OebbHimSource(http, clock, config::current)
        // Building the database touches no disk; the first poll (on a background thread) opens it.
        repository = IncidentRepository(
            store = EngineStore(AppDb.open(app)),
            clock = clock::wall,
            nextAllowedAt = { id -> if (id == SourceId.WL) wl.nextAllowedWall() else oebb.nextAllowedWall() },
            listener = StoreLog,
        )
        poller = Poller(
            wl = wl,
            oebb = oebb,
            sink = repository,
            clock = clock,
            online = Probe::online,
            events = LiveEvents,
            oebbConfig = config,
            trigger = ::trigger,
            appVersion = BuildConfig.VERSION_CODE,
        )
    }

    /** Who polls: the watch service, the visible app, or the periodic worker. */
    private fun trigger(): String = when {
        Ticker.holds("watch") -> "watch"
        Ticker.active -> "ui"
        else -> "work"
    }

    /**
     * A refresh asked for by a screen: the normal gated poll of both sources with trigger "ui". A source
     * whose gate does not open within [REFRESH_GATE_WAIT_MS] is skipped; no gate is ever bypassed. While
     * one refresh runs, asking again returns the same job. Safe on the main thread; the result reaches
     * the screens through [reads] and [Poller.status].
     */
    @Synchronized
    fun refresh(): Job {
        refreshJob?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            try {
                poller.pollOnce(REFRESH_GATE_WAIT_MS, trigger = "ui")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Evidence.err("refresh", e)
            }
        }.also { refreshJob = it }
    }

    /**
     * Bytes the local history takes on the phone: the database file with its journal files (risk 16 of the
     * incident rules: a size line in the health view). Reads file sizes only; call it off the main thread.
     */
    fun storageBytes(): Long {
        val db = app.getDatabasePath(AppDb.NAME)
        return listOf("", "-wal", "-shm", "-journal").sumOf { suffix -> java.io.File(db.path + suffix).let { if (it.isFile) it.length() else 0L } }
    }

    private object LiveEvents : PollEvents {
        override fun http(line: HttpLine) = Evidence.http(line)

        override fun answer(src: String, contentKey: String, body: String) {
            val file = RawRecorder.saveIfChanged(src, contentKey, body) ?: return
            Evidence.raw(src, file.name, file.length())
        }

        override fun raw(src: String, tag: String, body: String) {
            val file = RawRecorder.saveFirst(src, tag, body) ?: return
            Evidence.raw(src, file.name, file.length())
        }

        override fun error(where: String, e: Throwable) = Evidence.err(where, e)
    }

    private object StoreLog : IncidentRepository.Listener {
        override fun committed(delta: PollDelta) {
            val poll = delta.poll
            if (!poll.changed) return
            val counts = delta.rawChanges.groupingBy { it.change }.eachCount()
            Evidence.delta(
                src = poll.source.token, poll = poll.id, out = poll.outcome.name, items = poll.itemCount ?: 0,
                appeared = counts[ChangeKind.APPEARED] ?: 0, changed = counts[ChangeKind.CHANGED] ?: 0, gone = counts[ChangeKind.GONE] ?: 0,
                events = delta.events.size, new = delta.events.count { it.type == FeedType.NEW },
            )
        }

        override fun error(where: String, e: Throwable) = Evidence.err(where, e)
    }
}
