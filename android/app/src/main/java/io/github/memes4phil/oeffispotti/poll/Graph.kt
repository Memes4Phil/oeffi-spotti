package io.github.memes4phil.oeffispotti.poll

import android.content.Context
import io.github.memes4phil.oeffispotti.BuildConfig
import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.evidence.Probe
import io.github.memes4phil.oeffispotti.evidence.RawRecorder
import io.github.memes4phil.oeffispotti.watch.Notifs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The one set of polling objects of the process. Built once in Application.onCreate. */
object Graph {
    /** Application scope. Off the main thread: gates and stores write to disk. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var clock: Clock
        private set
    lateinit var poller: Poller
        private set

    fun init(context: Context, clock: Clock) {
        val app = context.applicationContext
        this.clock = clock
        fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

        val gates = Gates.build(PrefsGateStore(prefs("gate")), clock) { key, call ->
            Evidence.http(HttpLine.of(key, call, clock))
        }
        val http = GatedHttp.okHttp(gates, userAgent(BuildConfig.VERSION_NAME))
        val config = OebbConfigSource(http, PrefsOebbConfigStore(prefs("oebb")), onDiff = Evidence::oebbConfig)
        poller = Poller(
            wl = WlTrafficInfoSource(http),
            oebb = OebbHimSource(http, clock, config::current),
            seen = PrefsSeenStore(prefs("seen")),
            clock = clock,
            online = Probe::online,
            events = LiveEvents(app),
            oebbConfig = config,
        )
    }

    private class LiveEvents(private val app: Context) : PollEvents {
        override fun http(line: HttpLine) = Evidence.http(line)

        override fun alert(src: Source, fresh: List<Item>): Long = Notifs.alerts(app, src, fresh)

        override fun change(src: String, ids: List<String>, count: Int, gone: Int, seed: Boolean, notifiedAt: Long) =
            Evidence.change(src, ids, count, gone, seed, notifiedAt)

        override fun raw(src: String, tag: String, body: String) {
            val file = RawRecorder.save(src, tag, body) ?: return
            Evidence.raw(src, file.name, file.length())
        }

        override fun error(where: String, e: Throwable) = Evidence.err(where, e)
    }
}
