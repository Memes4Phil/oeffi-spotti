package io.github.memes4phil.oeffispotti.poll

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How source results reach the status the screen shows. Network answers are scripted; no socket. */
class PollerOutcomeTest {
    private class MemSeen : SeenStore {
        private val ids = HashMap<String, MutableSet<String>>()

        /** Every add call as "src:id,id". */
        val adds = ArrayList<String>()
        override fun seeded(src: String) = src in ids
        override fun ids(src: String): Set<String> = ids[src].orEmpty()
        override fun add(src: String, fresh: Collection<String>, current: Set<String>) {
            adds += "$src:${fresh.joinToString(",")}"
            ids.getOrPut(src) { LinkedHashSet() }.addAll(fresh)
        }
    }

    private fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.toByteArray().size)

    @Test
    fun refusedNoAnswerAndOkReachTheStatus() = runTest {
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
        val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), MemSeen(), clock)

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
    }

    @Test
    fun failedPollsNeverChangeTheSeenSetOrRaiseAnAlert() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        fun list(vararg names: String) = answer(
            200,
            """{"data":{"trafficInfos":[${names.joinToString(",") { """{"name":"$it","title":"T $it"}""" }}]},""" +
                """"message":{"value":"OK","messageCode":1}}""",
        )
        val wlAnswers = ArrayDeque<HttpRes>(
            listOf(
                list("a", "b"),
                answer(403, "Forbidden"),
                answer(200, "<html><body>Wartung</body></html>"),
                HttpRes.NoAnswer("SocketTimeoutException", timeout = true),
                list("a", "b"),
                list("a", "b", "c"),
            ),
        )
        val send = HttpSend { req ->
            if (req.url == WlTrafficInfoSource.URL) wlAnswers.removeFirst() else HttpRes.NoAnswer("ConnectException", timeout = false)
        }
        val seen = MemSeen()
        val alerts = ArrayList<String>()
        val changes = ArrayList<String>()
        val events = object : PollEvents {
            override fun alert(src: Source, fresh: List<Item>): Long {
                alerts += "${src.name}:${fresh.joinToString(",") { it.id }}"
                return clock.wall()
            }

            override fun change(src: String, ids: List<String>, count: Int, gone: Int, seed: Boolean, notifiedAt: Long) {
                changes += if (seed) "$src:seed:$count" else "$src:${ids.joinToString(",")}"
            }
        }
        val http = GatedHttp(Gates.build(MemGateStore(), clock), send)
        val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), seen, clock, events = events)
        val longWait = 60 * 60_000L

        // The first healthy answer only seeds: stored, nothing announced.
        assertEquals(0, poller.pollOnce(longWait).newIds)
        assertEquals(listOf("wl:a,b"), seen.adds)
        assertEquals(listOf("wl:seed:2"), changes)
        assertEquals(emptyList<String>(), alerts)

        // Refused by status, refused by body, no answer at all: nothing is stored and nothing announced.
        for (expected in listOf(PollOutcome.REFUSED, PollOutcome.REFUSED, PollOutcome.NO_ANSWER)) {
            val result = poller.pollOnce(longWait)
            assertEquals(expected, result.wl.outcome)
            assertEquals(0, result.newIds)
            assertEquals(listOf("wl:a,b"), seen.adds)
            assertEquals(setOf("a", "b"), seen.ids("wl"))
            assertEquals(listOf("wl:seed:2"), changes)
            assertEquals(emptyList<String>(), alerts)
        }

        // The same ids again after the failures: still nothing new.
        assertEquals(0, poller.pollOnce(longWait).newIds)
        assertEquals(listOf("wl:a,b"), seen.adds)
        assertEquals(emptyList<String>(), alerts)

        // One id the set does not hold: one alert, and only that id is added.
        assertEquals(1, poller.pollOnce(longWait).newIds)
        assertEquals(listOf("wl:c"), alerts)
        assertEquals(listOf("wl:a,b", "wl:c"), seen.adds)
        assertEquals(listOf("wl:seed:2", "wl:c"), changes)
        // ÖBB never answered in this test, so it was never seeded.
        assertEquals(false, seen.seeded("oebb"))
    }

    @Test
    fun offlinePollSendsNothing() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        var sent = 0
        val http = GatedHttp(Gates.build(MemGateStore(), clock), HttpSend { sent++; HttpRes.NoAnswer("x", false) })
        val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), MemSeen(), clock, online = { false })
        val result = poller.pollOnce(60 * 60_000L)
        assertEquals(0, sent)
        assertEquals(false, result.online)
        assertEquals(PollOutcome.NONE, result.wl.outcome)
    }
}
