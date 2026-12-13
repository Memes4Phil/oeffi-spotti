package io.github.memes4phil.oeffispotti.ui

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.memes4phil.oeffispotti.poll.Graph
import io.github.memes4phil.oeffispotti.ui.art.ArtStore
import io.github.memes4phil.oeffispotti.watch.Notifs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The app's one activity. It starts no service and sends no request itself: the screens read [Graph.reads], and
 * pull to refresh goes through the gated [Graph.refresh]. App holds "ui" while the app is visible, which keeps the
 * normal 30 s polling going.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        UiPrefs.init(this)
        super.onCreate(savedInstanceState)
        applySystemBars(isDarkNow(UiPrefs.themeMode.value))
        // Phase 1 shows no time windows: a window stored by phase 0 is removed once, so nothing starts by itself.
        UiPrefs.clearWatchWindowOnce(this)
        lifecycleScope.launch(Dispatchers.IO) { ArtStore.preload(applicationContext) }
        setContent {
            val themeMode by UiPrefs.themeMode.collectAsStateWithLifecycle()
            val artStyle by UiPrefs.artStyle.collectAsStateWithLifecycle()
            var alertsOn by remember { mutableStateOf(Notifs.alertsOn(this)) }
            val dark = isDark(themeMode)
            LaunchedEffect(dark) { applySystemBars(dark) }
            OeffiSpottiTheme(dark) {
                AppRoot(
                    reads = Graph.reads,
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
