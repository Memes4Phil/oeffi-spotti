package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import io.github.memes4phil.oeffispotti.departures.Departure
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.poll.HttpRes
import io.github.memes4phil.oeffispotti.poll.Outcome
import io.github.memes4phil.oeffispotti.poll.list
import io.github.memes4phil.oeffispotti.poll.obj
import io.github.memes4phil.oeffispotti.poll.parseObject
import io.github.memes4phil.oeffispotti.poll.text
import io.github.memes4phil.oeffispotti.poll.token
import kotlinx.serialization.json.JsonObject

/**
 * Wiener Linien monitor: the next departures of several stations in one GET.
 * Healthy: HTTP 200, a JSON object, message.messageCode == 1 and a data object.
 * A refusal never carries the body: it would name the stations that were asked for.
 */
internal object WlMonitor {
    const val URL = "https://www.wienerlinien.at/ogd_realtime/monitor"

    /** Stations in one request; eight are known to work. */
    const val MAX_STOPS = 8

    /** The operator's message code for "no data in the database". */
    const val NO_DATA = 322

    /**
     * Always in the order of the numbers: the order the screen asks in is nearest first, and that alone would give
     * the user's position away to some 17 m.
     */
    fun url(stops: List<Int>): String = stops.sorted().joinToString("&", "$URL?") { "diva=$it" }

    /**
     * The departures of every station in [asked]; a station the answer leaves out has none. Null when the operator
     * has no data at all right now: that is an answer and not a refusal, so it must not pause the disruption list, but
     * it does not say that nothing leaves.
     * Refused tokens: http_<status>, non_json, mc_<messageCode>, no_data.
     */
    fun read(res: HttpRes, asked: List<Int>): Outcome<Map<Int, List<LineTimes>>?> = when (res) {
        is HttpRes.NoAnswer -> Outcome.Failed(res.kind, res.timeout)
        is HttpRes.Answer -> readAnswer(res, asked)
    }

    private fun readAnswer(res: HttpRes.Answer, asked: List<Int>): Outcome<Map<Int, List<LineTimes>>?> {
        fun refused(why: String) = Outcome.Refused(why, res.code, res.bytes)
        if (res.code != 200) return refused("http_${res.code}")
        val root = parseObject(res.body) ?: return refused("non_json")
        val code = root["message"].obj()?.get("messageCode").text()
        if (code?.toIntOrNull() == NO_DATA) return Outcome.Ok(null)
        if (code?.toIntOrNull() != 1) return refused("mc_${token(code)}")
        val data = root["data"].obj() ?: return refused("no_data")

        val groups = asked.associateWith { LinkedHashMap<LineTimes, MutableList<Departure>>() }
        // Where each line leaves. Not part of the key: two entries of one platform may differ by a few metres.
        val places = HashMap<Pair<Int, LineTimes>, GeoPoint>()
        for (entry in data["monitors"].list()) {
            val monitor = entry.obj() ?: continue
            val diva = monitor["locationStop"].obj()?.get("properties").obj()?.get("name").text()?.toIntOrNull()
            val group = groups[diva] ?: continue
            val place = place(monitor)
            for (line in monitor["lines"].list()) {
                for (key in addLine(line.obj() ?: continue, group)) if (place != null) places.putIfAbsent(diva!! to key, place)
            }
        }
        return Outcome.Ok(groups.mapValues { (diva, group) -> group.collect().map { it.copy(at = places[diva to it.copy(departures = emptyList())]) } })
    }

    /** The platform's position; null when the answer has none that can be in or around Vienna. */
    private fun place(monitor: JsonObject): GeoPoint? {
        val (lon, lat) = monitor["locationStop"].obj()?.get("geometry").obj()?.get("coordinates").list()
            .map { it.text()?.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return null
        return if (lat != null && lon != null && lat in 47.5..49.0 && lon in 15.5..17.5) GeoPoint(lat, lon) else null
    }

    /**
     * The vehicle's own line, destination and platform win: a short trip ends before the destination of its line.
     * Returns the keys it added to.
     */
    private fun addLine(line: JsonObject, group: MutableMap<LineTimes, MutableList<Departure>>): Set<LineTimes> {
        val keys = LinkedHashSet<LineTimes>()
        for (entry in line["departures"].obj()?.get("departure").list()) {
            val departure = entry.obj() ?: continue
            val vehicle = departure["vehicle"].obj()
            fun field(name: String) = vehicle?.get(name).text()?.trim().orEmpty().ifEmpty { line[name].text()?.trim().orEmpty() }
            val time = departure["departureTime"].obj()
            val planned = SourceTime.wl(time?.get("timePlanned").text())
            val live = SourceTime.wl(time?.get("timeReal").text())
            val name = field("name")
            if (name.isEmpty() || (planned == null && live == null)) continue
            val key = LineTimes(
                Operator.WL, name, field("type").ifEmpty { null }, field("towards"), field("platform").ifEmpty { null }, emptyList(),
                direction = field("richtungsId").ifEmpty { null },
            )
            keys += key
            // The line's own barrierFree is true even where single vehicles are not.
            val stepFree = vehicle?.get("barrierFree").text()?.toBooleanStrictOrNull()
            group.getOrPut(key) { ArrayList() } += Departure(planned, live, stepFree = stepFree)
        }
        return keys
    }
}

/** Groups in the order of the answer, the departures of each group earliest first. */
internal fun Map<LineTimes, List<Departure>>.collect(): List<LineTimes> =
    map { (line, departures) -> line.copy(departures = departures.sortedBy { it.at }) }
