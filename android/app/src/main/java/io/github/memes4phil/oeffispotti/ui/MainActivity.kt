package io.github.memes4phil.oeffispotti.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.memes4phil.oeffispotti.BuildConfig
import io.github.memes4phil.oeffispotti.evidence.Probe
import io.github.memes4phil.oeffispotti.watch.WatchUi

/**
 * The one phase 0 screen. It starts no service itself: App holds "ui" while the app is visible and
 * starts a wanted session from there. This activity only reads [WatchUi.state] and calls its actions.
 */
class MainActivity : ComponentActivity() {
    private var notificationsOk by mutableStateOf(true)
    private var exemptOk by mutableStateOf(true)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshFlags()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshFlags()
        // Design: the runtime request comes once at first launch; afterwards only the banner asks.
        if (savedInstanceState == null && !notificationsOk && !asked()) requestNotifications()
        val actions = ScreenActions(
            fixNotifications = ::fixNotifications,
            fixBattery = ::fixBattery,
            clearWindow = { WatchUi.clearWindow(this) },
            setWindowFromNow = { startIn, forMin -> WatchUi.setWindowFromNow(this, startIn, forMin) },
            start = { WatchUi.startManual(this) },
            stop = { WatchUi.stop(this) },
        )
        setContent {
            val state by WatchUi.state.collectAsStateWithLifecycle()
            OeffiSpottiTheme {
                MainScreen(state, notificationsOk, exemptOk, BuildConfig.VERSION_NAME, actions)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Both grants are changed in system screens; coming back is the moment to look again.
        refreshFlags()
    }

    private fun refreshFlags() {
        notificationsOk = try { Probe.notificationsEnabled() } catch (e: Exception) { false }
        exemptOk = try { Probe.exempt() } catch (e: Exception) { false }
    }

    /**
     * The permission dialog while Android still shows it; otherwise (denied twice, or notifications
     * switched off with the permission granted) the app's notification settings.
     */
    private fun fixNotifications() {
        val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted && (!asked() || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            requestNotifications()
        } else {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun requestNotifications() {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ASKED, true).apply()
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun asked(): Boolean = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)

    /** The one-tap system dialog; the design accepts it for this app (no Play listing). */
    @SuppressLint("BatteryLife")
    private fun fixBattery() {
        if (!open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))) {
            open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private companion object {
        const val PREFS = "ui"
        const val KEY_ASKED = "notif_asked"
    }
}
