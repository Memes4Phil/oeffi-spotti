package io.github.memes4phil.oeffispotti.departures.stops

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.Near
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.departures.Walk

/** Metres to the nearest place where one boards; to the station's own point when none is known. */
fun Stop.metresFrom(at: GeoPoint): Int = platforms.minOfOrNull { Walk.metres(at, it) } ?: Walk.metres(at, this.at)

/** The station list in memory. Every question walks the whole list, which is short enough for that. */
class StopList private constructor(private val entries: List<Entry>, val trainStations: List<TrainStation>) : StopIndex {
    /** [keys] are the names the station is found by, see [StopNames.keys]. [stopIds] are the numbers of all its platforms. */
    private class Entry(val stop: Stop, val keys: List<String>, val stopIds: List<Int>) {
        /** No platform is farther from the station's own point. */
        val reach = stop.platforms.maxOfOrNull { Walk.metres(stop.at, it) } ?: 0
    }

    /** A station found under a name of [length] characters. */
    private class Hit(val stop: Stop, val rank: Int, val length: Int)

    private val byDiva = entries.associate { it.stop.diva to it.stop }
    private val byStopId = entries.flatMap { entry -> entry.stopIds.map { it to entry.stop } }.toMap()

    val stops: List<Stop> get() = entries.map { it.stop }

    override fun near(at: GeoPoint, withinM: Int, limit: Int): List<Near<Stop>> {
        if (!at.isKnown()) return emptyList()
        return entries
            // Looks at the platforms only where one of them can be near enough.
            .filter { Walk.metres(at, it.stop.at) - it.reach - SLACK_M <= withinM }
            .map { Near(it.stop, it.stop.metresFrom(at)) }
            .filter { it.metres <= withinM }
            .sortedBy { it.metres }
            .take(limit.coerceAtLeast(0))
    }

    override fun nearestTrain(at: GeoPoint, withinM: Int): Near<TrainStation>? {
        if (!at.isKnown()) return null
        return trainStations.map { Near(it, Walk.metres(at, it.at)) }.minByOrNull { it.metres }?.takeIf { it.metres <= withinM }
    }

    override fun search(text: String, limit: Int): List<Stop> {
        val typed = StopNames.Typed(text)
        if (typed.isBlank) return emptyList()
        return entries
            .mapNotNull { entry -> entry.keys.mapNotNull { key -> typed.rank(key)?.let { Hit(entry.stop, it, key.length) } }.minWithOrNull(BEST) }
            .sortedWith(BEST)
            .take(limit.coerceAtLeast(0))
            .map { it.stop }
    }

    override fun byDiva(diva: Int): Stop? = byDiva[diva]

    override fun byStopId(stopId: Int): Stop? = byStopId[stopId]

    companion object {
        private val BEST = compareBy<Hit>({ it.rank }, { it.length }, { it.stop.name }, { it.stop.diva })

        /** Distances are rounded, and measured a little differently from each point. */
        private const val SLACK_M = 10

        /** The steps of the platforms in one degree. */
        private const val STEPS = 100_000.0

        /** The packed files in `assets/stops`, written by `tools/build-stops.mjs`, which also describes their lines. */
        const val STATIONS = "stations.txt"
        const val TRAINS = "trains.txt"

        /** A line that is empty or damaged is left out; of two lines with one number the first counts. */
        fun parse(stations: String, trains: String): StopList = StopList(
            stations.lineSequence().mapNotNull(::station).distinctBy { it.stop.diva }.toList(),
            trains.lineSequence().mapNotNull(::train).toList(),
        )

        private fun station(line: String): Entry? {
            val cells = line.split(';')
            if (cells.size < 4) return null
            val diva = cells[0].toIntOrNull() ?: return null
            val at = point(cells[1], cells[2]) ?: return null
            val name = cells[3].trim()
            if (name.isEmpty()) return null
            val platforms = cells.getOrElse(4) { "" }.split(',').mapNotNull { platform(it, at) }
            return Entry(
                Stop(diva, name, at, platforms.mapNotNull { it.second }.distinct()),
                (listOf(name) + cells.drop(5)).flatMap(StopNames::keys),
                platforms.map { it.first },
            )
        }

        /** The number of a platform, and where it is when that is known. */
        private fun platform(cell: String, station: GeoPoint): Pair<Int, GeoPoint?>? {
            val numbers = cell.split(' ').map { it.toIntOrNull() ?: return null }
            return when (numbers.size) {
                1 -> numbers[0] to null
                3 -> numbers[0] to GeoPoint(station.lat + numbers[1] / STEPS, station.lon + numbers[2] / STEPS)
                else -> null
            }
        }

        private fun train(line: String): TrainStation? {
            val cells = line.split(';')
            if (cells.size < 3) return null
            val at = point(cells[0], cells[1]) ?: return null
            val name = cells[2].trim()
            return if (name.isEmpty()) null else TrainStation(name, at)
        }

        private fun point(lat: String, lon: String): GeoPoint? {
            val at = GeoPoint(lat.toDoubleOrNull() ?: return null, lon.toDoubleOrNull() ?: return null)
            return at.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
        }

        /** [Walk.metres] cannot measure from a position that is not a number. */
        private fun GeoPoint.isKnown() = !lat.isNaN() && !lon.isNaN()
    }
}
