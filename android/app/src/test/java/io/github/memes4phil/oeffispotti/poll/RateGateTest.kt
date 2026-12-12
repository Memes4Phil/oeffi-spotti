package io.github.memes4phil.oeffispotti.poll

import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RateGateTest {
    private val sec = 1_000L
    private val min = 60 * sec
    private val longWait = 24 * 60 * min

    private fun TestScope.clock() = FakeClock({ testScheduler.currentTime })

    /** Runs one call that takes [durMs] and ends with [outcome]. */
    private suspend fun Gate.once(clock: Clock, outcome: Outcome<Unit>, durMs: Long = sec): Gated<Unit> =
        call(longWait) {
            delay(durMs)
            outcome
        }.also { assertTrue("call ran", it.outcome !is Outcome.Skipped && it.endUp <= clock.elapsed()) }

    // --- spacing -------------------------------------------------------------------------------

    @Test
    fun wlKeepsFifteenSecondsFromEndToStartUnderConcurrentCallers() = runTest {
        val clock = clock()
        val gate = Gates.build(MemGateStore(), clock).getValue(Gates.WL)
        val spans = Collections.synchronizedList(ArrayList<LongArray>())
        val durations = listOf(200L, 3_000L, 9_000L, 50L, 1_500L, 7_000L, 11_000L, 0L)
        durations.map { d ->
            launch {
                val r = gate.call(longWait) {
                    val s = clock.elapsed()
                    delay(d)
                    spans += longArrayOf(s, clock.elapsed())
                    Outcome.Ok(Unit)
                }
                assertTrue(r.outcome is Outcome.Ok)
            }
        }.joinAll()

        assertEquals(durations.size, spans.size)
        val sorted = spans.sortedBy { it[0] }
        assertTrue("first call waits the floor on an empty store", sorted[0][0] >= 15 * sec)
        for (i in 1 until sorted.size) {
            val gap = sorted[i][0] - sorted[i - 1][1]
            assertTrue("gap $i was $gap ms", gap >= 15 * sec)
            assertTrue("blocks overlap", sorted[i][0] >= sorted[i - 1][1])
        }
    }

    @Test
    fun oebbKeepsSixtySecondsFromStartToStartUnderConcurrentCallers() = runTest {
        val clock = clock()
        val gate = Gates.build(MemGateStore(), clock).getValue(Gates.OEBB_HIM)
        val starts = Collections.synchronizedList(ArrayList<Long>())
        val durations = listOf(500L, 5_000L, 11_000L, 100L, 2_000L)
        durations.map { d ->
            launch {
                gate.call(longWait) {
                    starts += clock.elapsed()
                    delay(d)
                    Outcome.Ok(Unit)
                }
            }
        }.joinAll()

        val sorted = starts.sorted()
        assertEquals(durations.size, sorted.size)
        assertTrue(sorted[0] >= 60 * sec)
        for (i in 1 until sorted.size) {
            val gap = sorted[i] - sorted[i - 1]
            assertTrue("start-to-start gap $i was $gap ms", gap >= 60 * sec)
            // Start-based: the call's own duration is not added on top.
            assertTrue("gap $i drifted to $gap ms", gap < 60 * sec + 1_000)
        }
    }

    @Test
    fun callerThatCannotWaitLongEnoughIsSkippedWithoutSending() = runTest {
        val clock = clock()
        val gate = Gates.build(MemGateStore(), clock).getValue(Gates.WL)
        var ran = false
        val r = gate.call(10 * sec) {
            ran = true
            Outcome.Ok(Unit)
        }
        assertFalse(ran)
        assertTrue(r.outcome is Outcome.Skipped)
        assertEquals(0L, r.startUp)
    }

    // --- restart in the middle of a call --------------------------------------------------------

    @Test
    fun newProcessDuringACallStaysClosedForTimeoutPlusGap() = runTest {
        for ((key, gap) in listOf(Gates.WL to 15 * sec, Gates.OEBB_HIM to 60 * sec)) {
            val clock = clock()
            val store = MemGateStore()
            val first = Gates.build(store, clock).getValue(key)
            val started = CompletableDeferred<Long>()
            val job = launch {
                first.call<Unit>(longWait) {
                    started.complete(clock.elapsed())
                    awaitCancellation()
                }
            }
            val firstStart = started.await()
            advanceTimeBy(3 * sec)

            // The process dies here; the next process builds its gates on the same store, same boot.
            val second = Gates.build(store, clock).getValue(key)
            val worstEnd = firstStart + Gate.CALL_TIMEOUT_MS
            assertTrue("$key reopened at ${second.nextAllowedUp}", second.nextAllowedUp >= worstEnd + gap)
            job.cancel()

            val r = second.call(longWait) { Outcome.Ok(Unit) }
            assertTrue(r.outcome is Outcome.Ok)
            assertTrue("$key second process sent at ${r.startUp}", r.startUp >= worstEnd + gap)
        }
    }

    @Test
    fun blockLongerThanTheHardTimeoutIsCutAndCountsAsNoAnswer() = runTest {
        val clock = clock()
        val gate = Gates.build(MemGateStore(), clock).getValue(Gates.WL)
        val r = gate.call(longWait) {
            delay(60 * sec)
            Outcome.Ok(Unit)
        }
        val failed = r.outcome as Outcome.Failed
        assertTrue(failed.timeout)
        assertEquals(Gate.CALL_TIMEOUT_MS, r.endUp - r.startUp)
        assertEquals(30 * sec, r.nextUp - r.endUp)
    }

    // --- cancellation ---------------------------------------------------------------------------

    @Test
    fun cancelledCallIsReportedAndKeepsTheGapFromItsEnd() = runTest {
        val clock = clock()
        val store = MemGateStore()
        val cancelled = ArrayList<Pair<String, Gated<Nothing>>>()
        val gate = Gates.build(store, clock) { key, call -> cancelled += key to call }.getValue(Gates.WL)

        val job = launch { gate.call(longWait) { delay(5 * sec); Outcome.Ok(Unit) } }
        advanceTimeBy(17 * sec) // the gate opens at 15 s (empty store), so this is 2 s into the block
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(1, cancelled.size)
        val (key, call) = cancelled.single()
        assertEquals(Gates.WL, key)
        assertEquals(Outcome.Cancelled, call.outcome)
        assertEquals(15 * sec, call.startUp)
        assertEquals(17 * sec, call.endUp)
        assertEquals(0, gate.failures)
        assertEquals(32 * sec, gate.nextAllowedUp)
        assertEquals(32 * sec, store.map.getValue(Gates.WL).nextElapsed)

        val next = gate.call(longWait) { Outcome.Ok(Unit) }
        assertEquals(32 * sec, next.startUp)
    }

    @Test
    fun cancelWhileWaitingForTheGateSendsNothingAndChangesNothing() = runTest {
        val clock = clock()
        val store = MemGateStore()
        val cancelled = ArrayList<String>()
        val gate = Gates.build(store, clock) { key, _ -> cancelled += key }.getValue(Gates.WL)
        val commits = store.commits
        var ran = false
        val job = launch { gate.call(longWait) { ran = true; Outcome.Ok(Unit) } }
        advanceTimeBy(5 * sec)
        job.cancel()
        job.join()

        assertFalse(ran)
        assertTrue(cancelled.isEmpty())
        assertEquals(15 * sec, gate.nextAllowedUp)
        assertEquals(commits, store.commits)
    }

    // --- backoff ladders ------------------------------------------------------------------------

    @Test
    fun wlLaddersAndResetOnSuccess() = runTest {
        val clock = clock()
        val gate = Gates.build(MemGateStore(), clock).getValue(Gates.WL)
        val noAnswer = Outcome.Failed("SocketTimeoutException", timeout = true)
        val refused = Outcome.Refused("http_403", 403)

        for ((i, pause) in listOf(30 * sec, 60 * sec, 2 * min, 2 * min).withIndex()) {
            val r = gate.once(clock, noAnswer)
            assertEquals("transport step ${i + 1}", pause, r.nextUp - r.endUp)
            assertEquals(i + 1, r.fails)
        }
        gate.once(clock, Outcome.Ok(Unit)).let {
            assertEquals(0, it.fails)
            assertEquals(15 * sec, it.nextUp - it.endUp)
        }
        for ((i, pause) in listOf(5 * min, 10 * min, 15 * min, 15 * min).withIndex()) {
            val r = gate.once(clock, refused)
            assertEquals("refused step ${i + 1}", pause, r.nextUp - r.endUp)
        }
        gate.once(clock, Outcome.Ok(Unit)).let { assertEquals(15 * sec, it.nextUp - it.endUp) }
        gate.once(clock, refused).let { assertEquals("ladder restarts after success", 5 * min, it.nextUp - it.endUp) }
    }

    @Test
    fun oebbLaddersAndResetOnSuccess() = runTest {
        val clock = clock()
        val gate = Gates.build(MemGateStore(), clock).getValue(Gates.OEBB_HIM)
        val noAnswer = Outcome.Failed("ConnectException")
        val refused = Outcome.Refused("err_AUTH")

        for ((i, pause) in listOf(1 * min, 2 * min, 2 * min).withIndex()) {
            val r = gate.once(clock, noAnswer)
            assertEquals("transport step ${i + 1}", pause, r.nextUp - r.endUp)
        }
        gate.once(clock, Outcome.Ok(Unit), durMs = 2 * sec).let {
            assertEquals(0, it.fails)
            assertEquals("success is start-based", 60 * sec, it.nextUp - it.startUp)
        }
        for ((i, pause) in listOf(2 * min, 4 * min, 8 * min, 15 * min, 15 * min).withIndex()) {
            val r = gate.once(clock, refused)
            assertEquals("refused step ${i + 1}", pause, r.nextUp - r.endUp)
        }
        gate.once(clock, Outcome.Ok(Unit))
        gate.once(clock, refused).let { assertEquals(2 * min, it.nextUp - it.endUp) }
    }

    @Test
    fun ladderPositionSurvivesARestart() = runTest {
        val clock = clock()
        val store = MemGateStore()
        val refused = Outcome.Refused("mc_316")
        val first = Gates.build(store, clock).getValue(Gates.WL)
        first.once(clock, refused)
        first.once(clock, refused)

        val second = Gates.build(store, clock).getValue(Gates.WL)
        assertEquals(2, second.failures)
        val r = second.once(clock, refused)
        assertEquals(15 * min, r.nextUp - r.endUp)
    }

    @Test
    fun failingStoreSkipsTheCallInsteadOfSendingUnrecorded() = runTest {
        val clock = clock()
        val store = MemGateStore()
        val gate = Gates.build(store, clock).getValue(Gates.WL)
        store.failWrites = true
        var ran = false
        val r = gate.call(longWait) { ran = true; Outcome.Ok(Unit) }
        assertFalse(ran)
        assertEquals("store", (r.outcome as Outcome.Skipped).why)
    }

    // --- reboot ---------------------------------------------------------------------------------

    /**
     * A refused WL call leaves 5 min of pause. The phone reboots [rebootWallMs] of wall time later and
     * the new process starts 30 s after boot. Returns the remaining wait the new gate applies.
     */
    private fun TestScope.remainingAfterReboot(rebootWallMs: Long, newBoot: Int = 2, key: String = Gates.WL): Pair<Gate, Long> {
        val clock = clock()
        val store = MemGateStore()
        val gate = Gates.build(store, clock).getValue(key)
        var endWall = 0L
        val job = launch {
            gate.once(clock, Outcome.Refused("http_403"))
            endWall = clock.wall()
        }
        testScheduler.advanceUntilIdle()
        assertTrue(job.isCompleted)

        val now = testScheduler.currentTime
        val newElapsed = 30 * sec
        val after = FakeClock(
            { testScheduler.currentTime },
            elapsedOffset = newElapsed - now,
            wallBase = endWall + rebootWallMs - newElapsed,
            bootCount = newBoot,
        )
        assertEquals(newElapsed, after.elapsed())
        val rebuilt = Gates.build(store, after).getValue(key)
        return rebuilt to rebuilt.nextAllowedUp - after.elapsed()
    }

    @Test
    fun rebootKeepsTheRemainingWallClockWait() = runTest {
        val (gate, remaining) = remainingAfterReboot(rebootWallMs = 1 * min)
        assertEquals(4 * min, remaining)
        assertEquals(1, gate.failures)
    }

    @Test
    fun rebootWithUnknownBootCountUsesTheWallClockToo() = runTest {
        val (_, remaining) = remainingAfterReboot(rebootWallMs = 1 * min, newBoot = 0)
        assertEquals(4 * min, remaining)
    }

    @Test
    fun rebootAfterThePauseHasPassedStillWaitsTheGap() = runTest {
        val (_, remaining) = remainingAfterReboot(rebootWallMs = 20 * min)
        assertEquals(15 * sec, remaining)
    }

    @Test
    fun rebootWithTheWallClockSetBackIsCappedAtTheLadderTop() = runTest {
        val (_, remaining) = remainingAfterReboot(rebootWallMs = -24 * 60 * min)
        assertEquals(15 * min, remaining)
        val (_, oebbRemaining) = remainingAfterReboot(rebootWallMs = -24 * 60 * min, key = Gates.OEBB_HIM)
        assertEquals(15 * min, oebbRemaining)
    }
}
