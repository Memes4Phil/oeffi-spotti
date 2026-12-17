package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Long stretches of watching together with the disruption polling, on virtual time. The operators' limits are checked
 * on every single call: 15 s from the end of any Wiener Linien call to the start of the next, 60 s from start to start
 * for each ÖBB method.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LimitsSimulationTest {
    private val minute = 60_000L

    /** Largest age of the departures and of the disruption list, looked at every 100 ms once there is an answer. */
    private class Ages(var departures: Long = 0, var list: Long = 0) {
        fun look(city: FakeCity) {
            val wall = city.clock.wall()
            city.times.times.value.wl.answeredAt?.let { departures = maxOf(departures, wall - it) }
            city.poller.status.value.wl.lastOkAt.takeIf { it > 0 }?.let { list = maxOf(list, wall - it) }
        }
    }

    private fun FakeCity.watchFor(ms: Long, ages: Ages, each: (Long) -> Unit = {}) {
        for (step in 0 until ms / 100) {
            each(step * 100)
            run(100)
            ages.look(this)
        }
    }

    /** Another station every few seconds. */
    private fun walk(n: Long) = TimesRequest(List(8) { 60290000 + (n + it).toInt() }, TrainStation("Station ${n / 10}", GeoPoint(48.0 + n / 1000.0, 16.0)))

    @Test
    fun standingStillForFortyMinutes() = runTest {
        val random = Random(1)
        val city = FakeCity(this).apply { takes = { random.nextLong(100, 900) } }
        val ages = Ages()
        city.open(FakeCity.HOME.copy(train = FakeCity.STATION))
        city.watchFor(40 * minute, ages)
        city.assertLimits()

        val wl = city.sent.filter { it.wl }
        // Departures, list, departures, and so on, 20 s apart; the list a little earlier, once it is a minute old.
        var list = -1_000_000L
        wl.forEachIndexed { i, call ->
            assertEquals("call $i", if (i % 3 == 1) Ask.LIST else Ask.DEPARTURES, call.ask)
            if (i % 3 == 1) {
                assertEquals("call $i", maxOf(wl[i - 1].end + 15_000, list + 60_000).coerceAtMost(i * 20_000L), call.start)
                list = call.start
            } else {
                assertEquals("call $i", i * 20_000L, call.start)
            }
        }
        assertEquals(121, wl.size)
        println("standing still: departures at most ${ages.departures} ms old, list ${ages.list} ms")
        assertTrue("departures ${ages.departures} ms old", ages.departures <= 41_000)
        assertTrue("list ${ages.list} ms old", ages.list <= 61_000)
        assertTrue("ÖBB messages every minute", city.of(Ask.HIM).size in 40..41)
        assertTrue("trains every minute", city.of(Ask.BOARD).size in 39..41)
        assertEquals(1, city.of(Ask.NUMBER).size)
    }

    @Test
    fun movingEveryFewSecondsAddsNoRequests() = runTest {
        val random = Random(2)
        val city = FakeCity(this).apply { takes = { random.nextLong(100, 900) } }
        val ages = Ages()
        city.open(walk(0))
        city.watchFor(40 * minute, ages) { at -> if (at % 3_000 == 0L) city.times.watch(walk(at / 3_000)) }
        city.assertLimits()

        val wl = city.sent.filter { it.wl }
        println("moving: ${wl.size} calls; departures at most ${ages.departures} ms old, list ${ages.list} ms")
        // Standing still sends 121: one slot may be used early, and that is all.
        assertTrue("${wl.size} calls", wl.size in 121..122)
        assertTrue("list asked ${city.of(Ask.LIST).size} times", city.of(Ask.LIST).size in 39..41)
        assertTrue("departures ${ages.departures} ms old", ages.departures <= 41_000)
        assertTrue("list ${ages.list} ms old", ages.list <= 81_000)
        assertTrue("stations looked up ${city.of(Ask.NUMBER).size} times", city.of(Ask.NUMBER).size <= 41)
    }

    @Test
    fun switchingTabsBackAndForth() = runTest {
        val dice = Random(4)
        val city = FakeCity(this).apply { takes = { dice.nextLong(100, 900) } }
        val ages = Ages()
        city.show()
        var wait = 0L
        while (city.now < 40 * minute) {
            city.open(FakeCity.HOME.copy(train = FakeCity.STATION))
            val opened = city.now
            var fresh = false
            city.watchFor(dice.nextLong(1, 40) * 1_000, ages) {
                val age = city.times.times.value.wl.answeredAt?.let { at -> city.clock.wall() - at } ?: Long.MAX_VALUE
                if (!fresh && age <= 41_000) {
                    fresh = true
                    wait = maxOf(wait, city.now - opened)
                }
            }
            city.times.stop()
            city.run(dice.nextLong(1, 40) * 1_000)
        }
        city.assertLimits()
        val gap = city.of(Ask.LIST).map { it.end }.zipWithNext { a, b -> b - a }.max()
        val wl = city.sent.count { it.wl }
        println("switching tabs: $wl calls in 40 minutes; list at most $gap ms old; " +
            "departures at most ${ages.departures} ms old on coming back, and then new after at most $wait ms")
        assertTrue("$wait ms until new departures", wait <= 17_000)
        assertTrue("list $gap ms old", gap <= 81_000)
        // The gate alone would allow about 156.
        assertTrue("$wl calls", wl <= 140)
    }

    @Test
    fun aRefusalInTheMiddleAndSlowAnswers() = runTest {
        val random = Random(3)
        val city = FakeCity(this).apply { takes = { random.nextLong(2_000, 9_000) } }
        val ages = Ages()
        city.open(FakeCity.HOME.copy(train = FakeCity.STATION))
        city.watchFor(15 * minute, ages)
        println("slow answers: departures at most ${ages.departures} ms old, list ${ages.list} ms")
        assertTrue("departures ${ages.departures} ms old", ages.departures <= 65_000)
        assertTrue("list ${ages.list} ms old", ages.list <= 90_000)

        // One 403 on whatever comes next from Wiener Linien, and one from the trains.
        val refused = HashSet<Ask>()
        city.reply = { ask -> if (ask != Ask.HIM && refused.none { it == ask || (it != Ask.BOARD && ask != Ask.BOARD) }) FakeCity.FORBIDDEN.also { refused += ask } else null }
        city.watchFor(30 * minute, Ages())
        city.assertLimits()
        assertEquals(2, city.sent.count { it.answer === FakeCity.FORBIDDEN })
        val after = city.sent.filter { it.wl }.let { wl -> wl[wl.indexOfFirst { it.answer === FakeCity.FORBIDDEN } + 1] }
        assertEquals("the departures go first after the pause", Ask.DEPARTURES, after.ask)
    }

    /** Anything that can happen, in any order: many runs of 45 minutes, each with its own dice. */
    @Test
    fun anyOrderOfEventsKeepsTheLimits() {
        var calls = 0
        for (seed in 1..60) runTest {
            val dice = Random(seed)
            val city = FakeCity(this, asked = seed % 2 == 0)
            val bad = seed % 3 // none, a few, many failures
            city.takes = { if (dice.nextInt(10) == 0) dice.nextLong(8_000, 15_000) else dice.nextLong(50, 2_000) }
            city.reply = {
                when (dice.nextInt(if (bad == 0) 1_000_000 else 60 / bad)) {
                    0 -> FakeCity.FORBIDDEN
                    1, 2 -> FakeCity.SILENCE
                    else -> null
                }
            }
            while (city.now < 45 * minute) {
                when (dice.nextInt(14)) {
                    0, 1 -> city.open(walk(dice.nextLong(0, 40)))
                    2 -> city.open(TimesRequest(emptyList(), null))
                    3 -> city.times.stop() // another tab
                    4 -> city.hide()
                    5 -> city.show()
                    6 -> { city.times.stop(); city.hide() }
                    7 -> city.holders.value += "watch"
                    8 -> city.holders.value -= "watch"
                    9 -> city.online = dice.nextInt(3) > 0
                    10 -> repeat(dice.nextInt(1, 5)) { city.times.refresh() }
                    11 -> backgroundScope.launch { city.poller.pollOnce(20_000, trigger = "ui") } // pull to refresh, or the worker
                    12 -> repeat(10) { city.times.watch(walk(dice.nextLong(0, 40))); city.run(dice.nextLong(1, 3_000)) }
                    else -> if (city.times.watching.value) { city.times.stop(); city.run(dice.nextLong(1, 2_000)); city.open(walk(1)) }
                }
                city.run(if (dice.nextInt(3) == 0) dice.nextLong(30_000, 240_000) else dice.nextLong(1, 12_000))
            }
            try {
                city.assertLimits()
            } catch (e: AssertionError) {
                throw AssertionError("seed $seed: ${e.message}", e)
            }
            // Whatever happened: with a healthy network everything is back after the longest pause.
            city.online = true
            city.reply = { null }
            city.takes = { 300 }
            city.times.stop()
            city.hide()
            city.run(16 * minute)
            city.open(FakeCity.HOME.copy(train = FakeCity.STATION))
            city.run(2 * minute)
            val ages = Ages()
            city.watchFor(3 * minute, ages)
            city.assertLimits()
            assertEquals("seed $seed", FakeCity.HOME.stops.toSet(), city.times.times.value.stops.keys)
            assertEquals("seed $seed", TimesState.FRESH, city.times.times.value.wl.state)
            assertEquals("seed $seed", TimesState.FRESH, city.times.times.value.train.state)
            assertTrue("seed $seed: ${ages.departures} and ${ages.list} ms", ages.departures <= 41_000 && ages.list <= 61_000)
            calls += city.sent.size
        }
        println("any order: $calls calls checked")
        assertTrue("only $calls calls", calls > 3_000)
    }
}
