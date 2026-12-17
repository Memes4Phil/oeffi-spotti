package io.github.memes4phil.oeffispotti.poll

import android.content.SharedPreferences

/** The gate keys of the app and their limits. Tests build the same table with a fake store and clock. */
object Gates {
    /** Every Wiener Linien endpoint: 15 s from the end of a call to the start of the next. Stands for the disruption list. */
    const val WL = "wl"

    /** The departures behind the gate [WL]: the same times and pauses, but failures of their own. */
    const val WL_DEPARTURES = "wl:departures"

    /** ÖBB HimSearch: 60 s from start to start. */
    const val OEBB_HIM = "oebb:HimSearch"

    /** ÖBB StationBoard, the trains of the departures screen: 60 s from start to start. */
    const val OEBB_BOARD = "oebb:StationBoard"

    /** ÖBB LocGeoPos, the number of a train station: 60 s from start to start. */
    const val OEBB_GEO = "oebb:LocGeoPos"

    /** ÖBB web-app config file: once per 24 h. */
    const val OEBB_CONFIG = "oebb:config"

    private const val S = 1_000L
    private const val MIN = 60 * S
    private const val DAY = 24 * 60 * MIN

    fun build(
        store: GateStore,
        clock: Clock,
        onCancelled: (key: String, call: Gated<Nothing>) -> Unit = { _, _ -> },
    ): Map<String, Gate> {
        val wl = Gate(
            WL, gapMs = 15 * S, fromEnd = true,
            transport = longArrayOf(30 * S, 60 * S, 2 * MIN),
            refused = longArrayOf(5 * MIN, 10 * MIN, 15 * MIN),
            store = store, clock = clock, onCancelled = onCancelled,
        )
        return oebb(store, clock, onCancelled) + mapOf(WL to wl.service("list"), WL_DEPARTURES to wl.service("departures"))
    }

    private fun oebb(store: GateStore, clock: Clock, onCancelled: (key: String, call: Gated<Nothing>) -> Unit): Map<String, Gate> = listOf(
        oebb(OEBB_HIM, store, clock, onCancelled),
        oebb(OEBB_BOARD, neverAsked(store, clock), clock, onCancelled),
        oebb(OEBB_GEO, neverAsked(store, clock), clock, onCancelled),
        // floor 0: the first config read may happen at once; the cached or built-in values cover the rest.
        Gate(
            OEBB_CONFIG, gapMs = DAY, fromEnd = false,
            transport = longArrayOf(DAY), refused = longArrayOf(DAY),
            store = store, clock = clock, floorMs = 0, onCancelled = onCancelled,
        ),
    ).associateBy { it.key }

    /**
     * Nothing stored means that this installation has never asked: open at once, so that the first trains do not take
     * a minute. A stored stamp counts as everywhere, with the full floor after a restart of the phone.
     */
    private fun neverAsked(store: GateStore, clock: Clock) = object : GateStore by store {
        override fun load(key: String): GateStamp? = store.load(key) ?: GateStamp(clock.boot(), clock.elapsed(), clock.wall(), fails = 0)
    }

    /** One gate per ÖBB method, all with the same limits. */
    private fun oebb(key: String, store: GateStore, clock: Clock, onCancelled: (key: String, call: Gated<Nothing>) -> Unit) = Gate(
        key, gapMs = 60 * S, fromEnd = false,
        transport = longArrayOf(1 * MIN, 2 * MIN),
        refused = longArrayOf(2 * MIN, 4 * MIN, 8 * MIN, 15 * MIN),
        store = store, clock = clock, onCancelled = onCancelled,
    )
}

/**
 * Gate state in SharedPreferences, written with commit() because the gate relies on write-ahead. The failures of the
 * single services have an entry of their own beside the stamp, so that the stamp reads as it always did.
 */
class PrefsGateStore(private val prefs: SharedPreferences) : GateStore {
    override fun load(key: String): GateStamp? {
        val parts = prefs.getString(key, null)?.split('|') ?: return null
        if (parts.size != 4) return null
        return GateStamp(
            boot = parts[0].toIntOrNull() ?: return null,
            nextElapsed = parts[1].toLongOrNull() ?: return null,
            nextWall = parts[2].toLongOrNull() ?: return null,
            fails = parts[3].toIntOrNull() ?: return null,
            services = prefs.getString(key + SERVICES, null).orEmpty().split('|').mapNotNull { entry ->
                entry.substringAfter('=', "").toIntOrNull()?.let { entry.substringBefore('=') to it }
            }.toMap(),
        )
    }

    override fun commit(key: String, stamp: GateStamp): Boolean = prefs.edit().apply {
        putString(key, "${stamp.boot}|${stamp.nextElapsed}|${stamp.nextWall}|${stamp.fails}")
        if (stamp.services.isNotEmpty()) putString(key + SERVICES, stamp.services.entries.joinToString("|") { "${it.key}=${it.value}" })
    }.commit()

    private companion object {
        const val SERVICES = ":services"
    }
}
