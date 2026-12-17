package io.github.memes4phil.oeffispotti.departures

import io.github.memes4phil.oeffispotti.core.model.Operator
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/*
 * The shared types of the departures screen: where the stops are, what leaves there, and how the screen asks for it.
 * The user's position stays in the phone's memory. It is never written to disk or to a log and never sent: requests
 * name stops and stations only.
 */

data class GeoPoint(val lat: Double, val lon: Double)

/** One position of the phone. [ageMs] is how old it was when it was read. */
data class Fix(val at: GeoPoint, val accuracyM: Float, val ageMs: Long)

/**
 * A Wiener Linien station. [diva] is the number the departures service is asked with. [platforms] are the places where
 * one really boards: at a big interchange they lie hundreds of metres from [at], the station's own point. Distances are
 * measured to the nearest of them, and to [at] only when none is known.
 */
data class Stop(val diva: Int, val name: String, val at: GeoPoint, val platforms: List<GeoPoint> = emptyList())

/** A train station. Its ÖBB number is looked up once by [name] and [at] (a public place) and kept on the phone. */
data class TrainStation(val name: String, val at: GeoPoint)

/** [metres] is the straight line. */
data class Near<out T>(val place: T, val metres: Int)

/** The stations shipped with the app. Pure and fast enough for the main thread once it is loaded. */
interface StopIndex {
    /** Nearest first, at most [limit], none farther than [withinM]. */
    fun near(at: GeoPoint, withinM: Int = NEAR_M, limit: Int = NEAR_LIMIT): List<Near<Stop>>

    /** The nearest train station within [withinM]; null when there is none. */
    fun nearestTrain(at: GeoPoint, withinM: Int = TRAIN_M): Near<TrainStation>?

    /** Best match first. Case, umlauts (ü, ue, u), ß and punctuation do not matter. Empty for a blank text. */
    fun search(text: String, limit: Int = 20): List<Stop>

    fun byDiva(diva: Int): Stop?

    /** The station of one platform, by the stop number that disruptions use. */
    fun byStopId(stopId: Int): Stop? = null

    companion object {
        const val NEAR_M = 1_000
        const val NEAR_LIMIT = 8
        const val TRAIN_M = 2_000
    }
}

/** One departure. Times are epoch milliseconds. */
data class Departure(
    val planned: Long?,
    /** The live estimate; null when the operator only knows the timetable. */
    val live: Long?,
    val cancelled: Boolean = false,
    /** A step-free vehicle; null when unknown. */
    val stepFree: Boolean? = null,
) {
    val at: Long? get() = live ?: planned
}

/** The next departures of one line in one direction from one platform, earliest first. */
data class LineTimes(
    val operator: Operator,
    /** As on the vehicle: "U1", "5B", "O", "S 45" is written "S45". The same spelling as in the incidents. */
    val line: String,
    /** The operator's vehicle type (ptTram, ptMetro, ...); null for ÖBB. */
    val type: String?,
    val towards: String,
    val platform: String?,
    val departures: List<Departure>,
    /** The operator's own direction of travel; the same for every destination of one way. Null when it says nothing. */
    val direction: String? = null,
    /** Where this line leaves; null when unknown. */
    val at: GeoPoint? = null,
)

enum class TimesState {
    /** Nothing asked yet, or the first answer is still under way. */
    LOADING,

    /** The last answer is at most [FRESH_MS] old. */
    FRESH,

    /** There was an answer, but it is older than that. The times shown are from [SourceTimes.answeredAt]. */
    STALE,

    /** The operator answered with a refusal. */
    REFUSED,

    /** No answer at all: no network, timeout. */
    NO_ANSWER,
    ;

    companion object {
        const val FRESH_MS = 90_000L
    }
}

/** How one operator's times stand. [answeredAt] and [nextAt] are epoch milliseconds. */
data class SourceTimes(
    val state: TimesState = TimesState.LOADING,
    val answeredAt: Long? = null,
    /** Earliest next request the limits allow; null when nothing is planned. */
    val nextAt: Long? = null,
    /** Short token for the health view, never a message or an address. */
    val why: String? = null,
)

/** What is known now. The last good times stay here after a failure; [wl] and [train] say how old they are. */
data class TimesSnapshot(
    /**
     * By [Stop.diva]: exactly the stations of the latest good answer, so [SourceTimes.answeredAt] of [wl] is the age of
     * all of them. One that was asked for but has no departures maps to an empty list; one that is missing here has not
     * been answered yet.
     */
    val stops: Map<Int, List<LineTimes>> = emptyMap(),
    val wl: SourceTimes = SourceTimes(),
    val trainStation: TrainStation? = null,
    val trains: List<LineTimes> = emptyList(),
    val train: SourceTimes = SourceTimes(),
)

/** What the visible screen wants: Wiener Linien stations (all in one request) and at most one train station. */
data class TimesRequest(val stops: List<Int>, val train: TrainStation?)

interface DepartureTimes {
    val times: StateFlow<TimesSnapshot>

    /**
     * Called while the departures screen is visible; a new request replaces the old one. Keeps asking until [stop].
     * Call it the moment the screen becomes visible, with no stations while the position is still unknown: that keeps
     * the next Wiener Linien slot free for the departures for up to [FIRST_WAIT_MS]. After that the disruption list
     * goes first. When the app opens on another screen nothing is held back.
     * Never faster than the shared limits: 15 s between any two Wiener Linien calls, 60 s between two ÖBB calls of
     * one method. Safe on the main thread.
     */
    fun watch(request: TimesRequest)

    /** The screen is gone: nothing more is asked. */
    fun stop()

    /** Ask again as soon as the limits allow. */
    fun refresh()

    companion object {
        /** How long the first slot stays reserved for stations that are not known yet. */
        const val FIRST_WAIT_MS = 5_000L
    }
}

object Walk {
    private const val DETOUR = 1.3
    private const val METRES_PER_MINUTE = 80.0

    /** Rough walking time for a straight line of [metres], in whole minutes, at least 1. */
    fun minutes(metres: Int): Int = ceil(metres * DETOUR / METRES_PER_MINUTE).toInt().coerceAtLeast(1)

    /** Straight line in metres; exact enough within a city. */
    fun metres(a: GeoPoint, b: GeoPoint): Int {
        val dy = (a.lat - b.lat) * 111_195.0
        val dx = (a.lon - b.lon) * 111_195.0 * cos(Math.toRadians((a.lat + b.lat) / 2))
        return hypot(dx, dy).roundToInt()
    }
}
