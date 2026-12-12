package io.github.memes4phil.oeffispotti.watch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.poll.PeriodicCheck
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What watch mode is doing. Stamps are wall-clock epoch milliseconds. */
sealed interface WatchMode {
    /** Nothing is wanted right now, or a wanted session is about to start. */
    data object Idle : WatchMode

    /** The foreground service runs and will stop at [until]. */
    data class Watching(val until: Long) : WatchMode

    /** The user (or a time limit of the system) stopped watch mode; no automatic start before [until]. */
    data class Suppressed(val until: Long) : WatchMode

    /** A session is wanted, but the system refused to start the foreground service. */
    data object Refused : WatchMode
}

/**
 * Watch-mode lifecycle. [reconcile] is idempotent and runs on every alarm, boot, update, process start,
 * worker run, settings change and service end. The app owns exactly one alarm: the next start.
 */
object Watch {
    const val ACTION_START = "io.github.memes4phil.oeffispotti.watch.START"
    const val ACTION_STOP = "io.github.memes4phil.oeffispotti.watch.STOP"
    const val EXTRA_AT = "at"
    const val EXTRA_ORIGIN = "origin"

    /** Length of a session started by hand. */
    const val MANUAL_MS = 2 * 60 * 60_000L

    /** AlarmManager moves any alarm that is nearer than 5 s out to 5 s; asking for less only logs false lateness. */
    private const val RESUME_DELAY_S = 5L

    private val modeState = MutableStateFlow<WatchMode>(WatchMode.Idle)
    val mode: StateFlow<WatchMode> = modeState

    @Volatile
    private var refused = false

    /** Until when a session is wanted now; null if none is wanted or the user suppressed it. */
    fun activeUntil(now: Instant = Instant.now()): Instant? =
        Windows.activeUntil(WatchPrefs.windows(), WatchPrefs.manualUntil, WatchPrefs.suppressedUntil, now)

    fun nextStartAfter(now: Instant): Instant? = Windows.nextStartAfter(WatchPrefs.windows(), now)

    @Synchronized
    fun reconcile(context: Context, trigger: String) {
        val app = context.applicationContext
        val now = Instant.now()
        val until = activeUntil(now)
        try {
            PeriodicCheck.ensure(app)
        } catch (e: Exception) {
            Evidence.err("periodic_ensure", e)
        }
        val resume = until != null && !WatchService.running
        // A start that the service itself just refused is not retried at once: that would spin every few seconds.
        // The alarm that is set stays as it is: after a refused sticky restart it is the resume through the
        // alarm receiver, which has not run yet. Otherwise the next reconcile from any other trigger
        // (at the latest the 15-minute worker) tries again.
        if (!(resume && refused && trigger == "svc_destroy")) {
            // Every automatic start goes through the alarm receiver, so it carries the exact-alarm allowance.
            arm(app, if (resume) now.plusSeconds(RESUME_DELAY_S) else nextStartAfter(now))
        }
        if (until == null) Notifs.cancelTapToStart(app)
        refresh(now)
        Evidence.reconcile(trigger, until?.toEpochMilli() ?: 0L, WatchService.running, modeName())
    }

    /** Sets the one alarm to [at], or cancels it. One PendingIntent means one alarm. */
    fun arm(context: Context, at: Instant?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, WatchReceiver::class.java)
            .setAction(ACTION_START)
            .putExtra(EXTRA_AT, at?.toEpochMilli() ?: 0L)
        val pending = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) {
            alarms.cancel(pending)
            Evidence.alarmArmed(0L, 0L, exact = true)
            return
        }
        val atMs = at.toEpochMilli()
        var exact = true
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending) // the line to swap for setAlarmClock
        } catch (e: SecurityException) {
            exact = false
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
            Evidence.health("exact_alarm_lost", e)
        }
        Evidence.alarmArmed(atMs, atMs - System.currentTimeMillis(), exact)
    }

    /** Asks the system to start the service. [origin] is alarm, foreground or ui. False when refused. */
    fun startService(context: Context, origin: String): Boolean = try {
        context.startForegroundService(Intent(context, WatchService::class.java).putExtra(EXTRA_ORIGIN, origin))
        true
    } catch (e: Exception) {
        onRefused(context, e, origin)
        false
    }

    /** [site] is where the refusal surfaced: alarm, foreground, ui or service. */
    fun onRefused(context: Context, e: Exception, site: String) {
        refused = true
        Evidence.svcRefused(e, site)
        // With the app on screen the state shows it; from the background only a notification can.
        if (site != "ui" && site != "foreground" && activeUntil() != null) Notifs.tapToStart(context)
        refresh()
    }

    fun onStarted(context: Context) {
        refused = false
        Notifs.cancelTapToStart(context)
        refresh()
    }

    /** The app came to the foreground: a wanted session may be started directly now. */
    fun onAppForeground(context: Context) {
        if (activeUntil() != null && !WatchService.running) startService(context.applicationContext, "foreground")
        refresh()
    }

    /**
     * Stop by the user at [at]: nothing starts by itself before the session that was wanted then has ended.
     * [at] lies in the past when the stop is only found at the next process start.
     */
    fun suppressCurrent(at: Instant = Instant.now()) {
        val until = Windows.activeUntil(WatchPrefs.windows(), WatchPrefs.manualUntil, 0L, at)
        WatchPrefs.manualUntil = 0L
        if (until != null) WatchPrefs.suppressedUntil = until.toEpochMilli()
        refresh()
    }

    /** Recomputes [mode]. Cheap; called on every event and every tick. */
    fun refresh(now: Instant = Instant.now()) {
        val until = activeUntil(now)
        if (until == null) refused = false
        val suppressedUntil = WatchPrefs.suppressedUntil
        modeState.value = when {
            suppressedUntil > now.toEpochMilli() -> WatchMode.Suppressed(suppressedUntil)
            until != null && WatchService.running -> WatchMode.Watching(until.toEpochMilli())
            until != null && refused -> WatchMode.Refused
            else -> WatchMode.Idle
        }
    }

    private fun modeName(): String = when (modeState.value) {
        WatchMode.Idle -> "idle"
        is WatchMode.Watching -> "watching"
        is WatchMode.Suppressed -> "suppressed"
        WatchMode.Refused -> "refused"
    }
}
