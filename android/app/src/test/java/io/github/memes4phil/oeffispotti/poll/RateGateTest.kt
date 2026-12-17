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

    // --- two services behind one gate -----------------------------------------------------------

    @Test
    fun theSuccessOfOneServiceKeepsTheLadderOfTheOther() = runTest {
        val clock = clock()
        val gates = Gates.build(MemGateStore(), clock)
        val list = gates.getValue(Gates.WL)
        val departures = gates.getValue(Gates.WL_DEPARTURES)
        val refused = Outcome.Refused("http_403", 403)
        for (pause in listOf(5 * min, 10 * min, 15 * min, 15 * min)) {
            assertEquals(pause, list.once(clock, refused).let { it.nextUp - it.endUp })
            departures.once(clock, Outcome.Ok(Unit)).let {
                assertEquals(0, it.fails)
                assertEquals(15 * sec, it.nextUp - it.endUp)
            }
        }
        // Silence of the other service has steps of its own.
        assertEquals(30 * sec, departures.once(clock, Outcome.Failed("ConnectException")).let { it.nextUp - it.endUp })
        // Its own success is what resets it.
        list.once(clock, Outcome.Ok(Unit))
        assertEquals(5 * min, list.once(clock, refused).let { it.nextUp - it.endUp })
    }

    @Test
    fun refusalsOfBothCountTogether() = runTest {
        val clock = clock()
        val gates = Gates.build(MemGateStore(), clock)
        val refused = Outcome.Refused("http_403", 403)
        // Everything is refused: the pauses grow as fast as for a single service.
        val pauses = listOf(Gates.WL_DEPARTURES, Gates.WL, Gates.WL_DEPARTURES, Gates.WL).map { key ->
            gates.getValue(key).once(clock, refused).let { it.nextUp - it.endUp }
        }
        assertEquals(listOf(5 * min, 10 * min, 15 * min, 15 * min), pauses)
    }

    @Test
    fun theyShareTheSpacingAndThePauses() = runTest {
        val clock = clock()
        val gates = Gates.build(MemGateStore(), clock)
        val spans = Collections.synchronizedList(ArrayList<LongArray>())
        List(10) { i ->
            launch {
                gates.getValue(if (i % 2 == 0) Gates.WL else Gates.WL_DEPARTURES).call(longWait) {
                    val s = clock.elapsed()
                    delay(700L * i)
                    spans += longArrayOf(s, clock.elapsed())
                    Outcome.Ok(Unit)
                }
            }
        }.joinAll()
        spans.sortBy { it[0] }
        for ((a, b) in spans.zipWithNext()) assertTrue("${b[0] - a[1]} ms", b[0] - a[1] >= 15 * sec)

        gates.getValue(Gates.WL).once(clock, Outcome.Refused("http_403"))
        var ran = false
        val r = gates.getValue(Gates.WL_DEPARTURES).call(20 * sec) { ran = true; Outcome.Ok(Unit) }
        assertFalse(ran)
        assertEquals(5 * min, (r.outcome as Outcome.Skipped).waitMs)
    }

    @Test
    fun theLadderOfAServiceSurvivesARestart() = runTest {
        val clock = clock()
        val store = MemGateStore()
        val refused = Outcome.Refused("http_403")
        val first = Gates.build(store, clock)
        repeat(2) {
            first.getValue(Gates.WL).once(clock, refused)
            first.getValue(Gates.WL_DEPARTURES).once(clock, Outcome.Ok(Unit))
        }
        val second = Gates.build(store, clock)
        assertEquals(2, second.getValue(Gates.WL).failures)
        assertEquals(0, second.getValue(Gates.WL_DEPARTURES).failures)
        assertEquals(15 * min, second.getValue(Gates.WL).once(clock, refused).let { it.nextUp - it.endUp })
    }

    @Test
    fun aStampWithoutServicesCountsForBoth() = runTest {
        val clock = clock()
        for (key in listOf(Gates.WL, Gates.WL_DEPARTURES)) {
            val store = MemGateStore()
            val now = clock.elapsed()
            store.map[Gates.WL] = GateStamp(1, now + 7 * min, clock.wall() + 7 * min, fails = 2)
            val gate = Gates.build(store, clock).getValue(key)
            assertEquals(now + 7 * min, gate.nextAllowedUp)
            assertEquals(15 * min, gate.once(clock, Outcome.Refused("http_403")).let { it.nextUp - it.endUp })
        }
    }

    @Test
    fun theGateKnowsWhenEachServiceWasAskedLast() = runTest {
        val clock = clock()
        val gates = Gates.build(MemGateStore(), clock)
        val list = gates.getValue(Gates.WL)
        val departures = gates.getValue(Gates.WL_DEPARTURES)
        assertEquals(null, list.lastStartUp)
        list.once(clock, Outcome.Failed("ConnectException"))
        val asked = list.lastStartUp
        assertEquals(15 * sec, asked)
        assertEquals(null, list.lastOkUp)
        departures.once(clock, Outcome.Ok(Unit))
        assertEquals(asked, list.lastStartUp)
        assertEquals(clock.elapsed(), list.lastOkUp)
        // Cut off half way: that was no poll.
        val job = launch { list.call<Unit>(longWait) { awaitCancellation() } }
        advanceTimeBy(20 * sec)
        assertTrue(list.lastStartUp!! > asked!!)
        job.cancel()
        job.join()
        assertEquals(asked, list.lastStartUp)
    }

    // --- a slow disk ----------------------------------------------------------------------------

    /** The first write takes 400 ms, the others 5 ms: the requests themselves keep their distance all the same. */
    @Test
    fun aSlowDiskDoesNotBringTwoCallsCloser() = runTest {
        for ((key, gap) in listOf(Gates.OEBB_HIM to 60 * sec, Gates.OEBB_BOARD to 60 * sec, Gates.OEBB_GEO to 60 * sec, Gates.WL to 15 * sec)) {
            val clock = clock()
            val writes = ArrayDeque(listOf(400L))
            val mem = MemGateStore()
            mem.map[key] = GateStamp(1, 0, 0, 0)
            val gate = Gates.build(
                object : GateStore by mem {
                    override fun commit(key: String, stamp: GateStamp): Boolean {
                        clock.elapsedOffset += writes.removeFirstOrNull() ?: 5
                        return mem.commit(key, stamp)
                    }
                },
                clock,
            ).getValue(key)
            val calls = ArrayList<LongArray>()
            repeat(3) {
                writes.clear()
                if (it == 0) writes += 400L
                gate.call(longWait) {
                    val s = clock.elapsed()
                    delay(300)
                    calls += longArrayOf(s, clock.elapsed())
                    Outcome.Ok(Unit)
                }
            }
            for ((a, b) in calls.zipWithNext()) {
                val distance = b[0] - if (key == Gates.WL) a[1] else a[0]
                assertTrue("$key: only $distance ms", distance >= gap)
            }
        }
    }

    /** The stamp on the disk was made before the write: the call must end by the time that stamp assumes. */
    @Test
    fun aSlowWriteShortensTheCallAndNotThePause() = runTest {
        val clock = clock()
        val mem = MemGateStore()
        mem.map[Gates.WL] = GateStamp(1, 0, 0, 0)
        var slow = 3 * sec
        val store = object : GateStore by mem {
            override fun commit(key: String, stamp: GateStamp): Boolean {
                if (key == Gates.WL) {
                    clock.elapsedOffset += slow
                    slow = 0
                }
                return mem.commit(key, stamp)
            }
        }
        val job = launch { Gates.build(store, clock).getValue(Gates.WL).call<Unit>(0) { awaitCancellation() } }
        advanceTimeBy(1)
        val stamp = mem.map.getValue(Gates.WL).nextElapsed
        advanceTimeBy(60 * sec)
        assertTrue(job.isCompleted)
        // Cut off at 12 s and not at 15 s; a process that died meanwhile would have waited until 27 s.
        assertEquals(12 * sec + 15 * sec, stamp)
        assertEquals(12 * sec + 30 * sec, mem.map.getValue(Gates.WL).nextElapsed)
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
