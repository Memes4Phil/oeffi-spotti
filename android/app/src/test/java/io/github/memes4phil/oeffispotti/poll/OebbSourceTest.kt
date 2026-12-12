package io.github.memes4phil.oeffispotti.poll

import java.time.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ÖBB parsing. The recorded ÖBB files are git-ignored; tests that need them are skipped when they are
 * absent. Assertions never print response text.
 */
class OebbSourceTest {
    private fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.toByteArray().size)

    private fun himWhy(res: HttpRes, peerOk: Boolean = false): String = (OebbHimSource.read(res, peerOk) as Outcome.Refused).why

    // --- config ---------------------------------------------------------------------------------

    @Test
    fun recordedConfigYieldsAidVersionAndExtension() {
        val js = Fixtures.oebb("01-webapp-config.js")
        val config = (OebbConfigSource.read(answer(200, js)) as Outcome.Ok).value
        assertEquals("1.88", config.ver)
        assertEquals("OEBB.14", config.ext)
        assertTrue("aid not found", config.aid.length >= 8)
        assertTrue("recorded aid differs from the built-in fallback", config.aid == OebbConfigSource.FALLBACK.aid)
    }

    @Test
    fun configWithoutKeysOrWithAnErrorStatusIsRefused() {
        assertEquals("no_keys", (OebbConfigSource.read(answer(200, "var x = {};")) as Outcome.Refused).why)
        assertEquals("http_404", (OebbConfigSource.read(answer(404, "")) as Outcome.Refused).why)
        val synthetic = """hciVersion:"1.99",hciExt:"OEBB.15",auth:{type:"AID",aid:"abcdEFGH1234"}"""
        assertEquals(OebbConfig("abcdEFGH1234", "1.99", "OEBB.15"), (OebbConfigSource.read(answer(200, synthetic)) as Outcome.Ok).value)
        assertTrue(OebbConfigSource.read(HttpRes.NoAnswer("UnknownHostException", false)) is Outcome.Failed)
    }

    // --- HimSearch ------------------------------------------------------------------------------

    @Test
    fun recordedHimSearchGives21Ids() {
        val body = Fixtures.oebb("04-gate-HimSearch.json")
        val fetched = (OebbHimSource.read(answer(200, body), peerOk = true) as Outcome.Ok).value
        assertEquals(21, fetched.items.size)
        assertEquals(21, fetched.items.map { it.id }.toSet().size)
        assertTrue(fetched.items.all { it.id.startsWith("HIM_") })
    }

    @Test
    fun requestBodyMatchesTheRecordedRequest() {
        val meta = Json.parseToJsonElement(Fixtures.oebb("04-gate-HimSearch.meta.json")).jsonObject
        val recorded = meta.getValue("request").jsonObject.getValue("body")
        val at = LocalDateTime.parse("2026-12-12T16:58:59").atZone(java.time.ZoneId.of("Europe/Vienna")).toInstant().toEpochMilli()
        val built = Json.parseToJsonElement(OebbHimSource.body(OebbConfigSource.FALLBACK, at))
        assertTrue("built HimSearch body differs from the recorded one", built == recorded)
    }

    @Test
    fun himSearchErrorsMapToRefusals() {
        assertEquals("http_403", himWhy(answer(403, "")))
        assertEquals("http_500", himWhy(answer(500, "{}")))
        assertEquals("non_json", himWhy(answer(200, "<html><body>Wartung</body></html>")))
        assertEquals("err_AUTH", himWhy(answer(200, """{"ver":"1.88","err":"AUTH","errTxt":"x"}""")))
        assertEquals("err_none", himWhy(answer(200, """{"ver":"1.88"}""")))
        assertEquals("no_svc", himWhy(answer(200, """{"err":"OK","svcResL":[]}""")))
        assertEquals("svc_H890", himWhy(answer(200, """{"err":"OK","svcResL":[{"meth":"HimSearch","err":"H890"}]}""")))
    }

    @Test
    fun himSearchWithoutMessagesIsHealthyAndEmpty() {
        val ok = OebbHimSource.read(answer(200, """{"err":"OK","svcResL":[{"meth":"HimSearch","err":"OK","res":{}}]}"""), false)
        assertEquals(0, (ok as Outcome.Ok).value.items.size)
    }

    @Test
    fun timeoutCountsAsRefusedOnlyWhenWienerLinienJustAnswered() {
        val timeout = HttpRes.NoAnswer("SocketTimeoutException", timeout = true)
        assertEquals("timeout_wl_ok", himWhy(timeout, peerOk = true))
        assertTrue(OebbHimSource.read(timeout, peerOk = false) is Outcome.Failed)
        val reset = HttpRes.NoAnswer("ConnectException", timeout = false)
        assertTrue(OebbHimSource.read(reset, peerOk = true) is Outcome.Failed)
    }
}
