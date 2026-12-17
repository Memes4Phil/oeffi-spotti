package io.github.memes4phil.oeffispotti.departures.place

import io.github.memes4phil.oeffispotti.departures.Fix
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.Walk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** What the user allows this app to know about the position. */
enum class Access {
    NONE,

    /** An area about 1.7 km wide: too rough to sort stations by distance. */
    APPROXIMATE,
    PRECISE,
}

/** The phone's position, as far as the departures screen needs it. Android stays behind this. */
interface Positions {
    /** Read it again every time the screen returns: the user can change it in the system's settings. */
    fun access(): Access

    /** Whether location is switched on on the phone: now, and at every change while collected. */
    fun switchedOn(): Flow<Boolean>

    /** A last known position at once, then the current one, then updates. Nothing is read once the collector is gone. */
    fun fixes(): Flow<Fix>
}

/** What the screen knows about where the user is. Kept in memory only. */
sealed interface Where {
    data object NoAccess : Where

    data object Approximate : Where

    data object SwitchedOff : Where

    /** No usable position yet; [long] once that has taken longer than [Finder.PATIENCE_MS]. */
    data class Searching(val long: Boolean) : Where

    /** [readAt]: when the position was taken, in milliseconds since boot. [accuracyM]: the user is this close to [at]. */
    data class Known(val at: GeoPoint, val readAt: Long, val accuracyM: Float = 0f) : Where
}

/** Turns permission, switch and positions into [Where]. [elapsed]: milliseconds since boot. */
class Finder(private val positions: Positions, private val elapsed: () -> Long) {
    /**
     * What holds in the moment the screen returns, before anything was read: a position that is no longer young is
     * forgotten, and a permission given in the meantime starts the search. [last]: what was known when it was left.
     */
    fun begin(last: Where?): Where = when (positions.access()) {
        Access.NONE -> Where.NoAccess
        Access.APPROXIMATE -> Where.Approximate
        Access.PRECISE -> young(last) ?: Where.Searching(long = false)
    }

    private fun young(last: Where?): Where.Known? = (last as? Where.Known)?.takeIf { elapsed() - it.readAt <= YOUNG_MS }

    /**
     * To be collected while the screen is visible, and only then. [last]: the result of [begin]; a position in it is
     * used until the next one comes.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun where(last: Where? = null): Flow<Where> = flow { emit(positions.access()) }.flatMapLatest { access ->
        when (access) {
            Access.NONE -> flowOf(Where.NoAccess)
            // Not even read: it could not sort the stations.
            Access.APPROXIMATE -> flowOf(Where.Approximate)
            Access.PRECISE -> positions.switchedOn().distinctUntilChanged().flatMapLatest { on -> if (on) search(last) else flowOf(Where.SwitchedOff) }
        }
    }

    private fun search(last: Where?): Flow<Where> = channelFlow {
        var known = young(last)
        var patience: Job? = null
        suspend fun searching() {
            known = null
            send(Where.Searching(long = false))
            patience = launch {
                delay(PATIENCE_MS)
                send(Where.Searching(long = true))
            }
        }
        known?.let { send(it) } ?: searching()
        positions.fixes().collect { fix ->
            val had = known
            val taken = elapsed() - fix.ageMs
            when {
                had != null && taken < had.readAt -> Unit
                usable(fix) -> {
                    patience?.cancel()
                    Where.Known(fix.at, taken, fix.accuracyM).let { known = it; send(it) }
                }
                had != null && contradicts(had, fix) -> searching()
            }
        }
    }

    companion object {
        /** An older position says where the user was, not where they are. */
        const val YOUNG_MS = 60_000L

        /** Stations are often only a few hundred metres apart: a position rougher than this would sort them wrongly. */
        const val ROUGH_M = 250f

        /** So long the starred lines wait for the position, so that one request can hold them and the nearest stations. */
        const val PATIENCE_MS = 3_000L

        fun usable(fix: Fix): Boolean = fix.ageMs <= YOUNG_MS && fix.accuracyM <= ROUGH_M

        /**
         * A position too rough to say where the user is can still say that they are no longer at [known]. A position
         * does not become wrong by its age alone: Android can fall silent for a while, for example under ground.
         */
        fun contradicts(known: Where.Known, fix: Fix): Boolean =
            fix.ageMs <= YOUNG_MS && Walk.metres(known.at, fix.at) > fix.accuracyM + ROUGH_M
    }
}

/** How the last question for the precise position ended, as far as this run of the app knows. */
enum class Refusal {
    NONE,

    /** Not allowed, but Android will ask again. */
    ONCE,

    /** Android answers for the user from now on, without asking: only the app's settings help. */
    FOR_GOOD,
    ;

    companion object {
        /** Android's own "no" comes back faster than a person can read a dialog and close it. */
        const val NO_DIALOG_MS = 600L

        /**
         * After an answer that did not allow the precise position. [before] and [after]: whether Android wanted the
         * question explained (shouldShowRequestPermissionRationale). That is also false before the very first
         * question and when the dialog was closed without an answer, so both values and the time are needed.
         */
        fun of(before: Boolean, after: Boolean, tookMs: Long): Refusal = when {
            after -> ONCE
            before -> FOR_GOOD
            tookMs < NO_DIALOG_MS -> FOR_GOOD
            else -> ONCE
        }
    }
}
