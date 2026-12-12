package io.github.memes4phil.oeffispotti.poll

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WlTrafficInfoSourceTest {
    private fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.toByteArray().size)

    private fun refusedWhy(res: HttpRes): String = (WlTrafficInfoSource.read(res) as Outcome.Refused).why

    @Test
    fun recordedFourCategoryListGives113Names() {
        val body = Fixtures.text("wl/03-trafficInfoList-all4.json")
        val fetched = (WlTrafficInfoSource.read(answer(200, body)) as Outcome.Ok).value
        assertEquals(113, fetched.items.size)
        assertEquals(113, fetched.items.map { it.id }.toSet().size)
        assertTrue(fetched.items.all { it.id.isNotBlank() && it.title.isNotBlank() })
        assertEquals(200, fetched.code)
    }

    @Test
    fun recordedDefaultListGives87Names() {
        val body = Fixtures.text("wl/02-trafficInfoList-default.json")
        assertEquals(87, (WlTrafficInfoSource.read(answer(200, body)) as Outcome.Ok).value.items.size)
    }

    @Test
    fun recordedEmptyListIsHealthyWithNoItems() {
        val body = Fixtures.text("wl/07-trafficInfo-single.json")
        assertEquals(0, (WlTrafficInfoSource.read(answer(200, body)) as Outcome.Ok).value.items.size)
    }

    @Test
    fun errorEnvelopeIsRefusedWithItsMessageCode() {
        val envelope = """{"data":{},"message":{"value":"Error","messageCode":316,"serverTime":"2026-12-12T17:00:00.000+0100"}}"""
        val outcome = WlTrafficInfoSource.read(answer(200, envelope)) as Outcome.Refused
        assertEquals("mc_316", outcome.why)
        assertEquals(200, outcome.code)
        assertEquals(envelope, outcome.body)
        assertEquals("mc_none", refusedWhy(answer(200, """{"data":{"trafficInfos":[]}}""")))
        assertEquals("no_data", refusedWhy(answer(200, """{"message":{"value":"OK","messageCode":1}}""")))
    }

    @Test
    fun htmlBodyIsRefusedAsNonJson() {
        val html = "<!DOCTYPE html><html><head><title>Wartung</title></head><body>Bitte später</body></html>"
        assertEquals("non_json", refusedWhy(answer(200, html)))
        assertEquals("non_json", refusedWhy(answer(200, "")))
        assertEquals("non_json", refusedWhy(answer(200, "[1,2,3]")))
    }

    @Test
    fun http403IsRefusedWhateverTheBody() {
        val outcome = WlTrafficInfoSource.read(answer(403, "<html><body>Forbidden</body></html>")) as Outcome.Refused
        assertEquals("http_403", outcome.why)
        assertEquals(403, outcome.code)
        // A healthy-looking body does not rescue a non-200 status.
        assertEquals("http_403", refusedWhy(answer(403, Fixtures.text("wl/03-trafficInfoList-all4.json"))))
    }

    @Test
    fun noHttpAnswerIsAFailureNotARefusal() {
        val outcome = WlTrafficInfoSource.read(HttpRes.NoAnswer("SocketTimeoutException", timeout = true)) as Outcome.Failed
        assertEquals("SocketTimeoutException", outcome.why)
        assertTrue(outcome.timeout)
    }

    @Test
    fun throughTheGateA403PausesFiveMinutesAndSuccessResets() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val responses = ArrayDeque(listOf(answer(403, "Forbidden"), answer(200, Fixtures.text("wl/03-trafficInfoList-all4.json"))))
        val urls = ArrayList<String>()
        val http = GatedHttp(Gates.build(MemGateStore(), clock), HttpSend { req -> urls += req.url; responses.removeFirst() })
        val source = WlTrafficInfoSource(http)

        val refused = source.fetch(60_000, peerOk = false)
        assertEquals("http_403", (refused.outcome as Outcome.Refused).why)
        assertEquals(5 * 60_000L, refused.nextUp - refused.endUp)

        val ok = source.fetch(10 * 60_000, peerOk = false)
        assertEquals(113, (ok.outcome as Outcome.Ok).value.items.size)
        assertEquals(0, ok.fails)
        assertEquals(listOf(WlTrafficInfoSource.URL, WlTrafficInfoSource.URL), urls)
        assertTrue(WlTrafficInfoSource.URL.contains("name=fahrtreppeninfo"))
    }
}
