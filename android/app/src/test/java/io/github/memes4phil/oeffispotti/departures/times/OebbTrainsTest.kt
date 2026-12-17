package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.poll.HttpRes
import io.github.memes4phil.oeffispotti.poll.OebbConfigSource
import io.github.memes4phil.oeffispotti.poll.OebbHimSource
import io.github.memes4phil.oeffispotti.poll.Outcome
import java.time.OffsetDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ÖBB answers here are invented. Tests that read recorded ones are skipped when those are absent (git-ignored);
 * their assertions print counts only.
 */
class OebbTrainsTest {
    private val config = OebbConfigSource.FALLBACK

    private fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.length)
    private fun service(res: String) = """{"err":"OK","svcResL":[{"err":"OK","res":$res}]}"""
    private fun at(time: String): Long = OffsetDateTime.parse(time).toInstant().toEpochMilli()
    private fun board(body: String) = (OebbTrains.readBoard(answer(200, body), peerOk = false) as Outcome.Ok).value
    private fun station(body: String) = (OebbTrains.readStation(answer(200, body), peerOk = false) as Outcome.Ok).value

    private val products = """"common":{"prodL":[
        {"name":"S 45 (Zug-Nr. 1)","nameS":"S 45","cls":32},{"name":"REX 7 (Zug-Nr. 2)","cls":16},{"name":"Tram 9","nameS":"Tram 9","cls":512},
        {"name":"XY 900","nameS":"XY 900","cls":4096},{"name":"Bus XY","nameS":"Bus XY","cls":1},{"name":"","cls":32}]}"""

    private fun journey(prod: Int, to: String, stop: String, more: String = "") =
        """{"date":"20261216","dirTxt":"$to","prodX":$prod,"stbStop":{"dProdX":$prod,"dTZOffset":60,$stop}$more}"""

    // --- the board ------------------------------------------------------------------------------

    @Test
    fun trainsAreGroupedByLineDestinationAndPlatform() {
        val times = board(
            service(
                """{$products,"jnyL":[
                ${journey(0, "Nord", """"dTimeS":"235000","dTimeR":"235230","dPltfS":{"txt":"1"},"dPltfR":{"txt":"2"}""")},
                ${journey(0, "Nord", """"dTimeS":"234000","dPltfS":{"txt":"2"}""")},
                ${journey(0, "Nord", """"dTimeS":"01001000","dTimeR":"01001200","dPltfS":{"txt":"1"}""")},
                ${journey(1, "West", """"dTimeS":"235500"""")}]}""",
            ),
        )
        assertEquals(listOf("S45|Nord|2", "S45|Nord|1", "REX7|West|null"), times.map { "${it.line}|${it.towards}|${it.platform}" })
        val first = times[0].departures
        assertEquals(listOf(at("2026-12-16T23:40:00+01:00"), at("2026-12-16T23:50:00+01:00")), first.map { it.planned })
        assertEquals(listOf(null, at("2026-12-16T23:52:30+01:00")), first.map { it.live })
        assertTrue(times.all { it.type == null })
    }

    @Test
    fun aDepartureAfterMidnightIsTomorrow() {
        val late = board(service("""{$products,"jnyL":[${journey(0, "Nord", """"dTimeS":"235900","dTimeR":"01000400"""")},${journey(0, "Nord", """"dTimeS":"01001000"""")}]}"""))
        assertEquals(at("2026-12-17T00:04:00+01:00"), late.single().departures[0].live)
        assertEquals(at("2026-12-17T00:10:00+01:00"), late.single().departures[1].planned)
    }

    @Test
    fun cancelledTrainsStayAndAreMarked() {
        val times = board(
            service(
                """{$products,"jnyL":[
                ${journey(0, "Nord", """"dTimeS":"230000","dCncl":true""")},
                ${journey(0, "Nord", """"dTimeS":"231000"""", ""","isCncl":true""")},
                ${journey(0, "Nord", """"dTimeS":"232000"""", ""","isPartCncl":true""")},
                ${journey(0, "Nord", """"dTimeS":"233000"""")}]}""",
            ),
        )
        assertEquals(listOf(true, true, false, false), times.single().departures.map { it.cancelled })
    }

    @Test
    fun whatIsNotATrainIsDropped() {
        val times = board(service("""{$products,"jnyL":[${(0..9).joinToString(",") { journey(it, "Nord", """"dTimeS":"230000"""") }},{},{"stbStop":{}}]}"""))
        // S-Bahn, regional and private long-distance trains; not the tram, the bus, the nameless and the unknown product.
        assertEquals(listOf("S45", "REX7", "XY900"), times.map { it.line })
        assertEquals(emptyList<LineTimes>(), board(service("{}")))
        assertEquals(emptyList<LineTimes>(), board("""{"err":"OK","svcResL":[{"err":"OK"}]}"""))
    }

    @Test
    fun recordedBoardGivesItsSevenTrains() {
        val times = board(Recorded.oebb("20261212T1657", "06-gate-StationBoard.json"))
        val all = times.flatMap { it.departures }
        assertEquals(7, all.size)
        assertEquals(7, all.count { it.planned != null && it.live != null && !it.cancelled })
        assertTrue("a line name with a space", times.none { ' ' in it.line })
        assertTrue("a line is not a train", times.all { Regex("(S|REX|RJ)[0-9]+").matches(it.line) })
        assertTrue("outside the two hours asked for", all.all { it.planned!! in at("2026-12-12T16:58:00+01:00")..at("2026-12-12T19:00:00+01:00") })
    }

    // --- the number of a station ----------------------------------------------------------------

    @Test
    fun theNearestStopWithTrainsIsTheStation() {
        fun stop(id: String, classes: Int, dist: Int) = """{"extId":"$id","pCls":$classes,"dist":$dist}"""
        fun pick(vararg stops: String) = station(service("""{"locL":[${stops.joinToString(",")}]}"""))
        assertEquals("11", pick(stop("7", 576, 20), stop("8", 0, 30), stop("11", 48, 80), stop("12", 48, 300)))
        assertEquals("the plain train stop at the same place", "12", pick(stop("11", 608, 80), stop("12", 48, 80)))
        assertNull("only trams, buses and U-Bahn", pick(stop("7", 576, 20), stop("9", 256, 40)))
        assertNull("that is another station", pick(stop("11", 48, 700)))
        assertNull("not a number", pick(stop("11@X=1", 48, 10)))
        assertNull(station(service("{}")))
    }

    @Test
    fun recordedStopsGiveTheTrainStation() {
        val number = station(Recorded.oebb("20261216T2255", "06-gate-LocGeoPos-stops.json"))
        assertTrue("not the train stop", number == "8100349")
    }

    // --- requests -------------------------------------------------------------------------------

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun recordedRequest(run: String, file: String): JsonObject =
        json(Recorded.oebb(run, file)).getValue("request").jsonObject.getValue("body").jsonObject

    /** Every field name with its place, without the values. */
    private fun fields(e: JsonElement, path: String = ""): Set<String> = when (e) {
        is JsonObject -> e.flatMap { (k, v) -> fields(v, "$path/$k") + "$path/$k" }.toSet()
        is JsonArray -> e.flatMap { fields(it, "$path[]") }.toSet()
        else -> emptySet()
    }

    @Test
    fun theEnvelopeIsTheOneOfHimSearch() {
        val him = json(OebbHimSource.body(config, 0))
        for (body in listOf(OebbTrains.boardBody(config, "1", 0), OebbTrains.stationBody(config, GeoPoint(48.0, 16.0)))) {
            assertEquals(him - "svcReqL", json(body) - "svcReqL")
            assertEquals("1|1|", json(body).getValue("svcReqL").jsonArray.single().jsonObject.getValue("id").toString().trim('"'))
        }
    }

    @Test
    fun theRequestsCarryWhatIsNeededAndNothingElse() {
        val wall = at("2026-12-16T23:04:05+01:00")
        fun request(body: String) = json(body).getValue("svcReqL").jsonArray.single().jsonObject.getValue("req").toString()
        assertEquals(
            """{"stbLoc":{"lid":"A=1@L=123@"},"type":"DEP","date":"20261216","time":"230405","maxJny":40,"dur":120,"jnyFltrL":[{"type":"PROD","mode":"INC","value":"4159"}]}""",
            request(OebbTrains.boardBody(config, "123", wall)),
        )
        assertEquals(
            """{"ring":{"cCrd":{"x":16123457,"y":48100000},"maxDist":500},"getStops":true,"getPOIs":false,"maxLoc":50}""",
            request(OebbTrains.stationBody(config, GeoPoint(48.1, 16.1234567))),
        )
    }

    @Test
    fun onlyFieldsOfTheRecordedRequestsAreSent() {
        val board = recordedRequest("20261212T1657", "06-gate-StationBoard.meta.json")
        assertTrue(fields(json(OebbTrains.boardBody(config, "1", 0))) == fields(board))
        val station = recordedRequest("20261216T2255", "06-gate-LocGeoPos-stops.meta.json")
        assertTrue(fields(json(OebbTrains.stationBody(config, GeoPoint(48.0, 16.0)))) == fields(station))
    }

    // --- refusals -------------------------------------------------------------------------------

    @Test
    fun refusalsCarryATokenAndNeverTheBody() {
        fun refused(res: HttpRes, peerOk: Boolean = false) = listOf(OebbTrains.readBoard(res, peerOk), OebbTrains.readStation(res, peerOk))
            .map { (it as Outcome.Refused).also { r -> assertNull(r.body) }.why }.distinct().single()
        assertEquals("http_403", refused(answer(403, "<html></html>")))
        assertEquals("non_json", refused(answer(200, "<html></html>")))
        assertEquals("err_AUTH", refused(answer(200, """{"err":"AUTH","errTxt":"x"}""")))
        assertEquals("no_svc", refused(answer(200, """{"err":"OK"}""")))
        assertEquals("svc_LOCATION", refused(answer(200, """{"err":"OK","svcResL":[{"err":"LOCATION"}]}""")))
        val silence = HttpRes.NoAnswer("SocketTimeoutException", timeout = true)
        assertEquals("timeout_wl_ok", refused(silence, peerOk = true))
        assertTrue(OebbTrains.readBoard(silence, peerOk = false) is Outcome.Failed)
    }
}
