package io.github.memes4phil.oeffispotti.poll

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/** Time source of the polling runtime. Injected everywhere so that tests run on virtual time. */
interface Clock {
    /** Milliseconds since boot, deep sleep included. Monotonic within one boot. */
    fun elapsed(): Long

    /** Wall clock, epoch milliseconds. May jump. */
    fun wall(): Long

    /** Boot counter of the device. 0 or less means unknown: stored elapsed stamps are then never trusted. */
    fun boot(): Int
}

class AndroidClock(context: Context) : Clock {
    private val bootCount: Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    } catch (e: Exception) {
        0
    }

    override fun elapsed(): Long = SystemClock.elapsedRealtime()
    override fun wall(): Long = System.currentTimeMillis()
    override fun boot(): Int = bootCount
}
