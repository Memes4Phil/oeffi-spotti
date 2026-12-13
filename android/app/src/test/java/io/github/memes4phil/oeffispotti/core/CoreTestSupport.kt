package io.github.memes4phil.oeffispotti.core

import io.github.memes4phil.oeffispotti.core.engine.EngineState
import io.github.memes4phil.oeffispotti.core.engine.IncidentEngine
import io.github.memes4phil.oeffispotti.core.engine.IncidentState
import io.github.memes4phil.oeffispotti.core.engine.LoggedPoll
import io.github.memes4phil.oeffispotti.core.engine.PollDelta
import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.source.HimAdapter
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import io.github.memes4phil.oeffispotti.core.source.WlAdapter
import io.github.memes4phil.oeffispotti.core.text.Normalize
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assume.assumeTrue

val VIENNA: ZoneId = ZoneId.of("Europe/Vienna")

/** Epoch milliseconds of a local Vienna time written as "2026-12-12T22:20:00" (milliseconds optional). */
fun at(local: String): Long = LocalDateTime.parse(local).atZone(VIENNA).toInstant().toEpochMilli()

const val MIN = 60_000L
const val HOUR = 3_600_000L

/** A Wiener Linien time as the source writes it. */
fun wlStamp(ms: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxx").format(java.time.Instant.ofEpochMilli(ms).atZone(VIENNA))

/** Builders for Wiener Linien items in the shape of the recorded answers. Texts are inline and short. */
object Wl {
    fun message(
        name: String,
        line: String,
        reason: String,
        description: String,
        start: Long,
        parent: String = name,
        status: String = "active",
        end: Long? = null,
        created: Long = start + MIN,
        lineId: Int = 100,
        alertCause: String = "accident",
    ): JsonObject = buildJsonObject {
        put("refTrafficInfoCategoryId", 2)
        put("alertCauseId", 77)
        put("alertCause", alertCause)
        put("reasonId", 12)
        put("reasonName", reason)
        put("name", name)
        put("parentName", parent)
        put("title", "$line: $reason")
        put("description", description)
        putJsonObject("time") {
            put("start", wlStamp(start))
            if (end != null) put("end", wlStamp(end))
            put("created", wlStamp(created))
        }
        put("status", status)
        put("relatedLines", buildJsonArray { add(JsonPrimitive(line)) })
        put(
            "relatedLinesDetails",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("lineId", lineId)
                        put("lineName", line)
                        put("vehicleType", "ptTram")
                    },
                )
            },
        )
    }

    /** A display copy named R<stop>-<lineId> (or S<stop> when [lineId] is null). */
    fun display(stop: Int, lineId: Int?, text: String, start: Long?, end: Long? = null, line: String? = null): JsonObject = buildJsonObject {
        put("refTrafficInfoCategoryId", 3)
        put("alertCauseId", 255)
        put("alertCause", "undefined alert cause")
        put("reasonId", 0)
        put("reasonName", "undefined")
        val name = if (lineId == null) "S$stop" else "R$stop-$lineId"
        put("name", name)
        put("parentName", name)
        put("title", text)
        put("description", text)
        putJsonObject("time") {
            if (start != null) put("start", wlStamp(start))
            if (end != null) put("end", wlStamp(end))
        }
        if (line != null) put("relatedLines", buildJsonArray { add(JsonPrimitive(line)) })
        put("relatedStops", buildJsonArray { add(JsonPrimitive(stop)) })
    }

    fun device(name: String, station: String, reason: String, escalator: Boolean = false, line: String = "U1"): JsonObject = buildJsonObject {
        put("refTrafficInfoCategoryId", if (escalator) 4 else 1)
        put("name", name)
        put("parentName", name)
        put("title", station)
        put("description", "Bahnsteig - Ausgang")
        put("elevatorId", "XX 01")
        putJsonObject("attributes") {
            put("reason", reason)
            put("station", station)
            put("status", "außer Betrieb")
        }
        put("relatedLines", buildJsonArray { add(JsonPrimitive(line)) })
        put("relatedStops", buildJsonArray { add(JsonPrimitive(4100)) })
    }

    /** A healthy answer holding [items]. */
    fun body(vararg items: JsonObject): String = body(items.toList())

    fun body(items: List<JsonObject>): String = buildJsonObject {
        putJsonObject("data") { put("trafficInfos", JsonArray(items)) }
        putJsonObject("message") {
            put("value", "OK")
            put("messageCode", 1)
        }
    }.toString()

    /** A recorded body with items taken out and added. */
    fun patch(body: String, add: List<JsonObject> = emptyList(), remove: Set<String> = emptySet()): String {
        val root = Json.parseToJsonElement(body).jsonObject
        val data = root.getValue("data").jsonObject
        val kept = data.getValue("trafficInfos").jsonArray.filter { (it.jsonObject["name"] as? JsonPrimitive)?.content !in remove }
        val newData = JsonObject(data + ("trafficInfos" to JsonArray(kept + add)))
        return JsonObject(root + ("data" to newData)).toString()
    }

    fun items(body: String): List<JsonObject> =
        Json.parseToJsonElement(body).jsonObject.getValue("data").jsonObject.getValue("trafficInfos").jsonArray.map { it.jsonObject }

    fun item(body: String, name: String): JsonObject = items(body).first { (it["name"] as JsonPrimitive).content == name }
}

fun JsonObject.with(vararg changes: Pair<String, JsonElement>): JsonObject = JsonObject(this + changes)

/** Drives one engine and keeps everything it wrote. */
class Run(val rules: Rules = Rules.V1, state: EngineState = EngineState.empty()) {
    var engine = IncidentEngine(state, rules)
    val deltas = ArrayList<PollDelta>()
    val events: List<FeedEvent> get() = deltas.flatMap { it.events }

    /** When true the state goes through its stored form between every two polls, as a store would do it. */
    var reloadBetweenPolls = false

    fun apply(input: PollInput): PollDelta {
        if (reloadBetweenPolls) engine = IncidentEngine(engine.state().copy(), rules)
        return engine.apply(input).also { deltas += it }
    }

    fun wl(at: Long, body: String, code: Int = 200): PollDelta = apply(wlInput(at, body, code))

    fun wlItems(at: Long, vararg items: JsonObject): PollDelta = wl(at, Wl.body(*items))

    fun him(at: Long, body: String, maxNum: Int = 100): PollDelta = apply(himInput(at, body, maxNum))

    fun noAnswer(source: SourceId, at: Long, why: String = "SocketTimeoutException"): PollDelta =
        apply(PollInput(source, at, at, "test", PollResult.NoAnswer(why)))

    fun refused(source: SourceId, at: Long, why: String = "mc_316"): PollDelta = apply(PollInput(source, at, at, "test", PollResult.Refused(why)))

    fun skipped(source: SourceId, at: Long): PollDelta = apply(PollInput(source, at, at, "test", PollResult.Skipped("gate")))

    fun incidents(): List<Incident> = engine.state().incidents().map { it.incident }

    fun incidentStates(): List<IncidentState> = engine.state().incidents()

    fun open(): List<Incident> = incidents().filter { it.status != io.github.memes4phil.oeffispotti.core.model.Status.RESOLVED }

    fun incident(keyPrefix: String): Incident = incidents().single { it.id.startsWith(keyPrefix) }

    /** type and incident key of every event, without the system events. */
    fun eventLines(): List<String> = events.filter { it.incidentId != null }.map { "${it.type} ${it.incidentId!!.substringBefore('@')}" }

    fun logged(): List<LoggedPoll> = deltas.mapNotNull { LoggedPoll.of(it) }
}

fun wlInput(at: Long, body: String, code: Int = 200): PollInput = when (val answer = WlAdapter.read(code, body)) {
    is SourceAnswer.Ok -> PollInput(SourceId.WL, at, at, "test", PollResult.Ok(answer), httpCode = code, bytes = body.length)
    is SourceAnswer.Refused -> PollInput(SourceId.WL, at, at, "test", PollResult.Refused(answer.why), httpCode = code)
}

fun himInput(at: Long, body: String, maxNum: Int = 100): PollInput = when (val answer = HimAdapter.read(200, body, maxNum)) {
    is SourceAnswer.Ok -> PollInput(SourceId.OEBB, at, at, "test", PollResult.Ok(answer), httpCode = 200, bytes = body.length)
    is SourceAnswer.Refused -> PollInput(SourceId.OEBB, at, at, "test", PollResult.Refused(answer.why), httpCode = 200)
}

fun rawItem(json: JsonObject, category: String, source: SourceId = SourceId.WL, idField: String = "name"): RawItem =
    RawItem(source, (json.getValue(idField) as JsonPrimitive).content, category, Normalize.contentHash(json), json)

/** The recorded Wiener Linien answers. */
object Recorded {
    private fun fixtures(): File {
        val dir = System.getProperty("fixtures.dir")
        check(!dir.isNullOrBlank()) { "system property fixtures.dir is not set" }
        return File(dir)
    }

    /** The answer of 2026-12-12 16:57 with all four categories (tracked). */
    fun pcAll4(): String = File(fixtures(), "raw/20261212T1657/wl/03-trafficInfoList-all4.json").readText(Charsets.UTF_8)

    /** The default call of the same minute: no escalators (tracked). */
    fun pcDefault(): String = File(fixtures(), "raw/20261212T1657/wl/02-trafficInfoList-default.json").readText(Charsets.UTF_8)

    val pcAt: Long = at("2026-12-12T16:57:38")

    class PhoneFile(val name: String, val at: Long, val body: String)

    /**
     * The 11 answers recorded on the phone between 21:23 and 22:14. They live in a folder that is not
     * part of the repository until they are copied into the fixtures; a test that needs them is skipped
     * when they are absent.
     */
    fun phone(): List<PhoneFile> {
        val candidates = listOf(
            File(fixtures(), "raw/20261212T2123-phone/wl"),
            File(fixtures().parentFile, ".local/phase0/pull-20261212-2219/raw/wl"),
        )
        val dir = candidates.firstOrNull { it.isDirectory && it.listFiles().orEmpty().count { f -> f.name.endsWith(".json") } >= 11 }
        assumeTrue("phone recordings absent", dir != null)
        val pattern = Regex("^(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})-(\\d{3}).*\\.json$")
        return dir!!.listFiles().orEmpty().filter { pattern.matches(it.name) }.sortedBy { it.name }.map { file ->
            val g = pattern.find(file.name)!!.groupValues
            PhoneFile(file.name, at("${g[1]}-${g[2]}-${g[3]}T${g[4]}:${g[5]}:${g[6]}.${g[7]}"), file.readText(Charsets.UTF_8))
        }
    }
}

/**
 * Hand-written answers in the shape of ÖBB HimSearch: own wording, invented ids (hid from
 * HIM_FREETEXT_9000001, station ids from 9900001). Nothing here comes from a real answer.
 */
object Him {
    class Loc(val extId: String, val name: String, val x: Long, val y: Long)

    // Two places inside the Vienna box and two far outside.
    val INSIDE_A = Loc("9900001", "Probebahnhof Mitte", 16_370_000, 48_200_000)
    val INSIDE_B = Loc("9900002", "Probebahnhof Nord", 16_420_000, 48_260_000)
    val OUTSIDE_A = Loc("9900003", "Fernhausen", 14_300_000, 48_300_000)
    val OUTSIDE_B = Loc("9900004", "Weitdorf", 13_050_000, 47_800_000)

    class Msg(
        val number: Int,
        val head: String,
        val text: String,
        val comp: String = "KI HIM BAU",
        val from: Loc? = null,
        val to: Loc? = null,
        val edges: List<Pair<Loc, Loc>> = emptyList(),
        val sDate: String = "20261201",
        val sTime: String = "000000",
        val eDate: String = "20261231",
        val eTime: String = "235900",
        val prod: Int = 0,
        val act: Boolean = true,
        val published: Pair<String, String>? = "20261120" to "080000",
        val hid: String = "HIM_FREETEXT_$number",
    )

    /** One answer. The shared lists are built in the order of first use, so indices move when a message is added in front. */
    fun body(vararg messages: Msg): String = body(messages.toList())

    fun body(messages: List<Msg>): String {
        val locations = ArrayList<Loc>()
        fun index(loc: Loc): Int {
            val known = locations.indexOfFirst { it.extId == loc.extId }
            if (known >= 0) return known
            locations += loc
            return locations.size - 1
        }
        val edges = ArrayList<JsonObject>()
        val list = messages.map { m ->
            buildJsonObject {
                put("hid", m.hid)
                put("act", m.act)
                put("head", m.head)
                put("text", m.text)
                put("comp", m.comp)
                put("prio", 100)
                put("prod", m.prod)
                put("icoX", messages.indexOf(m))
                if (m.from != null) put("fLocX", index(m.from))
                if (m.to != null) put("tLocX", index(m.to))
                put(
                    "edgeRefL",
                    buildJsonArray {
                        for ((a, b) in m.edges) {
                            val ia = index(a)
                            val ib = index(b)
                            edges += buildJsonObject {
                                put("fLocX", ia)
                                put("tLocX", ib)
                                put("dir", 3)
                            }
                            add(JsonPrimitive(edges.size - 1))
                        }
                    },
                )
                put("catRefL", buildJsonArray { add(JsonPrimitive(0)) })
                put("sDate", m.sDate)
                put("sTime", m.sTime)
                put("eDate", m.eDate)
                put("eTime", m.eTime)
                put("sDaily", "000000")
                put("eDaily", "235900")
                put("lModDate", "20261125")
                put("lModTime", "101500")
                if (m.published != null) {
                    put(
                        "pubChL",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("name", "kanal")
                                    put("fDate", m.published.first)
                                    put("fTime", m.published.second)
                                    put("tDate", m.eDate)
                                    put("tTime", m.eTime)
                                    put("uRefL", buildJsonArray { add(JsonPrimitive(messages.indexOf(m))) })
                                },
                            )
                        },
                    )
                }
            }
        }
        return buildJsonObject {
            put("ver", "1.88")
            put("err", "OK")
            put(
                "svcResL",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("meth", "HimSearch")
                            put("err", "OK")
                            putJsonObject("res") {
                                putJsonObject("common") {
                                    put(
                                        "locL",
                                        JsonArray(
                                            locations.map { l ->
                                                buildJsonObject {
                                                    put("lid", "A=1@L=${l.extId}@")
                                                    put("type", "S")
                                                    put("name", l.name)
                                                    put("extId", l.extId)
                                                    putJsonObject("crd") {
                                                        put("x", l.x)
                                                        put("y", l.y)
                                                    }
                                                }
                                            },
                                        ),
                                    )
                                    put("himMsgEdgeL", JsonArray(edges))
                                    put("himMsgCatL", buildJsonArray { add(buildJsonObject { put("id", 1) }) })
                                }
                                put("msgL", JsonArray(list))
                            }
                        },
                    )
                },
            )
        }.toString()
    }
}
