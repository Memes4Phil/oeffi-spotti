package io.github.memes4phil.oeffispotti.ui

import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.departures.Departure
import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.Fix
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.departures.Near
import io.github.memes4phil.oeffispotti.departures.SourceTimes
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TimesSnapshot
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.departures.Walk
import io.github.memes4phil.oeffispotti.departures.place.Access
import io.github.memes4phil.oeffispotti.departures.place.Positions
import io.github.memes4phil.oeffispotti.departures.stops.metresFrom
import io.github.memes4phil.oeffispotti.ui.model.Departures
import io.github.memes4phil.oeffispotti.ui.model.DeparturesModel
import io.github.memes4phil.oeffispotti.ui.model.Here
import io.github.memes4phil.oeffispotti.ui.model.Lang
import io.github.memes4phil.oeffispotti.ui.model.LineRow
import io.github.memes4phil.oeffispotti.ui.model.Star
import io.github.memes4phil.oeffispotti.ui.model.StationBlock
import io.github.memes4phil.oeffispotti.ui.model.StationPlan
import io.github.memes4phil.oeffispotti.ui.model.TimeCell
import io.github.memes4phil.oeffispotti.ui.model.TimeFmt
import io.github.memes4phil.oeffispotti.ui.model.TimeKind
import io.github.memes4phil.oeffispotti.ui.model.UiText
import java.io.File
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A Vienna wall time as epoch milliseconds. */
fun vienna(s: String): Long = LocalDateTime.parse(s).atZone(TimeFmt.VIENNA).toInstant().toEpochMilli()

/** The user stands here in these tests; [north] is a point that many metres away. */
val HERE = GeoPoint(48.2000, 16.3700)

fun north(metres: Int): GeoPoint = GeoPoint(HERE.lat + metres / 111_195.0, HERE.lon)

fun stop(diva: Int, metres: Int, name: String = "Station $diva", platforms: List<GeoPoint> = emptyList()) = Stop(diva, name, north(metres), platforms)

fun live(at: Long, planned: Long? = at) = Departure(planned = planned, live = at)

fun timetable(at: Long) = Departure(planned = at, live = null)

fun cancelled(at: Long) = Departure(planned = at, live = null, cancelled = true)

fun line(
    name: String, towards: String, vararg departures: Departure, platform: String? = "1", operator: Operator = Operator.WL, type: String? = null,
    direction: String? = null, at: GeoPoint? = null,
) = LineTimes(operator, name, type, towards, platform, departures.toList(), direction, at)

fun star(stop: Stop, line: String, towards: String, platform: String? = "1", direction: String? = null) =
    Star(Operator.WL, stop.diva, stop.name, stop.at.lat, stop.at.lon, line, null, towards, platform, direction)

fun star(station: TrainStation, line: String, towards: String) =
    Star(Operator.OEBB, null, station.name, station.at.lat, station.at.lon, line, null, towards, null)

/** A station list as the real one answers, from a few stations. [stopIds]: the station of each stop number. */
class FakeIndex(private val stops: List<Stop>, private val trains: List<TrainStation> = emptyList(), private val stopIds: Map<Int, Int> = emptyMap()) : StopIndex {
    override fun byStopId(stopId: Int): Stop? = stopIds[stopId]?.let { byDiva(it) }

    override fun near(at: GeoPoint, withinM: Int, limit: Int): List<Near<Stop>> =
        stops.map { Near(it, it.metresFrom(at)) }.filter { it.metres <= withinM }.sortedBy { it.metres }.take(limit)

    override fun nearestTrain(at: GeoPoint, withinM: Int): Near<TrainStation>? =
        trains.map { Near(it, Walk.metres(at, it.at)) }.filter { it.metres <= withinM }.minByOrNull { it.metres }

    override fun search(text: String, limit: Int): List<Stop> = stops.filter { it.name.contains(text, ignoreCase = true) }.take(limit)

    override fun byDiva(diva: Int): Stop? = stops.firstOrNull { it.diva == diva }
}

/** Writes down what it is asked for. */
class FakeTimes : DepartureTimes {
    override val times = MutableStateFlow(TimesSnapshot())
    val calls = ArrayList<Any>()

    override fun watch(request: TimesRequest) {
        calls += request
    }

    override fun stop() {
        calls += "stop"
    }

    override fun refresh() {
        calls += "refresh"
    }
}

class FakePositions(var access: Access = Access.PRECISE, val on: MutableStateFlow<Boolean> = MutableStateFlow(true), var fixes: Flow<Fix> = emptyFlow()) : Positions {
    override fun access() = access
    override fun switchedOn(): Flow<Boolean> = on
    override fun fixes(): Flow<Fix> = fixes
}

/** One screen: the stations around [HERE], what is known about them, and the clock. */
class Scene(
    val now: Long,
    val stops: List<Stop> = emptyList(),
    val trains: List<TrainStation> = emptyList(),
    val times: Map<Int, List<LineTimes>> = emptyMap(),
    val wl: SourceTimes = SourceTimes(TimesState.FRESH, answeredAt = now - 10_000),
    val trainTimes: List<LineTimes>? = null,
    val train: SourceTimes = SourceTimes(TimesState.FRESH, answeredAt = now - 20_000),
    val at: GeoPoint? = HERE,
    val stars: List<Star> = emptyList(),
    val picked: Stop? = null,
    val board: BoardModel? = null,
    val health: List<SourceHealth>? = null,
    val accuracyM: Float = 0f,
    val ageMs: Long = 0,
    /** The station of each stop number. */
    val stopIds: Map<Int, Int> = emptyMap(),
) {
    val index = FakeIndex(stops, trains, stopIds)
    val plan: StationPlan = StationPlan.of(index, at, stars, picked)

    fun model(lang: Lang = Lang.DE): DeparturesModel = Departures.build(
        snapshot = TimesSnapshot(times, wl, plan.train.takeIf { trainTimes != null }, trainTimes.orEmpty(), if (trainTimes != null) train else SourceTimes()),
        plan = plan, index = index, here = at?.let { Here(it, accuracyM, ageMs) }, stars = stars, marks = Departures.marks(board),
        messages = Departures.stopMessages(board, index),
        health = health, now = now, lang = lang,
    )
}

fun UiText.de(): String = StringsXml.DE.resolve(this)

fun UiText.en(): String = StringsXml.EN.resolve(this)

/** A cell as it reads: "4 min", "(12 min)" for a timetable time, "23:04 entfällt"; "-" in front when it is dimmed. */
fun TimeCell.reads(lang: Lang = Lang.DE): String {
    val words = listOfNotNull(value, unit).joinToString(" ") { StringsXml.of(lang).resolve(it) }
    return (if (reachable) "" else "-") + if (kind == TimeKind.TIMETABLE) "($words)" else words
}

/** A row as it reads: "U1 Leopoldau: 4 min, 12 min", or its note. */
fun LineRow.reads(lang: Lang = Lang.DE): String =
    "${line.name} $towards: " + (note?.let { StringsXml.of(lang).resolve(it) } ?: times.joinToString(", ") { it.reads(lang) })

fun StationBlock.reads(lang: Lang = Lang.DE): List<String> = rows.map { it.reads(lang) }

/** The recorded answer for eight stations, read just far enough for these tests. The app's own reader is elsewhere. */
object RecordedMonitor {
    /** When the operator made the answer, by its own clock. */
    val SERVER_TIME = vienna("2026-12-16T23:00:20")

    val ASKED = listOf(60201040, 60201848, 60201875, 60200899, 60201421, 60201747, 60201427, 60201042)

    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ")

    val stops: Map<Int, List<LineTimes>> by lazy {
        val dir = checkNotNull(System.getProperty("fixtures.dir")) { "system property fixtures.dir is not set" }
        val root = Json.parseToJsonElement(File(dir, "raw/20261216T2255/wl/01-monitor-8-stations.json").readText()).jsonObject
        val monitors = root.getValue("data").jsonObject.getValue("monitors").jsonArray.map { it.jsonObject }
        val out = monitors.groupBy { it.getValue("locationStop").jsonObject.getValue("properties").jsonObject.text("name")!!.toInt() }
            .mapValues { (_, list) -> list.flatMap { m -> (m.getValue("lines") as JsonArray).flatMap { lineTimes(it.jsonObject) } } }
        ASKED.associateWith { out[it].orEmpty() }
    }

    /** The destination of the vehicle counts, as in the app: one direction of a line can have several. */
    private fun lineTimes(l: JsonObject): List<LineTimes> =
        l.getValue("departures").jsonObject.getValue("departure").jsonArray.map { it.jsonObject }.groupBy { it.getValue("vehicle").jsonObject.text("towards")!! }.map { (towards, list) ->
            val vehicle = list.first().getValue("vehicle").jsonObject
            LineTimes(
                Operator.WL, vehicle.text("name")!!, vehicle.text("type"), towards, vehicle.text("platform"),
                list.map { d -> d.getValue("departureTime").jsonObject.let { Departure(it.time("timePlanned"), it.time("timeReal")) } },
            )
        }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun JsonObject.time(key: String): Long? = text(key)?.let { OffsetDateTime.parse(it, TIME).toInstant().toEpochMilli() }
}
