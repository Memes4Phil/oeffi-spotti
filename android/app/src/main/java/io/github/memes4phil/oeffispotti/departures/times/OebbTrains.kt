package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.departures.Departure
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.poll.HttpRes
import io.github.memes4phil.oeffispotti.poll.OebbConfig
import io.github.memes4phil.oeffispotti.poll.Outcome
import io.github.memes4phil.oeffispotti.poll.list
import io.github.memes4phil.oeffispotti.poll.obj
import io.github.memes4phil.oeffispotti.poll.parseObject
import io.github.memes4phil.oeffispotti.poll.text
import io.github.memes4phil.oeffispotti.poll.token
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The two ÖBB requests of the departures screen, each one POST to /gate with the field set of the recorded
 * request; a field the gate does not know is refused.
 * - LocGeoPos: the number of a train station, from the station's own published coordinates.
 * - StationBoard: the next trains of that station.
 * Healthy: HTTP 200, top-level err "OK" and svcResL[0].err "OK". A refusal never carries the body.
 */
internal object OebbTrains {
    /** Product classes: 1 to 8 long distance, 16 regional, 32 S-Bahn. */
    private const val TRAINS = 1 or 2 or 4 or 8 or 16 or 32

    /** The private long-distance trains have a class of their own. */
    private const val PRIVATE_TRAINS = 4096
    private const val BOARD = TRAINS or PRIVATE_TRAINS

    /** Farther from the published coordinates it is another station: neighbours lie more than 500 m apart. */
    private const val SAME_STATION_M = 500

    /** Large, because bus and tram stops count too and some are nearer than the platforms. */
    private const val MAX_STOPS = 50
    private const val MAX_TRAINS = 40
    private const val MINUTES = 120

    private val VIENNA: ZoneId = ZoneId.of("Europe/Vienna")
    private val DATE = DateTimeFormatter.ofPattern("uuuuMMdd")
    private val TIME = DateTimeFormatter.ofPattern("HHmmss")
    private val NUMBER = Regex("[0-9]+")
    private val SPACE = Regex("\\s+")

    // --- requests -------------------------------------------------------------------------------

    fun stationBody(config: OebbConfig, at: GeoPoint): String = body(config, "LocGeoPos") {
        putJsonObject("ring") {
            putJsonObject("cCrd") {
                put("x", (at.lon * 1_000_000).roundToInt())
                put("y", (at.lat * 1_000_000).roundToInt())
            }
            put("maxDist", SAME_STATION_M)
        }
        put("getStops", true)
        put("getPOIs", false)
        put("maxLoc", MAX_STOPS)
    }

    /** date and time are Vienna local time: from now on. */
    fun boardBody(config: OebbConfig, number: String, wallMs: Long): String = body(config, "StationBoard") {
        val now = Instant.ofEpochMilli(wallMs).atZone(VIENNA)
        putJsonObject("stbLoc") { put("lid", "A=1@L=$number@") }
        put("type", "DEP")
        put("date", DATE.format(now))
        put("time", TIME.format(now))
        put("maxJny", MAX_TRAINS)
        put("dur", MINUTES)
        putJsonArray("jnyFltrL") {
            addJsonObject {
                put("type", "PROD")
                put("mode", "INC")
                put("value", BOARD.toString())
            }
        }
    }

    /** The same envelope as the HimSearch request. */
    private fun body(config: OebbConfig, method: String, request: JsonObjectBuilder.() -> Unit): String = buildJsonObject {
        put("id", "1")
        put("ver", config.ver)
        put("ext", config.ext)
        put("lang", "deu")
        putJsonObject("auth") {
            put("type", "AID")
            put("aid", config.aid)
        }
        putJsonObject("client") {
            put("id", "OEBB")
            put("type", "WEB")
            put("name", "webapp")
            put("l", "vs_webapp")
        }
        put("formatted", false)
        putJsonArray("svcReqL") {
            addJsonObject {
                put("meth", method)
                put("id", "1|1|")
                putJsonObject("req", request)
            }
        }
    }.toString()

    // --- answers --------------------------------------------------------------------------------

    /** The number of the nearest stop that serves trains; null when there is none at the station. */
    fun readStation(res: HttpRes, peerOk: Boolean): Outcome<String?> = read(res, peerOk) { answer ->
        answer["locL"].list().mapNotNull { it.obj() }
            .filter { (it["pCls"].int() ?: 0) and TRAINS != 0 && (it["dist"].int() ?: Int.MAX_VALUE) <= SAME_STATION_M }
            .filter { it["extId"].text().orEmpty().matches(NUMBER) }
            // At the same distance: the one with the fewest other means of transport.
            .minWithOrNull(compareBy({ it["dist"].int() }, { ((it["pCls"].int() ?: 0) and TRAINS.inv()).countOneBits() }))
            ?.get("extId").text()
    }

    fun readBoard(res: HttpRes, peerOk: Boolean): Outcome<List<LineTimes>> = read(res, peerOk) { answer ->
        val products = answer["common"].obj()?.get("prodL").list()
        val groups = LinkedHashMap<LineTimes, MutableList<Departure>>()
        for (entry in answer["jnyL"].list()) {
            val journey = entry.obj() ?: continue
            val stop = journey["stbStop"].obj() ?: continue
            val product = (stop["dProdX"].int() ?: journey["prodX"].int())?.let { products.getOrNull(it) }.obj() ?: continue
            val line = line(product) ?: continue
            val date = journey["date"].text()
            val planned = time(date, stop["dTimeS"].text(), stop["dTZOffset"].int())
            val live = time(date, stop["dTimeR"].text(), stop["dTZOffsetR"].int() ?: stop["dTZOffset"].int())
            if (planned == null && live == null) continue
            val platform = stop["dPltfR"].obj()?.get("txt").text() ?: stop["dPltfS"].obj()?.get("txt").text()
            val key = LineTimes(Operator.OEBB, line, null, journey["dirTxt"].text().orEmpty().trim(), platform?.ifEmpty { null }, emptyList())
            val cancelled = stop["dCncl"].text() == "true" || journey["isCncl"].text() == "true"
            groups.getOrPut(key) { ArrayList() } += Departure(planned, live, cancelled)
        }
        groups.collect()
    }

    /**
     * Refused tokens: timeout_wl_ok, http_<status>, non_json, err_<code>, no_svc, svc_<code>; as with HimSearch,
     * silence while Wiener Linien answers ([peerOk]) counts as a refusal.
     */
    private fun <T> read(res: HttpRes, peerOk: Boolean, value: (JsonObject) -> T): Outcome<T> {
        if (res is HttpRes.NoAnswer) return if (res.timeout && peerOk) Outcome.Refused("timeout_wl_ok") else Outcome.Failed(res.kind, res.timeout)
        res as HttpRes.Answer
        fun refused(why: String) = Outcome.Refused(why, res.code, res.bytes)
        if (res.code != 200) return refused("http_${res.code}")
        val root = parseObject(res.body) ?: return refused("non_json")
        val err = root["err"].text()
        if (err != "OK") return refused("err_${token(err)}")
        val service = root["svcResL"].list().firstOrNull().obj() ?: return refused("no_svc")
        val serviceErr = service["err"].text()
        if (serviceErr != "OK") return refused("svc_${token(serviceErr)}")
        return Outcome.Ok(value(service["res"].obj() ?: JsonObject(emptyMap())))
    }

    /** "S 45" as "S45"; null for anything that is not a train, the bus that replaces the airport train included. */
    private fun line(product: JsonObject): String? {
        if ((product["cls"].int() ?: 0) and BOARD == 0) return null
        val name = (product["nameS"].text() ?: product["name"].text()?.substringBefore(" (")).orEmpty().replace(SPACE, "")
        return name.takeIf { it.isNotEmpty() && !it.startsWith("Bus") }
    }

    /** "HHmmss", or "DDHHmmss" with the days to add to [date] for a departure past midnight. */
    private fun time(date: String?, time: String?, offsetMin: Int?): Long? {
        if (date == null || time == null) return null
        return try {
            val local = LocalDate.parse(date, DATE).plusDays(time.dropLast(6).ifEmpty { "0" }.toLong())
                .atTime(LocalTime.parse(time.takeLast(6), TIME))
            (offsetMin?.let { local.toInstant(ZoneOffset.ofTotalSeconds(it * 60)) } ?: local.atZone(VIENNA).toInstant()).toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }

    private fun JsonElement?.int(): Int? = text()?.toIntOrNull()
}
