package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.departures.Walk
import io.github.memes4phil.oeffispotti.departures.stops.metresFrom
import kotlin.math.cos
import kotlin.math.sin

/**
 * Which stations are asked for. One request holds at most [MAX] of them and one train station.
 *
 * The operators see every request. From the eight stations nearest to the user they could work out where the user is, to
 * within a few dozen metres. So the position decides one thing only: the [anchor], the station nearest to the user.
 * Everything that is asked for follows from the anchor, the starred lines and the searched station, and is the same for
 * everybody near that station. What is shown of the answer ([nearby], distances, order) uses the real position.
 */
data class StationPlan(
    /** The station nearest to the user; null without a position, or with no station within reach. */
    val anchor: Stop?,
    /** What is asked for; the searched station first, then the anchor. */
    val stops: List<Stop>,
    /** The [Stop.diva] of those [stops] that are shown as stations near the user. */
    val nearby: Set<Int>,
    /** The station the user searched for. */
    val picked: Stop?,
    val train: TrainStation?,
    /** The [Star.place] of the starred lines that count here: near the anchor, or anywhere when there is none. */
    val mine: Set<String>,
    /** Another train station that is clearly nearer to the user than [train]. */
    val nearerTrain: TrainStation? = null,
    /** Whether there are stations within reach that are not asked for and so not shown. */
    val more: Boolean = false,
    /** Whether a position was known. Without one, [stops] and [train] come from the starred lines. */
    val located: Boolean,
    /** False while the position is known but the station list is still being loaded. */
    val complete: Boolean = true,
) {
    /** Null when there is nothing to ask for. The numbers are sorted: their order would name the anchor. */
    val request: TimesRequest? get() = if (stops.isEmpty() && train == null) null else TimesRequest(stops.map { it.diva }.sorted(), train)

    companion object {
        const val MAX = 8

        /** The anchor and its first neighbours, which are always asked for. The other places go to starred stations first. */
        const val NEAREST = 5

        /** A starred station is worth a longer walk than any other: as far as the train station may be. */
        const val STAR_M = StopIndex.TRAIN_M

        /** A station that is already shown stays a little beyond the limit, so that it does not come and go. */
        const val KEEP_M = StopIndex.NEAR_M + 250

        /**
         * Another station must be nearer by this much before it becomes the anchor. Going to and fro between two
         * anchors would cost requests and tell that the user is just between them.
         */
        const val LEAD_M = 75

        /** Another train station is named when it is nearer than the one that is asked for by this much. */
        const val NEARER_TRAIN_M = 150

        /** [index] is null while the station list is being loaded, [at] while the position is not known. */
        fun of(index: StopIndex?, at: GeoPoint?, stars: List<Star>, picked: Stop?): StationPlan = next(null, index, at, stars, picked)

        /** The plan after the position, the stars or the searched station changed. [old]: the one before. */
        fun next(old: StationPlan?, index: StopIndex?, at: GeoPoint?, stars: List<Star>, picked: Stop?): StationPlan {
            val anchor = if (at != null && index != null) anchor(old?.anchor, index, at) else null
            // From here on the request no longer depends on the position, except where no station is near at all: then
            // the train station nearest to the user takes the place of the anchor.
            val from = anchor?.at ?: at?.let { index?.nearestTrain(it)?.place?.at }
            val around = when {
                anchor == null -> emptyList()
                anchor.diva == old?.anchor?.diva && old.around.isNotEmpty() -> old.around
                else -> listOf(anchor) + neighbours(checkNotNull(index), anchor)
            }
            val starred = stars.mapNotNull { it.stop }.distinctBy { it.diva }.map { index?.byDiva(it.diva) ?: it }
                .let { all -> if (anchor == null) all else all.filter { it.metresFrom(anchor.at) <= STAR_M }.sortedBy { it.metresFrom(anchor.at) } }
            val starredTrains = stars.mapNotNull { it.trainStation }.distinctBy { it.name }
                .let { all -> if (at == null) all else all.filter { from != null && Walk.metres(from, it.at) <= STAR_M }.sortedBy { Walk.metres(checkNotNull(from), it.at) } }
            val stops = (listOfNotNull(picked) + around.take(NEAREST) + starred + around.drop(NEAREST)).distinctBy { it.diva }.take(MAX)
            val train = starredTrains.firstOrNull() ?: from?.let { index?.nearestTrain(it)?.place }

            // What is shown: by the real position.
            val nearby = if (at == null || anchor == null) emptySet() else stops.filter {
                val metres = it.metresFrom(at)
                metres <= StopIndex.NEAR_M || metres <= KEEP_M && it.diva in old?.nearby.orEmpty()
            }.map { it.diva }.toSet()
            return StationPlan(
                anchor = anchor,
                stops = stops,
                nearby = nearby,
                picked = picked,
                train = train,
                mine = (starred.map { it.diva.toString() } + starredTrains.map { "train:${it.name}" }).toSet(),
                nearerTrain = at?.let { index?.nearestTrain(it) }?.takeIf { train != null && it.metres + NEARER_TRAIN_M < Walk.metres(at, train.at) }?.place,
                more = at != null && index != null && index.near(at, limit = MAX + 1).any { it.place.diva !in nearby },
                located = at != null,
                complete = at == null || index != null,
            ).also { it.around = around }
        }

        /** The nearest station; the old one as long as it is hardly farther. */
        private fun anchor(old: Stop?, index: StopIndex, at: GeoPoint): Stop? {
            val nearest = index.near(at, limit = 1).firstOrNull()
            if (old != null && old.metresFrom(at).let { it <= KEEP_M && (nearest == null || it < nearest.metres + LEAD_M) }) return old
            return nearest?.place
        }

        /** How far around a station is looked for its neighbours, and how many of them are compared. */
        private const val AROUND_M = 3_000
        private const val CANDIDATES = 40

        /** The places looked at: rings around the station, this many metres apart, with this many places each. */
        private const val RING_M = 100
        private const val RING_PLACES = 24

        /** What it counts to be second, third, fourth and fifth nearest at such a place. */
        private val WEIGHTS = doubleArrayOf(4.0, 3.0, 1.0, 0.3)

        private const val METRES_PER_DEGREE = 111_195.0

        /**
         * The neighbours of a station, the most useful first: those that are second, third and so on at the places
         * around it where it is itself the nearest. They come from the station list alone and are the same for everybody
         * there. Taking the stations nearest to its own point would miss the real second nearest of the user several
         * times as often.
         */
        private fun neighbours(index: StopIndex, station: Stop): List<Stop> {
            val others = index.near(station.at, withinM = AROUND_M, limit = CANDIDATES).map { it.place }.filter { it.diva != station.diva }
            val score = HashMap<Int, Double>()
            val perLon = METRES_PER_DEGREE * cos(Math.toRadians(station.at.lat))
            for (ring in RING_M..StopIndex.NEAR_M step RING_M) for (i in 0 until RING_PLACES) {
                val angle = 2 * Math.PI * i / RING_PLACES
                val place = GeoPoint(station.at.lat + ring * cos(angle) / METRES_PER_DEGREE, station.at.lon + ring * sin(angle) / perLon)
                val own = station.metresFrom(place)
                if (own > StopIndex.NEAR_M) continue
                val metres = others.map { it.diva to it.metresFrom(place) }
                if (metres.any { it.second < own }) continue
                metres.filter { it.second <= StopIndex.NEAR_M }.sortedBy { it.second }.take(WEIGHTS.size).forEachIndexed { rank, (diva, _) ->
                    score[diva] = (score[diva] ?: 0.0) + WEIGHTS[rank]
                }
            }
            // Stable: those that never count follow by their distance from the station.
            return others.sortedByDescending { score[it.diva] ?: 0.0 }
        }
    }

    /** The anchor and its neighbours, kept so that they are worked out once per anchor. */
    private var around: List<Stop> = emptyList()
}
