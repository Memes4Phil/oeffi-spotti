package io.github.memes4phil.oeffispotti.watch

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.poll.TickResult
import io.github.memes4phil.oeffispotti.poll.Ticker
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Watch mode: a specialUse foreground service that holds the tick loop and a partial wake lock.
 * It does no polling itself; it holds [Ticker] and turns each tick into the status notification.
 */
class WatchService : Service() {
    private val scope = MainScope()
    private var job: Job? = null
    private var stopping = false
    private var lastTick: TickResult? = null
    private var newCount = 0

    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oeffispotti:watch")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // First statement: the deadline after startForegroundService is short and not documented.
        try {
            startForeground(Notifs.ID_STATUS, status(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } catch (e: Exception) { // reachable on a sticky restart without the battery exemption
            stopping = true
            Watch.onRefused(applicationContext, e, "service")
            stopSelf()
            return START_NOT_STICKY
        }
        Evidence.trigger("svc")
        if (intent?.action == Watch.ACTION_STOP) return stop("user", suppress = true)
        if (Watch.activeUntil() == null) return stop("not_wanted", suppress = false)

        val again = running
        running = true
        wakeLock.acquire(WAKE_MS)
        if (job == null) {
            // Undispatched: the collector is subscribed before the loop can emit its first tick.
            job = scope.launch(start = CoroutineStart.UNDISPATCHED) { Ticker.ticks.collect { onTick(it) } }
        }
        Ticker.hold("watch")
        if (!again) WatchPrefs.watchSince = System.currentTimeMillis()
        Watch.onStarted(applicationContext)
        Evidence.svcStarted(if (intent == null) "sticky" else intent.getStringExtra(Watch.EXTRA_ORIGIN) ?: "unknown", again)
        return START_STICKY
    }

    private fun onTick(result: TickResult) {
        if (stopping) return
        wakeLock.acquire(WAKE_MS) // renewed per tick: a dead loop frees the CPU within two minutes
        lastTick = result
        newCount += result.newIds
        if (Watch.activeUntil() == null) {
            stop("window_end", suppress = false)
            return
        }
        Watch.refresh()
        // Once per tick; this also brings the notification back after a swipe.
        getSystemService(NotificationManager::class.java).notify(Notifs.ID_STATUS, status())
    }

    private fun status() = Notifs.status(this, StatusModel(Watch.activeUntil()?.toEpochMilli() ?: 0L, lastTick, newCount))

    private fun stop(reason: String, suppress: Boolean): Int {
        if (suppress) Watch.suppressCurrent()
        if (!stopping) Evidence.svcStopped(reason)
        stopping = true
        job?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Suppressed like a stop by the user: otherwise onDestroy would arm a restart into the exhausted limit.
        stop("fgs_timeout", suppress = true)
    }

    override fun onDestroy() {
        running = false
        Ticker.drop("watch")
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        WatchPrefs.watchSince = 0L
        if (!stopping) Evidence.svcStopped("destroyed")
        Watch.reconcile(applicationContext, "svc_destroy")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** True between a successful start and onDestroy. Main thread writes, any thread reads. */
        @Volatile
        var running = false
            private set

        /**
         * Longer than the longest time from one tick result to the next: 30 s to the next slot, then both
         * gate waits (20 s each) and three calls of 12 s (Wiener Linien, ÖBB config, ÖBB) make 106 s.
         */
        private const val WAKE_MS = 120_000L
    }
}
