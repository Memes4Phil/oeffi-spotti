package io.github.memes4phil.oeffispotti

import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.evidence.Probe
import io.github.memes4phil.oeffispotti.evidence.RawRecorder
import io.github.memes4phil.oeffispotti.poll.AndroidClock
import io.github.memes4phil.oeffispotti.poll.Clock
import io.github.memes4phil.oeffispotti.poll.Graph
import io.github.memes4phil.oeffispotti.poll.Ticker
import io.github.memes4phil.oeffispotti.ui.UiPrefs
import io.github.memes4phil.oeffispotti.watch.Notifs
import io.github.memes4phil.oeffispotti.watch.Watch
import io.github.memes4phil.oeffispotti.watch.WatchPrefs
import java.time.Instant
import kotlinx.coroutines.launch

/** Process start: wire the runtime, log why we are here, and bring watch mode back in line. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val clock = AndroidClock(this)
        Evidence.init(this, clock)
        Probe.init(this)
        RawRecorder.init(this)
        WatchPrefs.init(this)
        Notifs.ensureChannels(this)
        try {
            logStart(clock)
        } catch (e: Exception) {
            Evidence.err("proc_start", e)
        }

        Graph.init(this, clock)
        Ticker.start(Graph.scope, clock, Graph.poller)
        Graph.scope.launch { Ticker.ticks.collect { Watch.refresh() } }
        // Process-wide, so a rotation does not restart the loop.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                Evidence.trigger("ui")
                Ticker.hold("ui")
                Watch.onAppForeground(this@App)
            }

            override fun onStop(owner: LifecycleOwner) {
                Ticker.drop("ui")
            }
        })
        // Phase 1 shows no time windows: a window or manual session stored by phase 0 is removed once, before
        // anything is reconciled, also when the process was started by an update, a boot or the worker.
        UiPrefs.init(this)
        UiPrefs.clearWatchWindowOnce(this)
        Watch.reconcile(this, "proc_start")
    }

    /**
     * Writes `proc_start` and applies the stop rule: if the previous process was watching and the
     * user stopped the app (Task Manager), nothing starts by itself for the rest of that session.
     * Synchronous on purpose: the receiver or service that woke the process must see the result.
     */
    private fun logStart(clock: Clock) {
        val wasWatch = WatchPrefs.watchSince
        val exits = Probe.exitsSince(WatchPrefs.lastExitTs)
        val userStop = if (wasWatch > 0) {
            exits.firstOrNull { it.reason == ApplicationExitInfo.REASON_USER_REQUESTED && it.ts >= wasWatch }
        } else {
            null
        }
        val stoppedByUser = userStop != null
        if (wasWatch > 0) WatchPrefs.watchSince = 0L
        if (exits.isNotEmpty()) WatchPrefs.lastExitTs = exits.last().ts
        // Counted from the stop itself: this process may start long after it, even inside the next window.
        if (userStop != null) Watch.suppressCurrent(Instant.ofEpochMilli(userStop.ts))
        Evidence.procStart(
            ver = BuildConfig.VERSION_NAME,
            sdk = Build.VERSION.SDK_INT,
            boot = clock.boot(),
            startReason = Probe.startReason(),
            notif = Probe.notificationsEnabled(),
            exempt = Probe.exempt(),
            exact = Probe.canExact(),
            bucket = Probe.bucket(),
            wasWatch = wasWatch,
            suppressed = stoppedByUser,
            exits = exits,
        )
    }
}
