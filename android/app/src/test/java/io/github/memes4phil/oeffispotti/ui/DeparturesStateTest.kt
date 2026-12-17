package io.github.memes4phil.oeffispotti.ui

import androidx.compose.runtime.snapshots.Snapshot
import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.departures.place.Access
import io.github.memes4phil.oeffispotti.departures.place.Finder
import io.github.memes4phil.oeffispotti.departures.place.Where
import io.github.memes4phil.oeffispotti.ui.model.Star
import io.github.memes4phil.oeffispotti.ui.model.StationPlan
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is asked for and when: the limits allow one request every 15 s, so the first one must be the right one. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeparturesStateTest {
    private val near = (1..3).map { stop(it, it * 100) }
    private val index = FakeIndex(near)
    private val home = star(stop(9, 1_500), "U6", "Siebenhirten")
    private val known = Where.Known(HERE, 0)
    private val notYet = DeparturesState.NOT_YET

    private fun state(where: Where?, plan: StationPlan?) = DeparturesState(Access.PRECISE).also { it.where = where; it.plan = plan }

    private fun plan(located: Boolean, vararg stars: Star, loaded: Boolean = true) = StationPlan.of(index.takeIf { loaded }, HERE.takeIf { located }, stars.toList(), null)

    /** Everything this state says from now on; the changes of [then] are made one after the other. */
    private fun TestScope.said(state: DeparturesState, vararg then: DeparturesState.() -> Unit): List<TimesRequest?> {
        val out = ArrayList<TimesRequest?>()
        backgroundScope.launch { state.requests().collect { out += it } }
        runCurrent()
        for (change in then) {
            state.change()
            Snapshot.sendApplyNotifications()
            runCurrent()
        }
        return out
    }

    private val all = TimesRequest(listOf(1, 2, 3, 9), null)
    private val starred = TimesRequest(listOf(9), null)

    /** The app opens: position after a moment, then the station list, then the plan. One real request, the right one. */
    @Test
    fun theSlotIsKeptUntilThePlanWithThePositionIsMade() = runTest {
        assertEquals(TimesRequest(emptyList(), null), notYet)
        val said = said(
            state(null, plan(false, home)),
            { where = Where.Searching(long = false) }, { where = known }, { plan = plan(true, home, loaded = false) }, { plan = plan(true, home) },
        )
        assertEquals(listOf(notYet, all), said)
    }

    @Test
    fun afterThreeSecondsTheStarredStationsAreAskedFor() = runTest {
        val long = Where.Searching(long = true)
        // The position that comes later replaces them in one step, without a gap that would cancel the running request.
        val said = said(state(Where.Searching(long = false), plan(false, home)), { where = long }, { where = known }, { plan = plan(true, home) })
        assertEquals(listOf(notYet, starred, all), said)
        // Nothing starred: the position may still come while the slot is kept.
        assertEquals(setOf<TimesRequest?>(notYet), said(state(long, plan(false))).toSet())
        assertTrue(Finder.PATIENCE_MS < DepartureTimes.FIRST_WAIT_MS)
    }

    @Test
    fun withoutAPositionTheStarredOnesOrNothing() = runTest {
        for (where in listOf(Where.NoAccess, Where.Approximate, Where.SwitchedOff)) {
            assertEquals(listOf<TimesRequest?>(starred), said(state(where, plan(false, home))))
            assertEquals(listOf<TimesRequest?>(null), said(state(where, plan(false))))
        }
        // Switched off while the screen is open: from all to the starred ones.
        assertEquals(listOf<TimesRequest?>(all, starred), said(state(known, plan(true, home)), { where = Where.SwitchedOff }, { plan = plan(false, home) }))
        assertEquals(listOf<TimesRequest?>(null), said(state(known, StationPlan.of(FakeIndex(emptyList()), HERE, emptyList(), null))))
    }

    @Test
    fun theSameStationsInAnotherOrderAreOneRequest() = runTest {
        val times = FakeTimes()
        val requests = MutableStateFlow<TimesRequest?>(notYet)
        val job = launch { times.follow(requests) }
        runCurrent()
        assertEquals(listOf<Any>(notYet), times.calls)
        val train = TrainStation("Hauptbahnhof", north(500))
        val sent = listOf(
            TimesRequest(listOf(1, 2, 3), null), TimesRequest(listOf(2, 1, 3), null), TimesRequest(listOf(3, 2, 1), null),
            TimesRequest(listOf(1, 2, 4), null), TimesRequest(listOf(1, 2, 4), train), TimesRequest(listOf(4, 2, 1), train),
        )
        for (r in sent) {
            requests.value = r
            runCurrent()
        }
        assertEquals(listOf(notYet, sent[0], sent[3], sent[4]), times.calls)
        // Nothing to ask for any more, then the screen is left.
        requests.value = null
        runCurrent()
        assertEquals("stop", times.calls.last())
        requests.value = sent[0]
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(listOf(sent[0], "stop"), times.calls.takeLast(2))
        requests.value = sent[3]
        runCurrent()
        assertEquals("nothing after the screen is gone", "stop", times.calls.last())
    }

    /** It survives another tab and a look at another app, but not the night. */
    @Test
    fun theSearchedStationIsForgottenWhenTheAppWasLeftForLong() {
        val state = state(null, null)
        state.picked = 60201040
        state.returned(1_000)
        state.left(10_000)
        state.returned(10_000 + DeparturesState.PICKED_KEPT_MS)
        assertEquals(60201040, state.picked)
        // The time away counts, not the time since the first leaving.
        state.returned(90_000_000)
        assertEquals(60201040, state.picked)
        state.left(90_000_000)
        state.returned(90_000_001 + DeparturesState.PICKED_KEPT_MS)
        assertNull(state.picked)
        // Nothing of it is written down: a new start knows no station.
        assertNull(DeparturesState(Access.PRECISE).picked)
    }

    /** Two activities overlap for a moment: the old one stops when the new one is already asking. */
    @Test
    fun anOldActivityDoesNotStopTheDeparturesOfANewOne() {
        val times = FakeTimes()
        val front = AtomicReference<Any?>()
        val old = OwnTimes(times, front)
        val new = OwnTimes(times, front)
        old.watch(all)
        new.watch(notYet)
        old.stop()
        assertEquals(listOf<Any>(all, notYet), times.calls)
        new.watch(starred)
        new.stop()
        assertEquals(listOf(all, notYet, starred, "stop"), times.calls)
        // Nobody took over: then its own stop counts, as often as it comes.
        old.watch(all)
        old.stop()
        old.stop()
        assertEquals(listOf(all, "stop", "stop"), times.calls.takeLast(3))
        // A new one that never asks, because it opened on another tab, changes nothing.
        OwnTimes(times, front).stop()
        assertEquals(7, times.calls.size)
        assertEquals(times.times, new.times)
    }

    @Test
    fun departuresAreTheFirstTabAndTheStartScreen() {
        assertEquals(listOf(Tab.DEPARTURES, Tab.NOW, Tab.FEED, Tab.MORE), Tab.entries)
        assertEquals("Abfahrten", StringsXml.DE.strings["nav_departures"])
        assertEquals("Departures", StringsXml.EN.strings["nav_departures"])
    }
}
