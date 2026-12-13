package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.store.EngineStore
import io.github.memes4phil.oeffispotti.store.IncidentRepository
import io.github.memes4phil.oeffispotti.store.TestDb
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How source results reach the status the screen shows and the sink. Network answers are scripted; no socket. */
class PollerOutcomeTest {
    private fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.toByteArray().size)

    @Test
    fun refusedNoAnswerAndOkReachTheStatusAndTheSink() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val wlAnswers = ArrayDeque<HttpRes>(
            listOf(
                answer(403, "Forbidden"),
                answer(200, Fixtures.text("wl/03-trafficInfoList-all4.json")),
                answer(200, "<html><body>Wartung</body></html>"),
            ),
        )
        val send = HttpSend { req ->
            if (req.url == WlTrafficInfoSource.URL) wlAnswers.removeFirst() else HttpRes.NoAnswer("ConnectException", timeout = false)
        }
        val http = GatedHttp(Gates.build(MemGateStore(), clock), send)
        val sink = RecordingSink()
        val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), sink, clock, appVersion = 7)

        // Before any request: nothing to show, and it must read as nothing.
        assertEquals(PollOutcome.NONE, poller.status.value.wl.outcome)
        assertEquals(0L, poller.status.value.wl.lastOkAt)

        val longWait = 60 * 60_000L
        val first = poller.pollOnce(longWait)
        assertEquals(PollOutcome.REFUSED, first.wl.outcome)
        assertEquals("http_403", first.wl.why)
        assertEquals(0L, first.wl.lastOkAt)
        assertEquals(PollOutcome.NO_ANSWER, first.oebb.outcome)
        assertEquals("ConnectException", first.oebb.why)
        assertEquals(5 * 60_000L, first.wl.nextAllowedAt - first.wl.at)

        val second = poller.pollOnce(longWait)
        assertEquals(PollOutcome.OK, second.wl.outcome)
        assertEquals(113, second.wl.items)
        assertTrue(second.wl.lastOkAt > 0)

        val third = poller.pollOnce(longWait)
        assertEquals(PollOutcome.REFUSED, third.wl.outcome)
        assertEquals("non_json", third.wl.why)
        // The last good data is kept, so the screen can say since when there is none.
        assertEquals(second.wl.lastOkAt, third.wl.lastOkAt)
        assertEquals(poller.status.value.wl, third.wl)

        // Every outcome of both sources went to the sink, in order, with what the engine needs.
        assertEquals(
            listOf(
                "wl refused http_403", "oebb noAnswer ConnectException",
                "wl ok 113", "oebb noAnswer ConnectException",
                "wl refused non_json", "oebb noAnswer ConnectException",
            ),
            sink.lines(),
        )
        val refused = sink.inputs[0]
        assertEquals(SourceId.WL, refused.source)
        assertEquals(403, refused.httpCode)
        assertEquals("work", refused.trigger)
        assertEquals(7, refused.appVersion)
        assertEquals(first.wl.at, refused.at)
        val ok = sink.inputs[2]
        assertEquals(200, ok.httpCode)
        assertTrue(ok.bytes > 40_000)
        assertTrue(ok.startedAt <= ok.at)
    }

    @Test
    fun skippedCancelledAndOfflinePollsReachTheSink() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        var hang = false
        var inFlight = false
        val send = HttpSend { req ->
            if (hang) {
                inFlight = true
                awaitCancellation()
            }
            if (req.url == WlTrafficInfoSource.URL) answer(200, Fixtures.text("wl/03-trafficInfoList-all4.json")) else HttpRes.NoAnswer("ConnectException", false)
        }
        val http = GatedHttp(Gates.build(MemGateStore(), clock), send)
        val sink = RecordingSink()
        var online = true
        val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), sink, clock, online = { online })

        poller.pollOnce(60 * 60_000L, trigger = "ui")
        assertEquals(listOf("wl ok 113", "oebb noAnswer ConnectException"), sink.lines())
        assertEquals(listOf("ui", "ui"), sink.inputs.map { it.trigger })
        // With no wait allowed, twice at the same moment: the second time both gates are closed and nothing is sent.
        poller.pollOnce(0)
        val before = sink.inputs.size
        val skipped = poller.pollOnce(0)
        assertEquals(listOf("wl skipped gate", "oebb skipped gate"), sink.lines().drop(before))
        assertEquals(listOf("work", "work"), sink.inputs.drop(before).map { it.trigger })
        assertEquals(0, skipped.newIds)

        // Offline: nothing is sent, and the store still counts the skip of both sources.
        online = false
        val offline = poller.pollOnce(60 * 60_000L)
        assertEquals(false, offline.online)
        assertEquals(listOf("wl skipped offline", "oebb skipped offline"), sink.lines().takeLast(2))

        // Cancelled after the gate opened, while the request is out: the sink hears of it, then the cancel goes on.
        online = true
        hang = true
        val job = launch { poller.pollOnce(60 * 60_000L, trigger = "watch") }
        while (!inFlight) testScheduler.advanceTimeBy(1_000L)
        job.cancel()
        job.join()
        assertEquals("wl cancelled", sink.lines().last())
        assertEquals("watch", sink.inputs.last().trigger)
        assertEquals(PollResult.Cancelled, sink.inputs.last().result)
    }

    @Test
    fun failedPollsChangeNoIncident() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val full = Fixtures.text("wl/03-trafficInfoList-all4.json")
        val lift = "ftazS_1017626"
        val without = withoutItem(full, lift)
        val wlAnswers = ArrayDeque<HttpRes>(
            listOf(
                answer(200, without),
                answer(403, "Forbidden"),
                answer(200, "<html><body>Wartung</body></html>"),
                HttpRes.NoAnswer("SocketTimeoutException", timeout = true),
                answer(200, without),
                answer(200, full),
            ),
        )
        val send = HttpSend { req ->
            if (req.url == WlTrafficInfoSource.URL) wlAnswers.removeFirst() else HttpRes.NoAnswer("ConnectException", timeout = false)
        }
        val db = TestDb.open()
        try {
            val store = EngineStore(db)
            val repository = IncidentRepository(store, clock = clock::wall)
            val http = GatedHttp(Gates.build(MemGateStore(), clock), send)
            val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), repository, clock)
            val longWait = 60 * 60_000L

            // The first healthy answer is the baseline: incidents stored, none announced as new.
            assertEquals(0, poller.pollOnce(longWait).newIds)
            val baseline = store.allIncidents()
            val log = store.allRawChanges()
            assertTrue(baseline.isNotEmpty())

            // Refused by status, refused by body, no answer at all: no incident and no log row changes.
            for (expected in listOf(PollOutcome.REFUSED, PollOutcome.REFUSED, PollOutcome.NO_ANSWER)) {
                val result = poller.pollOnce(longWait)
                assertEquals(expected, result.wl.outcome)
                assertEquals(0, result.newIds)
                assertEquals(baseline, store.allIncidents())
                assertEquals(log, store.allRawChanges())
            }

            // The same answer again after the failures: still nothing new.
            assertEquals(0, poller.pollOnce(longWait).newIds)
            assertEquals(baseline.map { it.incident.id }, store.allIncidents().map { it.incident.id })

            // One lift more: one new incident.
            assertEquals(1, poller.pollOnce(longWait).newIds)
            val now = store.allIncidents().map { it.incident.id }
            assertEquals(1, now.count { it.startsWith("wl:lift:$lift@") })
            assertEquals(baseline.size + 1, now.size)
            // ÖBB never answered in this test, so it was never seeded.
            val oebb = store.sourceStates().first { it.source == SourceId.OEBB }
            assertEquals(false, oebb.seeded)
            assertEquals(6, oebb.consecutiveFails)
        } finally {
            db.close()
        }
    }

    private fun withoutItem(body: String, name: String): String {
        val root = Json.parseToJsonElement(body).jsonObject
        val data = root.getValue("data").jsonObject
        val items = data.getValue("trafficInfos").jsonArray.filter { it.jsonObject["name"]?.jsonPrimitive?.content != name }
        return JsonObject(root + ("data" to JsonObject(data + ("trafficInfos" to JsonArray(items))))).toString()
    }
}
