package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.TrainStation
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * A starred line: one line in one direction at one station. It carries the station's own name and position (a public
 * place), so that it works without the user's position and before the station list is loaded.
 */
@Serializable
data class Star(
    val operator: Operator,
    /** [Stop.diva]; null at a train station. */
    val diva: Int? = null,
    val station: String,
    val lat: Double,
    val lon: Double,
    val line: String,
    val type: String? = null,
    /** The destination as it read when the line was starred. */
    val towards: String,
    /** The platform it left from; null when there was none or more than one. */
    val platform: String? = null,
    /** The operator's own direction of travel, see [LineTimes.direction]; null when it named none or both. */
    val direction: String? = null,
) {
    val at: GeoPoint get() = GeoPoint(lat, lon)

    /** The Wiener Linien station to ask for; null for a train. */
    val stop: Stop? get() = diva?.let { Stop(it, station, at) }

    val trainStation: TrainStation? get() = if (diva == null) TrainStation(station, at) else null

    /** Where it leaves: the same for all starred lines of one station. */
    val place: String get() = diva?.toString() ?: "train:$station"

    /** Two stars with the same id are the same star, however the destination is spelled. */
    val id: String get() = "$place|$line|${Directions.key(towards)}"
}

/** One line in one direction at one station: what the operator lists per platform, put together. Earliest first. */
data class Direction(
    val operator: Operator,
    val line: String,
    val type: String?,
    val towards: String,
    val platforms: Set<String>,
    /** The operator's own directions of travel ([LineTimes.direction]); empty when it names none. */
    val ways: Set<String>,
    /** Where it leaves, one entry per platform; null where the operator does not say. */
    val places: List<GeoPoint?>,
    val times: LineTimes,
) {
    /** The same line and direction at another station has the same key. */
    val key: String get() = "$operator|$line|${Directions.key(towards)}"
}

object Directions {
    private val SPACE = Regex("\\s+")
    private val INTERCHANGE = setOf("S", "U", "SU", "S+U")

    /**
     * The destination without its spelling: the operator writes "Praterstern S U", "Praterstern SU", "PRATERSTERN"
     * and "Praterstern" for the same place, depending on the stop.
     */
    fun key(towards: String): String {
        val words = towards.trim().uppercase(Locale.ROOT).split(SPACE)
        return words.dropLastWhile { it in INTERCHANGE }.ifEmpty { words }.joinToString(" ")
    }

    /** One entry per line and direction, also when the line leaves from several platforms of the station. */
    fun of(times: List<LineTimes>): List<Direction> = times.groupBy { Triple(it.operator, it.line, key(it.towards)) }.values.map { same ->
        val first = same.first()
        Direction(
            operator = first.operator,
            line = first.line,
            type = first.type,
            towards = first.towards,
            platforms = same.mapNotNull { it.platform }.toSet(),
            ways = same.mapNotNull { it.direction }.toSet(),
            places = same.map { it.at },
            times = if (same.size == 1) first else first.copy(departures = same.flatMap { it.departures }.sortedBy { it.at ?: Long.MAX_VALUE }),
        )
    }
}

/** What the stars mean. Pure; StarStore keeps them. */
object Stars {
    /**
     * One tap on the star of a row. [covering]: the stars that fill it now. Without any, [star] is added. Otherwise all
     * of them go: one that stayed would leave the tapped star filled.
     */
    fun tap(stars: List<Star>, star: Star, covering: List<Star>): List<Star> {
        if (covering.isEmpty()) return stars.filter { it.id != star.id } + star
        val gone = covering.map { it.id }.toSet()
        return stars.filter { it.id !in gone }
    }

    fun of(d: Direction, stop: Stop): Star = of(d, stop.diva, stop.name, stop.at)

    fun of(d: Direction, station: TrainStation): Star = of(d, null, station.name, station.at)

    private fun of(d: Direction, diva: Int?, station: String, at: GeoPoint) =
        Star(d.operator, diva, station, at.lat, at.lon, d.line, d.type, d.towards, d.platforms.singleOrNull(), d.ways.singleOrNull())

    /**
     * What a star stands for among the directions of its own station, the starred destination first. At Wiener Linien
     * the last stop changes from trip to trip ("Seestadt", then "Aspernstraße"; in the evening "Quellenplatz" instead
     * of "Raxstraße"): one star covers every destination of its direction of travel, and every row shows its real
     * destination. For trains only the destination counts.
     */
    fun match(star: Star, directions: List<Direction>): List<Direction> =
        directions.filter { it.operator == star.operator && it.line == star.line && (named(star, it) || sameWay(star, it)) }.sortedBy { !named(star, it) }

    private fun named(star: Star, d: Direction) = Directions.key(d.towards) == Directions.key(star.towards)

    /** The operator's own word first: during works both directions can leave from one platform. A platform counts without it. */
    private fun sameWay(star: Star, d: Direction): Boolean = when {
        star.operator != Operator.WL -> false
        star.direction != null && d.ways.isNotEmpty() -> star.direction in d.ways
        else -> star.platform != null && star.platform in d.platforms
    }

    /**
     * The stars that cover each starred direction of one station, by [Direction.key]; the one that names its
     * destination first. [stars]: those of that station.
     */
    fun covering(stars: List<Star>, directions: List<Direction>): Map<String, List<Star>> = directions
        .associate { d -> d.key to stars.filter { match(it, listOf(d)).isNotEmpty() }.sortedBy { !named(it, d) } }
        .filterValues { it.isNotEmpty() }

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(stars: List<Star>): String = json.encodeToString(stars)

    /** Nothing for a text this version cannot read. */
    fun decode(text: String): List<Star> = try {
        json.decodeFromString<List<Star>>(text)
    } catch (e: SerializationException) {
        emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }
}
