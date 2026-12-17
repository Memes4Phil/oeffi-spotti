package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.departures.Walk
import io.github.memes4phil.oeffispotti.poll.HttpRes
import io.github.memes4phil.oeffispotti.poll.Outcome
import java.time.OffsetDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WlMonitorTest {
    private val eight = listOf(60201040, 60201848, 60201875, 60200899, 60201421, 60201747, 60201427, 60201042)

    private fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.length)

    private fun ok(body: String, asked: List<Int>) = (WlMonitor.read(answer(200, body), asked) as Outcome.Ok).value!!

    private fun at(time: String): Long = OffsetDateTime.parse(time).toInstant().toEpochMilli()

    private fun line(of: List<LineTimes>, line: String, towards: String) = of.single { it.line == line && it.towards == towards }

    @Test
    fun stationsWithoutDeparturesAreEmptyAndNotMissing() {
        val times = ok(Recorded.evening("wl/01-monitor-8-stations.json"), eight)
        assertEquals(eight, times.keys.toList())
        assertEquals(listOf(60201040, 60201875, 60200899, 60201427), eight.filter { times.getValue(it).isNotEmpty() })
        assertEquals(78, times.values.flatten().sumOf { it.departures.size })
        assertTrue(times.values.flatten().all { it.operator == Operator.WL && it.departures.isNotEmpty() })
        assertTrue(times.values.flatten().all { g -> g.departures == g.departures.sortedBy { it.at } })
    }

    @Test
    fun aShortTripStandsUnderItsOwnDestination() {
        val station = ok(Recorded.evening("wl/01-monitor-8-stations.json"), eight).getValue(60201040)
        // Half of the U1 trains of one monitor line turn back earlier; the same goes for U2 and O.
        assertEquals(5, line(station, "U1", "Oberlaa").departures.size)
        assertEquals(4, line(station, "U1", "Alaudagasse").departures.size)
        assertEquals(at("2026-12-16T23:13:34+01:00"), line(station, "U1", "Alaudagasse").departures.first().live)
        assertEquals(5, line(station, "U2", "Aspernstraße").departures.size)
        assertEquals(4, line(station, "U2", "Seestadt").departures.size)
        assertEquals(3, line(station, "O", "Raxstraße").departures.size)
        assertEquals(2, line(station, "O", "Quellenplatz").departures.size)
        assertEquals("ptMetro", line(station, "U1", "Oberlaa").type)
        assertEquals("2", line(station, "U1", "Oberlaa").platform)
    }

    @Test
    fun timetableOnlyDeparturesHaveNoLiveTime() {
        val station = ok(Recorded.evening("wl/01-monitor-8-stations.json"), eight).getValue(60201875)
        val bus = line(station, "5B", "Praterstern S U").departures
        assertEquals(listOf(at("2026-12-16T23:12:27+01:00"), null, null), bus.map { it.live })
        assertEquals(at("2026-12-16T23:26:00+01:00"), bus[1].at)
        // The line says step-free, the old tram of this departure is not.
        val tram = line(ok(Recorded.evening("wl/01-monitor-8-stations.json"), eight).getValue(60200899), "5", "Praterstern S U")
        assertEquals(listOf(true, true, false, true), tram.departures.map { it.stepFree })
    }

    @Test
    fun theOlderAnswersReadTheSameWay() {
        val asked = listOf(60201425, 60201182)
        val both = ok(Recorded.first("wl/04-monitor-with-trafficinfo.json"), asked)
        assertEquals(listOf(7, 18), asked.map { both.getValue(it).single().departures.size })
        val one = ok(Recorded.first("wl/05-monitor-without-trafficinfo.json"), asked)
        assertEquals(listOf(1, 0), asked.map { one.getValue(it).size })
        assertNull(one.getValue(60201425).single().departures.first().live)
    }

    @Test
    fun theVehiclesOwnLineWinsAndOddEntriesAreLeftOut() {
        val body = """{"data":{"monitors":[
            {"locationStop":{"properties":{"name":"1"}},"lines":[{"name":"D","towards":"Ziel A ","platform":"1","type":"ptTram","departures":{"departure":[
                {"departureTime":{"timePlanned":"2026-12-17T08:10:00.000+0100"},"vehicle":{"name":"71","towards":"Ziel B","type":"ptTram"}},
                {"departureTime":{"timePlanned":"2026-12-17T08:05:00.000+0100"}},
                {"departureTime":{"timeReal":"2026-12-17T08:01:00.000+0100"},"vehicle":{}},
                {"departureTime":{"countdown":3}},
                {}
            ]}}]},
            {"locationStop":{"properties":{"name":"2"}},"lines":[{"name":"D","towards":"Ziel A","departures":{"departure":[{"departureTime":{"timePlanned":"2026-12-17T08:10:00.000+0100"}}]}}]},
            {"locationStop":{"properties":{"name":"1"}},"lines":[{"name":"D","towards":"Ziel A","platform":"1","type":"ptTram","departures":{"departure":[{"departureTime":{"timePlanned":"2026-12-17T08:03:00.000+0100"}}]}}]},
            {}]},"message":{"messageCode":1}}"""
        val times = ok(body, listOf(1, 3))
        assertEquals(setOf(1, 3), times.keys)
        assertEquals(1, line(times.getValue(1), "71", "Ziel B").departures.size)
        val tram = line(times.getValue(1), "D", "Ziel A").departures
        assertEquals(listOf("08:01", "08:03", "08:05").map { at("2026-12-17T$it:00+01:00") }, tram.map { it.at })
        assertTrue(tram.all { it.stepFree == null && !it.cancelled })
    }

    /** Both destinations of one way share the direction; the platform of the U1 is not where the trams leave. */
    @Test
    fun everyLineKnowsItsDirectionAndWhereItLeaves() {
        val praterstern = ok(Recorded.evening("wl/01-monitor-8-stations.json"), eight).getValue(60201040)
        assertEquals(setOf("2"), praterstern.filter { it.line == "U2" && it.towards != "Karlsplatz" }.map { it.direction }.toSet())
        assertEquals("1", line(praterstern, "U2", "Karlsplatz").direction)
        assertTrue(praterstern.all { it.at != null })
        assertTrue(Walk.metres(line(praterstern, "U1", "Leopoldau").at!!, line(praterstern, "O", "Bruno-Marek-Allee").at!!) > 30)
        // No position, a broken one or one far away: unknown, and the departures stay.
        for (geometry in listOf("", "\"geometry\":{},", "\"geometry\":{\"coordinates\":[0,0]},", "\"geometry\":{\"coordinates\":[16.4]},")) {
            val body = """{"data":{"monitors":[{"locationStop":{$geometry"properties":{"name":"1"}},"lines":[{"name":"D","towards":"Ziel","departures":{"departure":[{"departureTime":{"timePlanned":"2026-12-17T08:03:00.000+0100"}}]}}]}]},"message":{"messageCode":1}}"""
            val tram = ok(body, listOf(1)).getValue(1).single()
            assertNull(geometry, tram.at)
            assertNull(tram.direction)
            assertEquals(1, tram.departures.size)
        }
    }

    @Test
    fun noDataIsNoRefusalAndDoesNotSayThatNothingLeaves() {
        val night = WlMonitor.read(answer(200, """{"message":{"value":"no data","messageCode":322}}"""), eight)
        assertNull((night as Outcome.Ok).value)
        // A healthy answer without any of the stations does say so.
        assertEquals(eight.associateWith { emptyList<LineTimes>() }, ok("""{"data":{"monitors":[]},"message":{"messageCode":1}}""", eight))
    }

    @Test
    fun refusalsCarryATokenAndNeverTheBody() {
        fun refused(code: Int, body: String) = (WlMonitor.read(answer(code, body), eight) as Outcome.Refused).also { assertNull(it.body) }.why
        assertEquals("http_403", refused(403, "<html><body>Zugriff verweigert diva=60201040</body></html>"))
        assertEquals("http_403", refused(403, Recorded.evening("wl/01-monitor-8-stations.json")))
        assertEquals("non_json", refused(200, "<html><body>Wartung</body></html>"))
        assertEquals("non_json", refused(200, "[]"))
        assertEquals("mc_316", refused(200, """{"data":{},"message":{"messageCode":316}}"""))
        assertEquals("mc_none", refused(200, """{"data":{"monitors":[]}}"""))
        assertEquals("no_data", refused(200, """{"message":{"messageCode":1}}"""))
        val silence = WlMonitor.read(HttpRes.NoAnswer("SocketTimeoutException", timeout = true), eight) as Outcome.Failed
        assertTrue(silence.timeout)
    }

    @Test
    fun theAddressDoesNotTellWhichStationIsNearest() {
        val address = WlMonitor.url(eight)
        val dice = Random(1)
        repeat(100) { assertEquals(address, WlMonitor.url(eight.shuffled(dice))) }
        val numbers = address.substringAfter('?').split('&').map { it.removePrefix("diva=").toInt() }
        assertEquals(eight.sorted(), numbers)
    }

    @Test
    fun oneAddressForAllStations() {
        assertEquals("https://www.wienerlinien.at/ogd_realtime/monitor?diva=60201040&diva=60201848", WlMonitor.url(eight.take(2)))
        assertEquals(eight.size, WlMonitor.MAX_STOPS)
    }
}
