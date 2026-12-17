@file:OptIn(InternalCoroutinesApi::class)

package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollSink
import io.github.memes4phil.oeffispotti.core.engine.PollSummary
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.poll.Clock
import io.github.memes4phil.oeffispotti.poll.GateStamp
import io.github.memes4phil.oeffispotti.poll.GateStore
import io.github.memes4phil.oeffispotti.poll.GatedHttp
import io.github.memes4phil.oeffispotti.poll.Gates
import io.github.memes4phil.oeffispotti.poll.HttpSend
import io.github.memes4phil.oeffispotti.poll.OebbHimSource
import io.github.memes4phil.oeffispotti.poll.PollEvents
import io.github.memes4phil.oeffispotti.poll.PollLoop
import io.github.memes4phil.oeffispotti.poll.Poller
import io.github.memes4phil.oeffispotti.poll.WlTrafficInfoSource
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The same parts on several real threads, as on the phone: a screen that calls from its own thread, a worker and a pull
 * to refresh beside it. Time runs [SPEED] times as fast. Short on purpose: the other tests check the rules, this one only
 * looks for races, lost wake-ups and dead loops.
 */
class ThreadsTest {
    private class Call(val ask: Ask, val start: Long) {
        @Volatile
        var end = -1L
        override fun toString() = "$ask@$start-$end"
    }

    private class Fast(threads: Int) : CoroutineDispatcher(), Delay {
        val pool: ExecutorService = Executors.newFixedThreadPool(threads)
        val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

        override fun dispatch(context: CoroutineContext, block: Runnable) = pool.execute(block)

        override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
            val f = timer.schedule({ with(continuation) { this@Fast.resumeUndispatched(Unit) } }, timeMillis * 1_000 / SPEED + 1, TimeUnit.MICROSECONDS)
            continuation.invokeOnCancellation { f.cancel(false) }
        }

        override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
            val f = timer.schedule(block, timeMillis * 1_000 / SPEED + 1, TimeUnit.MICROSECONDS)
            return DisposableHandle { f.cancel(false) }
        }
    }

    private fun walk(n: Int) = TimesRequest(List(8) { 60290000 + n + it }, TrainStation("Station ${n / 10}", GeoPoint(48.0 + n / 1000.0, 16.0)))

    @Test
    fun manyThreadsKeepTheLimitsAndNothingGetsStuck() {
        for (seed in 1..3) round(seed)
    }

    private fun round(seed: Int) {
        val fast = Fast(4)
        val began = System.nanoTime()
        val clock = object : Clock {
            override fun elapsed() = 10_000_000 + (System.nanoTime() - began) * SPEED / 1_000_000
            override fun wall() = 1_797_087_600_000L + elapsed()
            override fun boot() = 1
        }
        val wrong = Collections.synchronizedList(ArrayList<String>())
        val scope = CoroutineScope(SupervisorJob() + fast + CoroutineExceptionHandler { _, e -> wrong += "crash $e" })
        val calls = Collections.synchronizedList(ArrayList<Call>())
        val holders = MutableStateFlow(emptySet<String>())
        val healthy = AtomicInteger()
        lateinit var times: LiveTimes
        // Taken before the threads are stopped: what is under way at that moment fails, and that says nothing.
        var errors = emptyList<String>()
        try {
            val disk = ConcurrentHashMap<String, GateStamp>()
            for (key in listOf(Gates.WL, Gates.OEBB_HIM, Gates.OEBB_BOARD, Gates.OEBB_GEO)) disk[key] = GateStamp(1, 0, 0, 0)
            val store = object : GateStore {
                override fun load(key: String) = disk[key]
                override fun commit(key: String, stamp: GateStamp) = true.also { disk[key] = stamp }
            }
            val http = GatedHttp(
                Gates.build(store, clock),
                HttpSend { req ->
                    val ask = when {
                        req.url.startsWith(WlMonitor.URL) -> Ask.DEPARTURES
                        req.url == WlTrafficInfoSource.URL -> Ask.LIST
                        "HimSearch" in req.body.orEmpty() -> Ask.HIM
                        "StationBoard" in req.body.orEmpty() -> Ask.BOARD
                        else -> Ask.NUMBER
                    }
                    val call = Call(ask, clock.elapsed())
                    calls += call
                    val dice = java.util.concurrent.ThreadLocalRandom.current()
                    try {
                        delay(if (healthy.get() == 1) 200 else dice.nextLong(1, 3_000))
                        if (healthy.get() == 0 && dice.nextInt(40) == 0) {
                            FakeCity.SILENCE
                        } else {
                            FakeCity.answer(
                                200,
                                when (ask) {
                                    Ask.DEPARTURES -> """{"data":{"monitors":[]},"message":{"messageCode":1}}"""
                                    Ask.LIST -> """{"data":{"trafficInfos":[]},"message":{"messageCode":1}}"""
                                    Ask.NUMBER -> """{"err":"OK","svcResL":[{"err":"OK","res":{"locL":[{"extId":"81","pCls":48,"dist":10}]}}]}"""
                                    else -> """{"err":"OK","svcResL":[{"err":"OK","res":{}}]}"""
                                },
                            )
                        }
                    } finally {
                        call.end = clock.elapsed()
                    }
                },
            )
            val events = object : PollEvents {
                override fun error(where: String, e: Throwable) { wrong += "$where $e" }
            }
            val numbers = object : StationNumbers {
                val map = ConcurrentHashMap<TrainStation, String>()
                override fun load(station: TrainStation) = map[station]
                override fun save(station: TrainStation, number: String) { map[station] = number }
            }
            // The database is told one thing after the other, whoever polls.
            val inside = AtomicInteger()
            val sink = object : PollSink {
                override suspend fun onPoll(input: PollInput): PollSummary {
                    if (inside.incrementAndGet() > 1) wrong += "two polls in the sink at once"
                    delay(50)
                    inside.decrementAndGet()
                    return PollSummary(0, 0)
                }
            }
            times = LiveTimes(http, clock, scope, numbers, events = events)
            val poller = Poller(WlTrafficInfoSource(http), OebbHimSource(http, clock), sink, clock, events = events)
            scope.launch { PollLoop(clock, holders, times, poller, http::gate, onError = { wrong += "loop $it" }).run() }

            val dice = Random(seed)
            val until = clock.elapsed() + 20 * 60_000
            while (clock.elapsed() < until) {
                when (dice.nextInt(12)) {
                    0, 1, 2 -> { holders.value += "ui"; times.watch(walk(dice.nextInt(40))) }
                    3 -> times.watch(TimesRequest(emptyList(), null))
                    4 -> times.stop()
                    5 -> { times.stop(); times.watch(walk(1)) }
                    6 -> repeat(20) { times.stop(); times.watch(walk(it)) }
                    7 -> { times.stop(); holders.value -= "ui" }
                    8 -> holders.value += "watch"
                    9 -> holders.value -= "watch"
                    10 -> repeat(5) { times.refresh() }
                    else -> scope.launch { poller.pollOnce(20_000, trigger = "ui") }
                }
                Thread.sleep(if (dice.nextInt(3) == 0) dice.nextLong(0, 60) else dice.nextLong(0, 3))
            }

            // Whatever happened: everything comes back, and the list goes on.
            healthy.set(1)
            times.stop()
            holders.value = emptySet()
            Thread.sleep(3 * 60_000 / SPEED)
            val lists = calls.toList().count { it.ask == Ask.LIST }
            holders.value = setOf("ui")
            times.watch(walk(3))
            val from = clock.elapsed()
            fun back() = times.times.value.let { it.wl.state == TimesState.FRESH && it.train.state == TimesState.FRESH && it.stops.keys == walk(3).stops.toSet() } &&
                calls.toList().count { it.ask == Ask.LIST } > lists
            while (!back() && clock.elapsed() - from < 10 * 60_000) Thread.sleep(5)
            assertTrue("seed $seed: did not come back, ${times.times.value}", back())
            errors = wrong.toList()
        } finally {
            scope.cancel()
            fast.pool.shutdownNow()
            fast.timer.shutdownNow()
        }

        val sent = calls.toList().sortedBy { it.start }
        for ((a, b) in sent.filter { it.ask == Ask.DEPARTURES || it.ask == Ask.LIST }.zipWithNext()) {
            assertTrue("seed $seed: $a, then $b", a.end >= 0 && b.start - a.end >= 15_000)
        }
        // The start is noted a moment after the gate took it; a thread that stalls in between looks like a shorter distance.
        for (ask in listOf(Ask.HIM, Ask.BOARD, Ask.NUMBER)) for ((a, b) in sent.filter { it.ask == ask }.zipWithNext()) {
            assertTrue("seed $seed: $a, then $b", b.start - a.start >= 45_000)
        }
        assertEquals("seed $seed", emptyList<String>(), errors)
        assertTrue("seed $seed: only ${sent.size} calls", sent.size > 50)
    }

    private companion object {
        const val SPEED = 300L
    }
}
