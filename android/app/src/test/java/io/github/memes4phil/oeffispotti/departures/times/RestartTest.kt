package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.poll.Clock
import io.github.memes4phil.oeffispotti.poll.GateStamp
import io.github.memes4phil.oeffispotti.poll.GateStore
import io.github.memes4phil.oeffispotti.poll.GatedHttp
import io.github.memes4phil.oeffispotti.poll.Gates
import io.github.memes4phil.oeffispotti.poll.HttpSend
import io.github.memes4phil.oeffispotti.poll.OebbHimSource
import io.github.memes4phil.oeffispotti.poll.PollLoop
import io.github.memes4phil.oeffispotti.poll.Poller
import io.github.memes4phil.oeffispotti.poll.RecordingSink
import io.github.memes4phil.oeffispotti.poll.WlTrafficInfoSource
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The operators see one phone, whatever happens on it: processes that die in the middle of a request, restarts, a clock
 * that jumps, a CPU that sleeps and a disk that is slow or full. The limits hold between any two requests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RestartTest {
    /** One request as the operators see it: a phone that falls asleep does not make the answer take longer. */
    private class Seen(val ask: Ask, val start: Long, val takes: Long) {
        var end = -1L
        fun over(now: Long) { if (end < 0) end = minOf(now, start + takes) }
        override fun toString() = "$ask@$start-$end"
    }

    /** What outlives a process. */
    private class Phone(val test: TestScope, val dice: Random) {
        var slept = 0L
        var bootAt = 0L
        var boot = 1
        var wallShift = 0L
        val disk = HashMap<String, GateStamp>()
        val numbers = MemNumbers()
        val seen = ArrayList<Seen>()
        val wrong = ArrayList<String>()
        val now: Long get() = test.testScheduler.currentTime + slept
        val clock = object : Clock {
            override fun elapsed() = now - bootAt
            override fun wall() = 1_797_087_600_000L + now + wallShift
            override fun boot() = boot
        }
    }

    private class Process(private val phone: Phone, private val bad: Int) {
        private val dice = phone.dice
        private var alive = true
        private val out = ArrayList<Seen>()
        private val parent = phone.test.backgroundScope.coroutineContext
        val scope = CoroutineScope(parent + SupervisorJob(parent[Job]))
        val holders = MutableStateFlow(emptySet<String>())
        var online = true

        private val store = object : GateStore {
            override fun load(key: String) = phone.disk[key]
            override fun commit(key: String, stamp: GateStamp): Boolean {
                if (!alive || dice.nextInt(200) == 0) return false // full now and then
                if (dice.nextInt(20) == 0) phone.slept += dice.nextLong(1, 800) // and now and then slow
                phone.disk[key] = stamp
                return true
            }
        }
        private val http = GatedHttp(
            Gates.build(store, phone.clock),
            HttpSend { req ->
                val ask = when {
                    req.url.startsWith(WlMonitor.URL) -> Ask.DEPARTURES
                    req.url == WlTrafficInfoSource.URL -> Ask.LIST
                    "HimSearch" in req.body.orEmpty() -> Ask.HIM
                    "StationBoard" in req.body.orEmpty() -> Ask.BOARD
                    else -> Ask.NUMBER
                }
                val ours = ask == Ask.DEPARTURES || ask == Ask.BOARD || ask == Ask.NUMBER
                val takes = if (dice.nextInt(6) == 0) dice.nextLong(5_000, 15_000) else dice.nextLong(50, 2_000)
                val call = Seen(ask, phone.now, takes)
                if (ours && ("ui" !in holders.value || !times.watching.value || !online)) phone.wrong += "$call"
                phone.seen += call
                out += call
                try {
                    delay(takes)
                    when (if (bad > 0) dice.nextInt(60 / bad) else 99) {
                        0 -> FakeCity.FORBIDDEN
                        1, 2 -> FakeCity.SILENCE
                        else -> FakeCity.answer(200, body(ask))
                    }
                } finally {
                    call.over(phone.now)
                }
            },
        )
        val times: LiveTimes = LiveTimes(http, phone.clock, scope, phone.numbers, online = { online })
        val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, phone.clock), RecordingSink(), phone.clock, online = { online })

        init {
            scope.launch { PollLoop(phone.clock, holders, times, poller, http::gate, { online }).run() }
        }

        private fun body(ask: Ask) = when (ask) {
            Ask.DEPARTURES -> """{"data":{"monitors":[]},"message":{"messageCode":1}}"""
            Ask.LIST -> """{"data":{"trafficInfos":[]},"message":{"messageCode":1}}"""
            Ask.NUMBER -> """{"err":"OK","svcResL":[{"err":"OK","res":{"locL":[{"extId":"81","pCls":48,"dist":10}]}}]}"""
            else -> """{"err":"OK","svcResL":[{"err":"OK","res":{}}]}"""
        }

        val busy: Boolean get() = out.any { it.end < 0 }

        /** Nothing is written any more; what was out ends now. */
        fun kill() {
            alive = false
            for (call in out) call.over(phone.now)
            scope.cancel()
        }
    }

    private fun walk(n: Long) = TimesRequest(List(8) { 60290000 + (n + it).toInt() }, TrainStation("Station ${n / 10}", GeoPoint(48.0 + n / 1000.0, 16.0)))

    @Test
    fun theLimitsHoldAcrossDeathsRestartsAndJumpingClocks() {
        var calls = 0
        var halfWay = 0
        var wlGap = Long.MAX_VALUE
        var oebbGap = Long.MAX_VALUE
        val runs = 60
        for (seed in 1..runs) runTest {
            val dice = Random(seed)
            val phone = Phone(this, dice)
            var p = Process(phone, seed % 3)
            fun run(ms: Long) {
                advanceTimeBy(ms)
                runCurrent()
            }
            while (phone.now < 60 * 60_000) {
                when (dice.nextInt(16)) {
                    0, 1, 2 -> { p.holders.value += "ui"; p.times.watch(walk(dice.nextLong(0, 40))) }
                    3 -> { p.holders.value += "ui"; p.times.watch(TimesRequest(emptyList(), null)) }
                    4 -> p.times.stop()
                    5 -> p.holders.value -= "ui"
                    6 -> p.holders.value += "watch"
                    7 -> p.holders.value -= "watch"
                    8 -> p.times.refresh()
                    9 -> p.poller.let { poller -> p.scope.launch { poller.pollOnce(20_000, trigger = "ui") } }
                    10 -> phone.wallShift += dice.nextLong(-3 * 3_600_000, 3 * 3_600_000)
                    11 -> phone.slept += dice.nextLong(1, 90_000) // the CPU sleeps; delays do not see it
                    12 -> p.online = dice.nextInt(3) > 0
                    else -> {
                        if (dice.nextBoolean()) for (i in 0 until 300) if (p.busy) break else run(100)
                        if (p.busy) halfWay++
                        p.kill()
                        runCurrent()
                        if (dice.nextInt(3) == 0) {
                            run(dice.nextLong(0, 40_000))
                            phone.boot++
                            phone.bootAt = phone.now
                            if (dice.nextBoolean()) phone.wallShift += dice.nextLong(-86_400_000, 86_400_000)
                        } else {
                            run(dice.nextLong(0, 3_000))
                        }
                        p = Process(phone, seed % 3)
                    }
                }
                run(if (dice.nextInt(3) == 0) dice.nextLong(10_000, 90_000) else dice.nextLong(1, 8_000))
            }
            for ((a, b) in phone.seen.filter { it.ask == Ask.DEPARTURES || it.ask == Ask.LIST }.zipWithNext()) {
                wlGap = minOf(wlGap, b.start - a.end)
                assertTrue("seed $seed: ${b.start - a.end} ms from $a to $b", a.end >= 0 && b.start - a.end >= 15_000)
            }
            for (ask in listOf(Ask.HIM, Ask.BOARD, Ask.NUMBER)) for ((a, b) in phone.seen.filter { it.ask == ask }.zipWithNext()) {
                oebbGap = minOf(oebbGap, b.start - a.start)
                assertTrue("seed $seed: ${b.start - a.start} ms from $a to $b", b.start - a.start >= 60_000)
            }
            assertTrue("seed $seed: ${phone.wrong}", phone.wrong.isEmpty())
            calls += phone.seen.size
            p.kill()
        }
        println("restarts: $runs runs, $calls calls, $halfWay processes died in the middle of one; smallest distance Wiener Linien $wlGap ms, ÖBB $oebbGap ms")
        assertTrue(halfWay > runs / 2)
    }
}
