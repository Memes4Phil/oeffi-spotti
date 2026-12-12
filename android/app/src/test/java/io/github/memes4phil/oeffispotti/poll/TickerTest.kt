package io.github.memes4phil.oeffispotti.poll

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tick grid on virtual time. Deep sleep is modelled by moving the clock forward while a delay is
 * pending: elapsedRealtime counts the sleep, the coroutine delay does not.
 */
class TickerTest {
    private val period = 30_000L

    private class Seen(val at: Long, val tick: Tick)

    private fun TestScope.startLoop(clock: FakeClock, bodyMs: Long = 0L): MutableList<Seen> {
        val seen = ArrayList<Seen>()
        backgroundScope.launch {
            TickLoop(clock, period) { tick ->
                seen += Seen(clock.elapsed(), tick)
                if (bodyMs > 0) delay(bodyMs)
            }.run()
        }
        return seen
    }

    /** Never bunched: every tick runs in its own grid slot, and seq has no gaps (nothing replayed). */
    private fun assertNotBunched(seen: List<Seen>) {
        val slots = seen.map { it.at / period }
        assertEquals("two ticks in one slot: ${seen.map { it.at }}", slots.size, slots.toSet().size)
        assertEquals("ticks out of order: ${seen.map { it.at }}", slots.sorted(), slots)
        assertEquals(seen.indices.map { it.toLong() }, seen.map { it.tick.seq })
    }

    @Test
    fun onTimeTicksFollowTheGrid() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val seen = startLoop(clock)
        advanceTimeBy(5 * period + 1)
        assertEquals(listOf(0L, 30_000L, 60_000L, 90_000L, 120_000L, 150_000L), seen.map { it.at })
        assertTrue(seen.all { it.tick.lateMs == 0L && it.tick.missed == 0L })
    }

    @Test
    fun lateTickRunsOnceAndTheNextTakesTheNextFreeSlot() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val seen = startLoop(clock)
        advanceTimeBy(45_000) // ticks at 0 and 30 s; the next delay ends at virtual 60 s
        clock.elapsedOffset += 95_000 // the CPU slept 95 s during that delay
        advanceTimeBy(75_000)

        assertEquals(listOf(0L, 30_000L, 155_000L, 180_000L, 210_000L), seen.map { it.at })
        val late = seen[2].tick
        assertEquals(95_000L, late.lateMs)
        assertEquals(3L, late.missed)
        assertEquals(0L, seen[3].tick.lateMs)
        assertNotBunched(seen)
    }

    @Test
    fun tickLateByAlmostAPeriodDoesNotShareASlot() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val seen = startLoop(clock)
        advanceTimeBy(45_000)
        clock.elapsedOffset += 29_000
        advanceTimeBy(60_000)

        assertEquals(listOf(0L, 30_000L, 89_000L, 90_000L, 120_000L), seen.map { it.at })
        assertEquals(0L, seen[2].tick.missed)
        assertNotBunched(seen)
    }

    @Test
    fun slowBodyNeverCausesCatchUpTicks() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val seen = startLoop(clock, bodyMs = 40_000)
        advanceTimeBy(10 * 60_000)

        assertNotBunched(seen)
        for (i in 1 until seen.size) {
            val gap = seen[i].at - seen[i - 1].at
            assertTrue("tick $i started $gap ms after the previous one", gap >= 40_000)
        }
        // 10 minutes with a 40 s body: one tick per 40 s at most.
        assertTrue("${seen.size} ticks", seen.size <= 10 * 60 / 40 + 1)
    }

    @Test
    fun repeatedSleepsNeverReplayMissedSlots() = runTest {
        val clock = FakeClock({ testScheduler.currentTime })
        val seen = startLoop(clock)
        repeat(20) { i ->
            advanceTimeBy(period / 2)
            clock.elapsedOffset += (i % 5) * 41_000L
            advanceTimeBy(period / 2)
        }
        assertNotBunched(seen)
        assertTrue(seen.sumOf { it.tick.missed } > 0)
    }
}
