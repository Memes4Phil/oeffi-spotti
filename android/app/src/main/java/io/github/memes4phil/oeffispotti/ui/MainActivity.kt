package io.github.memes4phil.oeffispotti.ui

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.place.AndroidPositions
import io.github.memes4phil.oeffispotti.departures.stops.Stops
import io.github.memes4phil.oeffispotti.poll.Graph
import io.github.memes4phil.oeffispotti.ui.art.ArtStore
import io.github.memes4phil.oeffispotti.watch.Notifs
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The app's one activity. It starts no service and sends no request itself: the screens read [Graph.reads], pull to
 * refresh goes through the gated [Graph.refresh], and the departures screen asks [Graph.times] while it is visible. App
 * holds "ui" while the app is visible, which keeps the normal 30 s polling going.
 */
class MainActivity : ComponentActivity() {
    private lateinit var departuresState: DeparturesState
    private val times: DepartureTimes by lazy { OwnTimes(Graph.times, front) }

    /**
     * The disruptions are polled soon after this, perhaps before the first frame. Whoever opens the app on the
     * departures waits for those, so their request goes first; the screen then says which stations it needs.
     */
    override fun onStart() {
        super.onStart()
        departuresState.returned(SystemClock.elapsedRealtime())
        if (departuresState.shown) times.watch(DeparturesState.NOT_YET)
    }

    override fun onStop() {
        times.stop()
        departuresState.left(SystemClock.elapsedRealtime())
        super.onStop()
    }

    /** Only whether the departures were in front: neither the position nor the searched station is ever saved. */
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_SHOWN, departuresState.shown)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        UiPrefs.init(this)
        super.onCreate(savedInstanceState)
        applySystemBars(isDarkNow(UiPrefs.themeMode.value))
        // Phase 1 shows no time windows: a window stored by phase 0 is removed once, so nothing starts by itself.
        UiPrefs.clearWatchWindowOnce(this)
        lifecycleScope.launch(Dispatchers.IO) { ArtStore.preload(applicationContext) }
        val departures = DeparturesSources(
            times = times,
            index = { Stops.index(applicationContext) },
            positions = AndroidPositions(this),
            stars = StarStore.of(this),
        )
        // A new start opens on the departures; a restored one perhaps on another tab.
        val kept by viewModels<KeptState>()
        departuresState = kept.departures ?: DeparturesState(departures.positions.access()).also {
            it.shown = savedInstanceState?.getBoolean(KEY_SHOWN) ?: true
            kept.departures = it
        }
        setContent {
            val themeMode by UiPrefs.themeMode.collectAsStateWithLifecycle()
            val artStyle by UiPrefs.artStyle.collectAsStateWithLifecycle()
            var alertsOn by remember { mutableStateOf(Notifs.alertsOn(this)) }
            val dark = isDark(themeMode)
            LaunchedEffect(dark) { applySystemBars(dark) }
            OeffiSpottiTheme(dark) {
                AppRoot(
                    reads = Graph.reads,
                    departures = departures,
                    departuresState = departuresState,
                    actions = AppActions(
                        refresh = Graph::refresh,
                        alertsOn = alertsOn,
                        setAlertsOn = { on ->
                            Notifs.setAlertsOn(this, on)
                            alertsOn = on
                        },
                        artStyle = artStyle,
                        setArtStyle = UiPrefs::setArtStyle,
                        themeMode = themeMode,
                        setThemeMode = UiPrefs::setThemeMode,
                        storageBytes = Graph::storageBytes,
                    ),
                )
            }
        }
    }

    private companion object {
        const val KEY_SHOWN = "departures_shown"

        /** Whose departures are asked for, see [OwnTimes]. */
        val front = AtomicReference<Any?>()
    }

    private fun isDarkNow(mode: ThemeMode): Boolean = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /** Transparent system bars with icons that stay readable on the app's background. */
    private fun applySystemBars(dark: Boolean) {
        val style = if (dark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
