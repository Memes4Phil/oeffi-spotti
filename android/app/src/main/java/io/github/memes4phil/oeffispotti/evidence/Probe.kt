package io.github.memes4phil.oeffispotti.evidence

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.ApplicationExitInfo
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/** Reads device state for the evidence log. Sampled, not received: the process is not alive to get broadcasts. */
object Probe {
    data class Sample(
        val screen: Boolean,
        val idle: Boolean,
        val lightIdle: Boolean,
        val powerSave: Boolean,
        val net: String,
        val battery: Int,
        val chargeUah: Int,
        val charging: Boolean,
    )

    data class Exit(val ts: Long, val reason: Int, val reasonName: String, val status: Int, val importance: Int, val desc: String)

    private lateinit var app: Context
    private var lastIdle: Pair<Boolean, Boolean>? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** One sample. Writes a `doze` line when the idle state differs from the previous sample. */
    @Synchronized
    fun sample(from: String): Sample {
        val power = app.getSystemService(PowerManager::class.java)
        val battery = app.getSystemService(BatteryManager::class.java)
        val sample = Sample(
            screen = power.isInteractive,
            idle = power.isDeviceIdleMode,
            lightIdle = power.isDeviceLightIdleMode,
            powerSave = power.isPowerSaveMode,
            net = net(),
            battery = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            chargeUah = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            charging = battery.isCharging,
        )
        val idleNow = sample.idle to sample.lightIdle
        if (idleNow != (lastIdle ?: (false to false))) Evidence.doze(sample, from)
        lastIdle = idleNow
        return sample
    }

    /** wifi, cell, vpn or other for a validated network; unvalidated; none. */
    fun net(): String = try {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        when {
            caps == null -> "none"
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "unvalidated"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            else -> "other"
        }
    } catch (e: Exception) {
        "none"
    }

    /** True when a validated network is available: the precondition of every poll. */
    fun online(): Boolean = net().let { it != "none" && it != "unvalidated" }

    fun bucket(): Int = try {
        app.getSystemService(UsageStatsManager::class.java).appStandbyBucket
    } catch (e: Exception) {
        -1
    }

    fun notificationsEnabled(): Boolean = app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun exempt(): Boolean = app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)

    fun canExact(): Boolean = app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** ApplicationStartInfo reason of this process start; -1 below API 35 or when unknown. */
    fun startReason(): Int = try {
        if (Build.VERSION.SDK_INT < 35) {
            -1
        } else {
            app.getSystemService(ActivityManager::class.java).getHistoricalProcessStartReasons(1).firstOrNull()?.reason ?: -1
        }
    } catch (e: Exception) {
        -1
    }

    /** Exit records of earlier processes of this app that are newer than [ts], oldest first. */
    fun exitsSince(ts: Long): List<Exit> = try {
        app.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(app.packageName, 0, 8)
            .filter { it.timestamp > ts }
            .sortedBy { it.timestamp }
            .map { Exit(it.timestamp, it.reason, reasonName(it.reason), it.status, it.importance, it.description.orEmpty().take(80)) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        else -> "REASON_$reason"
    }
}
