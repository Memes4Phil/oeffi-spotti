package io.github.memes4phil.oeffispotti.ui

import android.content.Context
import android.content.SharedPreferences
import io.github.memes4phil.oeffispotti.ui.art.ArtStyleSetting
import io.github.memes4phil.oeffispotti.watch.WatchPrefs
import io.github.memes4phil.oeffispotti.watch.WatchUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Settings of the screens, stored on the phone only. */
object UiPrefs {
    private const val FILE = "ui"
    private const val KEY_ART = "art_style"
    private const val KEY_THEME = "theme"

    /** Set once the stored watch window of phase 0 was cleared by this version. */
    private const val KEY_WINDOW_CLEARED = "phase1_window_cleared"

    private var prefs: SharedPreferences? = null
    private val art = MutableStateFlow(ArtStyleSetting.RANDOM)
    private val theme = MutableStateFlow(ThemeMode.DARK)

    val artStyle: StateFlow<ArtStyleSetting> = art
    val themeMode: StateFlow<ThemeMode> = theme

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        art.value = ArtStyleSetting.entries.firstOrNull { it.name == p.getString(KEY_ART, null) } ?: ArtStyleSetting.RANDOM
        theme.value = ThemeMode.entries.firstOrNull { it.name == p.getString(KEY_THEME, null) } ?: ThemeMode.DARK
    }

    fun setArtStyle(value: ArtStyleSetting) {
        art.value = value
        prefs?.edit()?.putString(KEY_ART, value.name)?.apply()
    }

    fun setThemeMode(value: ThemeMode) {
        theme.value = value
        prefs?.edit()?.putString(KEY_THEME, value.name)?.apply()
    }

    /**
     * Phase 1 has no time windows and no start button in the user interface: on the first start of this version
     * any window that phase 0 stored and any manual session that is still running are removed once, so that watch
     * mode does not start or go on by itself. Called at process start, before watch mode is reconciled.
     */
    fun clearWatchWindowOnce(context: Context) {
        val p = prefs ?: return
        if (p.getBoolean(KEY_WINDOW_CLEARED, false)) return
        WatchPrefs.manualUntil = 0L
        // Saving no window also reconciles watch mode and stops a running service that is no longer wanted.
        WatchUi.clearWindow(context)
        p.edit().putBoolean(KEY_WINDOW_CLEARED, true).apply()
    }
}
