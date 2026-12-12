package io.github.memes4phil.oeffispotti.poll

import android.content.SharedPreferences

/** The gate keys of the app and their limits. Tests build the same table with a fake store and clock. */
object Gates {
    /** Every Wiener Linien endpoint: 15 s from the end of a call to the start of the next. */
    const val WL = "wl"

    /** ÖBB HimSearch: 60 s from start to start. */
    const val OEBB_HIM = "oebb:HimSearch"

    /** ÖBB web-app config file: once per 24 h. */
    const val OEBB_CONFIG = "oebb:config"

    private const val S = 1_000L
    private const val MIN = 60 * S
    private const val DAY = 24 * 60 * MIN

    fun build(
        store: GateStore,
        clock: Clock,
        onCancelled: (key: String, call: Gated<Nothing>) -> Unit = { _, _ -> },
    ): Map<String, Gate> = listOf(
        Gate(
            WL, gapMs = 15 * S, fromEnd = true,
            transport = longArrayOf(30 * S, 60 * S, 2 * MIN),
            refused = longArrayOf(5 * MIN, 10 * MIN, 15 * MIN),
            store = store, clock = clock, onCancelled = onCancelled,
        ),
        Gate(
            OEBB_HIM, gapMs = 60 * S, fromEnd = false,
            transport = longArrayOf(1 * MIN, 2 * MIN),
            refused = longArrayOf(2 * MIN, 4 * MIN, 8 * MIN, 15 * MIN),
            store = store, clock = clock, onCancelled = onCancelled,
        ),
        // floor 0: the first config read may happen at once; the cached or built-in values cover the rest.
        Gate(
            OEBB_CONFIG, gapMs = DAY, fromEnd = false,
            transport = longArrayOf(DAY), refused = longArrayOf(DAY),
            store = store, clock = clock, floorMs = 0, onCancelled = onCancelled,
        ),
    ).associateBy { it.key }
}

/** Gate state in SharedPreferences, written with commit() because the gate relies on write-ahead. */
class PrefsGateStore(private val prefs: SharedPreferences) : GateStore {
    override fun load(key: String): GateStamp? {
        val parts = prefs.getString(key, null)?.split('|') ?: return null
        if (parts.size != 4) return null
        return GateStamp(
            boot = parts[0].toIntOrNull() ?: return null,
            nextElapsed = parts[1].toLongOrNull() ?: return null,
            nextWall = parts[2].toLongOrNull() ?: return null,
            fails = parts[3].toIntOrNull() ?: return null,
        )
    }

    override fun commit(key: String, stamp: GateStamp): Boolean = prefs.edit()
        .putString(key, "${stamp.boot}|${stamp.nextElapsed}|${stamp.nextWall}|${stamp.fails}")
        .commit()
}
