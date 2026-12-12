package io.github.memes4phil.oeffispotti.watch

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Persisted watch-mode state. The user's window lives only here, on the device.
 * Everything is written with commit(): the next process must see it even after a kill.
 * All stamps are wall-clock epoch milliseconds, 0 for "none".
 */
object WatchPrefs {
    private lateinit var prefs: SharedPreferences
    private val windowState = MutableStateFlow<Window?>(null)

    /** The stored window; null when none is set. */
    val window: StateFlow<Window?> = windowState

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("watch", Context.MODE_PRIVATE)
        val start = prefs.getInt(KEY_START, -1)
        val end = prefs.getInt(KEY_END, -1)
        windowState.value = if (start in 0..1439 && end in 0..1439) Window(start, end) else null
    }

    /** Phase 0 has one window; the window functions already take a list. */
    fun windows(): List<Window> = listOfNotNull(windowState.value)

    fun setWindow(window: Window?) {
        prefs.edit().putInt(KEY_START, window?.startMin ?: -1).putInt(KEY_END, window?.endMin ?: -1).commit()
        windowState.value = window
    }

    /** End of a session the user started by hand. */
    var manualUntil: Long
        get() = prefs.getLong(KEY_MANUAL, 0L)
        set(value) = put(KEY_MANUAL, value)

    /** After a stop by the user: no automatic start before this time. */
    var suppressedUntil: Long
        get() = prefs.getLong(KEY_SUPPRESSED, 0L)
        set(value) = put(KEY_SUPPRESSED, value)

    /** Timestamp of the newest ApplicationExitInfo row that has been logged. */
    var lastExitTs: Long
        get() = prefs.getLong(KEY_EXIT, 0L)
        set(value) = put(KEY_EXIT, value)

    /** Start of the running watch session; 0 after the service ended by itself. */
    var watchSince: Long
        get() = prefs.getLong(KEY_SINCE, 0L)
        set(value) = put(KEY_SINCE, value)

    private fun put(key: String, value: Long) {
        prefs.edit().putLong(key, value).commit()
    }

    private const val KEY_START = "window_start"
    private const val KEY_END = "window_end"
    private const val KEY_MANUAL = "manual_until"
    private const val KEY_SUPPRESSED = "suppressed_until"
    private const val KEY_EXIT = "last_exit_ts"
    private const val KEY_SINCE = "watch_since"
}
