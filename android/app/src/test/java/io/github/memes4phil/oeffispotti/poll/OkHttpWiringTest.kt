package io.github.memes4phil.oeffispotti.poll

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The production HTTP wiring ([GatedHttp.okHttp]) against a MockWebServer on this machine.
 * Real sockets and real time, but only to 127.0.0.1: no operator host is contacted.
 */
class OkHttpWiringTest {
    private val server = MockWebServer()
    private val agent = userAgent("9.9.9")

    private val clock = object : Clock {
        override fun elapsed(): Long = System.nanoTime() / 1_000_000
        override fun wall(): Long = System.currentTimeMillis()
        override fun boot(): Int = 1
    }

    /** A gate without any pause: these tests are about the wire, not about spacing. */
    private val gate = Gate(
        "test", gapMs = 0, fromEnd = true, transport = longArrayOf(0), refused = longArrayOf(0),
        store = MemGateStore(), clock = clock, floorMs = 0,
    )
    private val http = GatedHttp.okHttp(mapOf(gate.key to gate), agent)

    @Before
    fun startServer() = server.start()

    @After
    fun stopServer() = server.close()

    /** One call through the gate; returns what the network layer handed to the source. */
    private fun send(req: HttpReq): HttpRes = runBlocking {
        var seen: HttpRes? = null
        val call = http.call(gate.key, 0, { req }) { res ->
            seen = res
            Outcome.Ok(Unit)
        }
        assertTrue("the call ran and its answer reached the reader", call.outcome is Outcome.Ok)
        seen!!
    }

    private fun url(path: String): String = server.url(path).toString()

    @Test
    fun getCarriesTheProjectUserAgentAndLeavesOnce() {
        server.enqueue(MockResponse(body = "hello"))
        val res = send(HttpReq(url("/list?name=a&name=b"))) as HttpRes.Answer
        assertEquals(200, res.code)
        assertEquals("hello", res.body)
        assertEquals(5, res.bytes)

        val sent = server.takeRequest()
        assertEquals("GET", sent.method)
        assertEquals("/list?name=a&name=b", sent.target)
        assertEquals("OeffiSpotti/9.9.9 (+https://github.com/Memes4Phil/oeffi-spotti)", sent.headers["User-Agent"])
        assertEquals(1, server.requestCount)
    }

    @Test
    fun postCarriesTheProjectUserAgentAndTheExactContentType() {
        server.enqueue(MockResponse(body = "{}"))
        val body = """{"id":"1","lang":"deu"}"""
        send(HttpReq(url("/gate"), body))

        val sent = server.takeRequest()
        assertEquals("POST", sent.method)
        assertEquals(agent, sent.headers["User-Agent"])
        assertEquals("application/json", sent.headers["Content-Type"])
        assertEquals(body, sent.body?.utf8())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun redirectIsReportedAndNotFollowed() {
        server.enqueue(MockResponse(code = 301, headers = headersOf("Location", url("/moved"))))
        server.enqueue(MockResponse(body = "followed"))
        assertEquals(301, (send(HttpReq(url("/old"))) as HttpRes.Answer).code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun serviceUnavailableWithRetryAfterZeroIsNotRepeated() {
        server.enqueue(MockResponse(code = 503, headers = headersOf("Retry-After", "0")))
        server.enqueue(MockResponse(body = "second"))
        assertEquals(503, (send(HttpReq(url("/busy"))) as HttpRes.Answer).code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun requestTimeoutStatusIsNotRepeated() {
        server.enqueue(MockResponse(code = 408, headers = headersOf("Connection", "close")))
        server.enqueue(MockResponse(body = "second"))
        assertEquals(408, (send(HttpReq(url("/slow"))) as HttpRes.Answer).code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun refusedConnectionIsNoAnswerAndNotATimeout() {
        val dead = url("/gone")
        server.close()
        val res = send(HttpReq(dead)) as HttpRes.NoAnswer
        assertFalse(res.timeout)
    }

    @Test
    fun silentServerEndsInTheClientTimeoutBeforeTheGateCutsTheCall() {
        // Nothing is enqueued: the server accepts the request and never answers.
        val started = clock.elapsed()
        val res = send(HttpReq(url("/silent"))) as HttpRes.NoAnswer
        val took = clock.elapsed() - started
        assertTrue(res.timeout)
        // The client's own 10 s limit must fire first; the gate's write-ahead stamp assumes 12 s at most.
        assertTrue("took $took ms", took in 9_000 until Gate.CALL_TIMEOUT_MS)
        assertEquals(1, server.requestCount)
    }
}
