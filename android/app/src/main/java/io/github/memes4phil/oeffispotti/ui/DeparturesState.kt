package io.github.memes4phil.oeffispotti.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.place.Access
import io.github.memes4phil.oeffispotti.departures.place.Positions
import io.github.memes4phil.oeffispotti.departures.place.Refusal
import io.github.memes4phil.oeffispotti.departures.place.Where
import io.github.memes4phil.oeffispotti.ui.model.StationPlan
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/** Keeps the [DeparturesState] while the phone is turned. It ends with the activity and is never written to disk. */
class KeptState : ViewModel() {
    var departures: DeparturesState? = null
}

/** What the departures screen reads from. */
class DeparturesSources(
    val times: DepartureTimes,
    val index: suspend () -> StopIndex,
    val positions: Positions,
    val stars: StarStore,
)

/**
 * What the departures screen remembers while the app is open, also when another tab is shown. In memory only: the
 * position is never stored.
 */
@Stable
class DeparturesState(access: Access) {
    var where by mutableStateOf<Where?>(null)
    var plan by mutableStateOf<StationPlan?>(null)

    /** Read again every time the screen returns. */
    var access by mutableStateOf(access)

    /** Whether Android wants the question for the position explained; read together with [access]. */
    var explain by mutableStateOf(false)
    var refusal by mutableStateOf(Refusal.NONE)

    /**
     * The searched station, by its number. It stays while the app is in use, also on other tabs, and is forgotten when
     * the app is closed or was left for longer than [PICKED_KEPT_MS]: the next day nobody looks for it any more.
     */
    var picked by mutableStateOf<Int?>(null)
    private var leftAt: Long? = null

    /** The app left the front, or is back. [elapsed]: milliseconds since boot. */
    fun left(elapsed: Long) {
        leftAt = elapsed
    }

    fun returned(elapsed: Long) {
        if (leftAt?.let { elapsed - it > PICKED_KEPT_MS } == true) picked = null
        leftAt = null
    }

    /** The last question: [explain] as it was then, and when, in milliseconds since boot. */
    var askedExplain = false
    var askedAt = 0L

    /**
     * Whether the departures are what the user sees, not another tab or an opened incident. The activity reads it when
     * the app comes to the front, before anything is drawn.
     */
    var shown = false

    /** A position has come or gone, and the plan for that is made with the next frame or once the stations are loaded. */
    private val planned: Boolean get() = plan.let { it != null && it.complete && it.located == (where is Where.Known) }

    /**
     * What to ask for, one request after the other; null when there is nothing to ask for. [NOT_YET] in the first
     * moments of the search: the limits allow one request every 15 s, so the first one must hold the nearest stations
     * already. Without any starred station it stays that way for as long as the search goes on. While the plan does
     * not fit the position yet, nothing new is said and the last request goes on.
     */
    fun requests(): Flow<TimesRequest?> = snapshotFlow {
        val where = where
        when {
            where == null || where == Where.Searching(long = false) -> Next(NOT_YET)
            !planned -> null
            else -> Next(plan?.request ?: if (where is Where.Searching) NOT_YET else null)
        }
    }.filterNotNull().map { it.request }

    private data class Next(val request: TimesRequest?)

    companion object {
        /** Long enough for a ride on which one looks up where to change. */
        const val PICKED_KEPT_MS = 3_600_000L

        /** Keeps the next slot free for stations that are not known yet, see [DepartureTimes.watch]. */
        val NOT_YET = TimesRequest(emptyList(), null)
    }
}

/**
 * Asks for what [requests] says until the caller is cancelled, then stops. The same stations in another order are the
 * same request; null means that there is nothing to ask for.
 */
suspend fun DepartureTimes.follow(requests: Flow<TimesRequest?>) {
    try {
        requests.distinctUntilChanged(::sameStations).collect { if (it != null) watch(it) else stop() }
    } finally {
        stop()
    }
}

/**
 * The departure times as one activity uses them. Two activities of the app can overlap for a moment, and the old one
 * stops after the new one has begun: only the one that asked last may stop. [front] is shared by all of them.
 */
class OwnTimes(private val source: DepartureTimes, private val front: AtomicReference<Any?>) : DepartureTimes by source {
    override fun watch(request: TimesRequest) {
        front.set(this)
        source.watch(request)
    }

    override fun stop() {
        if (front.get() === this) source.stop()
    }
}

private fun sameStations(a: TimesRequest?, b: TimesRequest?): Boolean =
    if (a == null || b == null) a == b else a.train == b.train && a.stops.toSet() == b.stops.toSet()
