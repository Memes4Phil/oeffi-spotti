package io.github.memes4phil.oeffispotti.watch

import android.content.Context
import android.content.Intent
import io.github.memes4phil.oeffispotti.poll.Graph
import io.github.memes4phil.oeffispotti.poll.SourceStatus
import java.time.Instant
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Everything the screen needs from the runtime: one read-only state and four actions.
 * All functions are safe on the main thread and take any Context.
 */
object WatchUi {
    data class State(
        /** Idle, Watching(until), Suppressed(until) or Refused; stamps are epoch ms. */
        val mode: WatchMode,
        /** The stored daily window in Vienna time, or null. */
        val window: Window?,
        /** Last result of each source: time, outcome, item count, next allowed time. */
        val wl: SourceStatus,
        val oebb: SourceStatus,
    )

    /** Updated on every tick and every watch-mode event. Usable once Application.onCreate has run. */
    val state: StateFlow<State> by lazy {
        val poll = Graph.poller.status
        combine(Watch.mode, WatchPrefs.window, poll) { mode, window, status -> State(mode, window, status.wl, status.oebb) }
            .stateIn(
                Graph.scope, SharingStarted.Eagerly,
                State(Watch.mode.value, WatchPrefs.window.value, poll.value.wl, poll.value.oebb),
            )
    }

    /**
     * Stores the daily window: minutes after midnight in Vienna time, 0..1439 (anything else throws
     * IllegalArgumentException). An end at or before the start is on the next day.
     * Saving a window also lifts a suppression left by an earlier stop.
     */
    fun setWindow(context: Context, startMinute: Int, endMinute: Int) = save(context, Window(startMinute, endMinute))

    /** "Start in N minutes for M minutes" as a stored window. N = 0 starts at once. */
    fun setWindowFromNow(context: Context, startInMinutes: Int, forMinutes: Int) =
        save(context, Windows.fromNow(startInMinutes, forMinutes, Instant.now()))

    fun clearWindow(context: Context) = save(context, null)

    /** Starts a manual session of two hours and lifts any suppression. Call it while the app is visible. */
    fun startManual(context: Context) {
        val app = context.applicationContext
        WatchPrefs.suppressedUntil = 0L
        WatchPrefs.manualUntil = System.currentTimeMillis() + Watch.MANUAL_MS
        Watch.startService(app, "ui")
        Watch.refresh()
    }

    /** Stops watch mode and suppresses automatic starts until the session that is wanted now would have ended. */
    fun stop(context: Context) {
        val app = context.applicationContext
        Watch.suppressCurrent()
        if (!WatchService.running) {
            Watch.reconcile(app, "ui_stop")
            return
        }
        try {
            // Same path as the Stop action of the notification.
            app.startService(Intent(app, WatchService::class.java).setAction(Watch.ACTION_STOP))
        } catch (e: Exception) {
            app.stopService(Intent(app, WatchService::class.java))
        }
    }

    private fun save(context: Context, window: Window?) {
        val app = context.applicationContext
        WatchPrefs.setWindow(window)
        WatchPrefs.suppressedUntil = 0L
        Watch.reconcile(app, "settings")
        if (WatchService.running && Watch.activeUntil() == null) app.stopService(Intent(app, WatchService::class.java))
    }
}
