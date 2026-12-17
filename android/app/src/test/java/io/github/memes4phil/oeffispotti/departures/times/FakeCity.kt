package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.poll.FakeClock
import io.github.memes4phil.oeffispotti.poll.GateStamp
import io.github.memes4phil.oeffispotti.poll.GatedHttp
import io.github.memes4phil.oeffispotti.poll.Gates
import io.github.memes4phil.oeffispotti.poll.HttpLine
import io.github.memes4phil.oeffispotti.poll.HttpReq
import io.github.memes4phil.oeffispotti.poll.HttpRes
import io.github.memes4phil.oeffispotti.poll.HttpSend
import io.github.memes4phil.oeffispotti.poll.MemGateStore
import io.github.memes4phil.oeffispotti.poll.OebbConfig
import io.github.memes4phil.oeffispotti.poll.OebbConfigSource
import io.github.memes4phil.oeffispotti.poll.OebbConfigStore
import io.github.memes4phil.oeffispotti.poll.OebbHimSource
import io.github.memes4phil.oeffispotti.poll.PollEvents
import io.github.memes4phil.oeffispotti.poll.PollLoop
import io.github.memes4phil.oeffispotti.poll.Poller
import io.github.memes4phil.oeffispotti.poll.RecordingSink
import io.github.memes4phil.oeffispotti.poll.WlTrafficInfoSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertTrue

/** The requests of the app. */
enum class Ask { DEPARTURES, LIST, CONFIG, HIM, BOARD, NUMBER }

/** One request on the fake wire. */
class Sent(val ask: Ask, val start: Long, val req: HttpReq) {
    var end = -1L
    var answer: HttpRes? = null
    val wl: Boolean get() = ask == Ask.DEPARTURES || ask == Ask.LIST
    override fun toString() = "$ask@$start-$end"
}

/**
 * The whole polling part of the app on virtual time: the real gates, poller, loop and departures over a wire that
 * answers by itself. Everything that is sent is in [sent]; what must not have been sent at all is in [wrong].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class FakeCity(
    private val test: TestScope,
    val store: MemGateStore = MemGateStore(),
    val numbers: StationNumbers = MemNumbers(),
    asked: Boolean = true,
) {
    val clock = FakeClock({ test.testScheduler.currentTime })
    val now: Long get() = test.testScheduler.currentTime
    val sent = ArrayList<Sent>()
    val wrong = ArrayList<String>()
    val lines = ArrayList<HttpLine>()
    val recorded = ArrayList<String>()
    val sink = RecordingSink()
    val holders = MutableStateFlow(emptySet<String>())
    var online = true

    /** How long an answer takes, and what it is; null stands for a good one. */
    var takes: (Ask) -> Long = { 300 }
    var reply: (Ask) -> HttpRes? = { null }

    private val scope: CoroutineScope = test.backgroundScope
    private val events = object : PollEvents {
        override fun http(line: HttpLine) { lines += line }
        override fun answer(src: String, contentKey: String, body: String) { recorded += body }
        override fun raw(src: String, tag: String, body: String) { recorded += "$tag $body" }
        override fun error(where: String, e: Throwable) { wrong += "$where ${e.javaClass.simpleName}" }
    }

    init {
        // As if the app had run before: every gate open, the ÖBB config read today.
        if (asked) {
            for (key in listOf(Gates.WL, Gates.OEBB_HIM, Gates.OEBB_BOARD, Gates.OEBB_GEO)) store.map[key] = GateStamp(1, 0, clock.wall(), 0)
            store.map[Gates.OEBB_CONFIG] = GateStamp(1, DAY, clock.wall() + DAY, 0)
        }
    }

    private val wire = HttpSend { req ->
        val ask = kind(req)
        val call = Sent(ask, now, req)
        sent += call
        val ours = ask == Ask.DEPARTURES || ask == Ask.BOARD || ask == Ask.NUMBER
        if (ours && "ui" !in holders.value) wrong += "$call while the app is not visible"
        if (ours && !times.watching.value) wrong += "$call while nobody watches"
        if (ours && !online) wrong += "$call without network"
        try {
            delay(takes(ask))
            (reply(ask) ?: good(ask, req)).also { call.answer = it }
        } finally {
            call.end = now
        }
    }
    private val http: GatedHttp = GatedHttp(Gates.build(store, clock) { key, call -> lines += HttpLine.of(key, call, clock) }, wire)
    private val config = OebbConfigSource(http, object : OebbConfigStore {
        override fun load(): OebbConfig? = null
        override fun save(config: OebbConfig) = Unit
    })
    val times: LiveTimes = LiveTimes(http, clock, scope, numbers, config::current, { online }, events)
    val poller = Poller(
        WlTrafficInfoSource(http), OebbHimSource(http, clock, config::current), sink, clock, online = { online }, events = events, oebbConfig = config,
    )
    val loop = scope.launch {
        PollLoop(clock, holders, times, poller, http::gate, { online }, onError = { wrong += "poll ${it.javaClass.simpleName}" }).run()
    }

    fun show() { holders.value += "ui" }
    fun hide() { holders.value -= "ui" }

    /** The departures screen appears with its stations known. */
    fun open(request: TimesRequest = HOME) {
        show()
        times.watch(request)
    }

    fun run(ms: Long) {
        test.advanceTimeBy(ms)
        test.runCurrent()
    }

    fun of(vararg asks: Ask): List<Sent> = sent.filter { it.ask in asks }
    fun starts(vararg asks: Ask): List<Long> = of(*asks).map { it.start }

    /** The operators' limits on every single call, and nothing sent that must not be. */
    fun assertLimits() {
        val wl = sent.filter { it.wl }
        for ((a, b) in wl.zipWithNext()) {
            assertTrue("$a still out when $b left", a.end >= 0)
            assertTrue("only ${b.start - a.end} ms from $a to $b", b.start - a.end >= 15_000)
        }
        assertPauses(wl, refused = listOf(5, 10, 15), silent = listOf(0.5, 1.0, 2.0))
        for (ask in listOf(Ask.HIM, Ask.BOARD, Ask.NUMBER)) {
            for ((a, b) in of(ask).zipWithNext()) assertTrue("only ${b.start - a.start} ms from $a to $b", b.start - a.start >= 60_000)
            assertPauses(of(ask), refused = listOf(2, 4, 8, 15), silent = listOf(1.0, 2.0))
        }
        assertTrue("config asked twice", of(Ask.CONFIG).size <= 1)
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /**
     * After a failure the next call behind the same gate waits for the step (in minutes) that belongs to the number of
     * failures in a row: those of the service itself or of all together, whichever is more.
     */
    private fun assertPauses(calls: List<Sent>, refused: List<Int>, silent: List<Double>) {
        var all = 0
        val own = HashMap<Ask, Int>()
        for ((a, b) in calls.zipWithNext()) {
            val answer = a.answer ?: continue // cut off half way
            if (answer is HttpRes.Answer && answer.code == 200) {
                all = 0
                own[a.ask] = 0
                continue
            }
            all++
            own.merge(a.ask, 1, Int::plus)
            val step = maxOf(all, own.getValue(a.ask)) - 1
            val minutes = if (answer is HttpRes.Answer) refused[minOf(step, refused.lastIndex)].toDouble() else silent[minOf(step, silent.lastIndex)]
            assertTrue("only ${b.start - a.end} ms after failure ${step + 1} of $a: $b", b.start - a.end >= minutes * 60_000)
        }
    }

    private fun kind(req: HttpReq): Ask = when {
        req.url.startsWith(WlMonitor.URL) -> Ask.DEPARTURES
        req.url == WlTrafficInfoSource.URL -> Ask.LIST
        req.url == OebbConfigSource.URL -> Ask.CONFIG
        "HimSearch" in req.body.orEmpty() -> Ask.HIM
        "StationBoard" in req.body.orEmpty() -> Ask.BOARD
        "LocGeoPos" in req.body.orEmpty() -> Ask.NUMBER
        else -> error("unknown request")
    }

    private fun good(ask: Ask, req: HttpReq): HttpRes = answer(
        200,
        when (ask) {
            Ask.DEPARTURES -> req.url.substringAfter('?').split('&').joinToString(",", """{"data":{"monitors":[""", """]},"message":{"messageCode":1}}""") {
                """{"locationStop":{"properties":{"name":"${it.substringAfter('=')}","title":"$SECRET_NAME"}},"lines":[{"name":"O","towards":"$SECRET_NAME","departures":{"departure":[{"departureTime":{"timePlanned":"2026-12-17T08:00:00.000+0100"}}]}}]}"""
            }
            Ask.LIST -> """{"data":{"trafficInfos":[]},"message":{"messageCode":1}}"""
            Ask.CONFIG -> """hciVersion:"1.88",hciExt:"OEBB.14",aid:"abcdEFGH1234""""
            Ask.HIM -> """{"err":"OK","svcResL":[{"err":"OK","res":{}}]}"""
            Ask.NUMBER -> """{"err":"OK","svcResL":[{"err":"OK","res":{"locL":[{"extId":"$SECRET_NUMBER","name":"$SECRET_NAME","pCls":48,"dist":10}]}}]}"""
            Ask.BOARD -> """{"err":"OK","svcResL":[{"err":"OK","res":{"common":{"prodL":[{"nameS":"S 45","cls":32}]},
                "jnyL":[{"date":"20261217","dirTxt":"$SECRET_NAME","prodX":0,"stbStop":{"dTimeS":"080000"}}]}}]}"""
        },
    )

    companion object {
        private const val DAY = 86_400_000L
        const val SECRET_NAME = "Beispielplatz"
        const val SECRET_NUMBER = "8199999"
        val STATION = TrainStation("Beispielbahnhof", GeoPoint(48.123456, 16.654321))
        val HOME = TimesRequest(listOf(60299001, 60299002), null)
        val FORBIDDEN = answer(403, "<html><body>$SECRET_NAME</body></html>")
        val SILENCE = HttpRes.NoAnswer("SocketTimeoutException", timeout = true)

        fun answer(code: Int, body: String) = HttpRes.Answer(code, body, body.length)
    }
}

internal class MemNumbers : StationNumbers {
    val map = HashMap<TrainStation, String>()
    override fun load(station: TrainStation) = map[station]
    override fun save(station: TrainStation, number: String) { map[station] = number }
}
