package io.github.memes4phil.oeffispotti.departures.place

import io.github.memes4phil.oeffispotti.departures.Fix
import io.github.memes4phil.oeffispotti.ui.FakePositions
import io.github.memes4phil.oeffispotti.ui.HERE
import io.github.memes4phil.oeffispotti.ui.north
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** From permission, switch and positions to what the screen knows, on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class FinderTest {
    private val soon = Where.Searching(long = false)
    private val long = Where.Searching(long = true)

    /** Milliseconds since boot in these tests: far from zero, so that "a minute ago" exists. */
    private val TestScope.elapsed: Long get() = 1_000_000 + testScheduler.currentTime

    private fun TestScope.finder(p: Positions) = Finder(p) { elapsed }

    private fun TestScope.collect(p: Positions, last: Where? = null): List<Where> {
        val seen = ArrayList<Where>()
        backgroundScope.launch { finder(p).where(last).collect { seen += it } }
        runCurrent()
        return seen
    }

    @Test
    fun withoutThePrecisePermissionNothingIsRead() = runTest {
        var read = false
        val fixes = flow<Fix> { read = true; awaitCancellation() }
        assertEquals(listOf<Where>(Where.NoAccess), collect(FakePositions(Access.NONE, fixes = fixes)))
        assertEquals(listOf<Where>(Where.Approximate), collect(FakePositions(Access.APPROXIMATE, fixes = fixes)))
        advanceTimeBy(60_000)
        assertFalse(read)
    }

    @Test
    fun theLastKnownPositionAtOnceThenTheCurrentOne() = runTest {
        val seen = collect(
            FakePositions(fixes = flow {
                emit(Fix(HERE, 20f, ageMs = 45_000))
                delay(1_500)
                emit(Fix(north(80), 15f, ageMs = 0))
                awaitCancellation()
            }),
        )
        assertEquals(listOf(soon, Where.Known(HERE, 1_000_000 - 45_000, 20f)), seen)
        advanceTimeBy(1_501)
        assertEquals(Where.Known(north(80), 1_001_500, 15f), seen.last())
        // Once it is known it stays known: the sentence about waiting never comes.
        advanceTimeBy(60_000)
        assertEquals(3, seen.size)
    }

    @Test
    fun oldAndRoughPositionsAreNotUsed() = runTest {
        val seen = collect(
            FakePositions(fixes = flow {
                emit(Fix(HERE, 20f, ageMs = 60_001))
                emit(Fix(HERE, 800f, ageMs = 0))
                emit(Fix(HERE, Float.MAX_VALUE, ageMs = 0))
                awaitCancellation()
            }),
        )
        assertEquals(listOf<Where>(soon), seen)
        advanceTimeBy(Finder.PATIENCE_MS + 1)
        assertEquals(listOf(soon, long), seen)
        assertTrue(Finder.usable(Fix(HERE, 250f, 60_000)))
    }

    @Test
    fun switchedOffAndOnAgainWhileTheScreenIsOpen() = runTest {
        val p = FakePositions(fixes = flow { emit(Fix(HERE, 20f, 0)); awaitCancellation() })
        p.on.value = false
        val seen = collect(p)
        assertEquals(listOf<Where>(Where.SwitchedOff), seen)
        p.on.value = true
        runCurrent()
        assertEquals(listOf(Where.SwitchedOff, soon, Where.Known(HERE, 1_000_000, 20f)), seen)
        p.on.value = false
        runCurrent()
        assertEquals(Where.SwitchedOff, seen.last())
    }

    /** The screen is left, or location is switched off: the reading ends at once. */
    @Test
    fun nothingIsReadOnceTheScreenIsLeft() = runTest {
        var open = 0
        val p = FakePositions(fixes = callbackFlow { open++; awaitClose { open-- } })
        val job = launch { finder(p).where().collect { } }
        runCurrent()
        assertEquals(1, open)
        p.on.value = false
        runCurrent()
        assertEquals(0, open)
        p.on.value = true
        runCurrent()
        assertEquals(1, open)
        job.cancel()
        runCurrent()
        assertEquals(0, open)
    }

    @Test
    fun comingBackWithinAMinuteKeepsThePosition() = runTest {
        val p = FakePositions(fixes = flow { awaitCancellation() })
        val young = Where.Known(HERE, elapsed - 59_000)
        assertEquals(young, finder(p).begin(young))
        assertEquals(listOf<Where>(young), collect(p, young))
        advanceTimeBy(10_000)
        // Later it says where the user was, not where they are.
        assertEquals(soon, finder(p).begin(young))
        assertEquals(listOf<Where>(soon), collect(p, young))
    }

    /** What is true in the moment of the return decides, not what was true when the screen was left. */
    @Test
    fun theBeginningLooksAtThePermissionFirst() = runTest {
        val p = FakePositions(Access.PRECISE)
        assertEquals(soon, finder(p).begin(null))
        // Allowed just now: the search starts, so that no request goes out without the nearest stations.
        assertEquals(soon, finder(p).begin(Where.NoAccess))
        assertEquals(soon, finder(p).begin(Where.SwitchedOff))
        p.access = Access.NONE
        assertEquals(Where.NoAccess, finder(p).begin(Where.Known(HERE, elapsed)))
        p.access = Access.APPROXIMATE
        assertEquals(Where.Approximate, finder(p).begin(Where.Known(HERE, elapsed)))
    }

    /** A ride on the U-Bahn: the position at the first station is good, after that there are only rough ones. */
    @Test
    fun aRoughPositionFarAwayStartsTheSearchAgain() = runTest {
        val good = Fix(HERE, 20f, ageMs = 0)
        val next = MutableSharedFlow<Fix>()
        val seen = collect(FakePositions(fixes = flow { emit(good); emitAll(next) }))
        val first = Where.Known(HERE, 1_000_000, 20f)
        assertEquals(listOf(soon, first), seen)
        suspend fun fix(metres: Int, accuracyM: Float, ageMs: Long = 0) {
            next.emit(Fix(north(metres), accuracyM, ageMs))
            runCurrent()
        }
        advanceTimeBy(120_000)
        // Rough, and the old position lies within it: nothing is known that would be better.
        fix(900, 800f)
        fix(1_050, 800f)
        assertEquals("1,050 m is its accuracy and 250 m", first, seen.last())
        // Too old to say anything about now.
        fix(5_000, 800f, ageMs = 61_000)
        assertEquals(2, seen.size)
        fix(1_100, 800f)
        assertEquals(listOf(soon, first, soon), seen)
        // From here on as at the beginning: the sentence after a while, and only a good position ends the search.
        advanceTimeBy(Finder.PATIENCE_MS + 1)
        fix(2_000, 900f)
        assertEquals(listOf(soon, first, soon, long), seen)
        fix(2_000, 30f)
        assertEquals(Where.Known(north(2_000), elapsed, 30f), seen.last())
        assertEquals(5, seen.size)
    }

    /** Standing still for a quarter of an hour: Android sends nothing, and the position stays. */
    @Test
    fun aPositionDoesNotExpireWhileTheScreenIsOpen() = runTest {
        val seen = collect(FakePositions(fixes = flow { emit(Fix(HERE, 20f, 0)); awaitCancellation() }))
        advanceTimeBy(900_000)
        assertEquals(listOf(soon, Where.Known(HERE, 1_000_000, 20f)), seen)
    }

    @Test
    fun anOlderPositionDoesNotReplaceANewerOne() = runTest {
        val young = Where.Known(HERE, elapsed - 10_000, 15f)
        val fixes = flow { emit(Fix(north(400), 20f, ageMs = 40_000)); emit(Fix(north(5_000), 900f, ageMs = 40_000)); awaitCancellation() }
        assertEquals(listOf<Where>(young), collect(FakePositions(fixes = fixes), young))
    }

    @Test
    fun aPhoneWithoutAnyPositionSaysSoAfterAWhile() = runTest {
        val seen = collect(FakePositions())
        advanceTimeBy(Finder.PATIENCE_MS + 1)
        assertEquals(listOf(soon, long), seen)
    }

    @Test
    fun refusals() {
        // First question, "no": Android would explain next time.
        assertEquals(Refusal.ONCE, Refusal.of(before = false, after = true, tookMs = 3_000))
        // Second "no": never again.
        assertEquals(Refusal.FOR_GOOD, Refusal.of(before = true, after = false, tookMs = 3_000))
        // Blocked in an earlier run: no dialog appears, the answer is there at once.
        assertEquals(Refusal.FOR_GOOD, Refusal.of(before = false, after = false, tookMs = 120))
        // The dialog was closed without an answer.
        assertEquals(Refusal.ONCE, Refusal.of(before = false, after = false, tookMs = 2_000))
        assertEquals(Refusal.ONCE, Refusal.of(before = true, after = true, tookMs = 2_000))
    }
}
