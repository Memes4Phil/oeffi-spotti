package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.poll.FakeClock
import io.github.memes4phil.oeffispotti.poll.Gates
import io.github.memes4phil.oeffispotti.poll.MemGateStore
import io.github.memes4phil.oeffispotti.poll.Outcome
import io.github.memes4phil.oeffispotti.poll.PollLoop
import io.github.memes4phil.oeffispotti.poll.TickLoop
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the departures screen gets, and when, with the real gates, poller and loop on virtual time. */
class LiveTimesTest {
    private val home = FakeCity.HOME
    private val away = TimesRequest(listOf(60299003), null)
    private val nowhere = TimesRequest(emptyList(), null)
    private val train = TimesRequest(home.stops, FakeCity.STATION)

    // --- the start ------------------------------------------------------------------------------

    @Test
    fun departuresGoFirstWhenTheStationsArriveInTime() = runTest {
        val city = FakeCity(this)
        city.show()
        city.run(80)
        city.times.watch(nowhere)
        city.run(3_000)
        assertEquals("ÖBB waits for nobody", listOf(Ask.HIM to 0L), city.sent.map { it.ask to it.start })
        assertEquals(TimesState.LOADING, city.times.times.value.wl.state)
        city.times.watch(home)
        city.run(60_000)
        assertEquals(listOf(Ask.DEPARTURES, Ask.LIST, Ask.DEPARTURES, Ask.DEPARTURES), city.sent.filter { it.wl }.map { it.ask })
        assertEquals("at once", 3_080L, city.sent.first { it.wl }.start)
        assertEquals("as soon as the gate opens again", 3_080L + 300 + 15_000, city.starts(Ask.LIST).single())
        city.assertLimits()
    }

    @Test
    fun theListWaitsFiveSecondsForStationsAndNoLonger() = runTest {
        val city = FakeCity(this)
        city.show()
        city.run(80)
        city.times.watch(nowhere)
        city.run(8_000)
        assertEquals(listOf(80 + DepartureTimes.FIRST_WAIT_MS), city.starts(Ask.LIST))
        // The stations come after that: the departures leave as soon as the gate opens.
        city.times.watch(home)
        city.run(60_000)
        assertEquals(city.of(Ask.LIST).first().end + 15_000, city.starts(Ask.DEPARTURES).first())
        // Without any stations the list goes on once a minute.
        city.times.watch(nowhere)
        city.run(10 * 60_000)
        assertTrue(city.of(Ask.LIST).size in 11..12)
        city.assertLimits()
    }

    @Test
    fun onTheVeryFirstUseOnlyWienerLinienWaits() = runTest {
        val city = FakeCity(this, asked = false)
        city.open(train)
        city.run(30_000)
        // The gate without a stored time stays closed for 15 s, as before; the trains were never asked by anybody.
        assertEquals(15_000L, city.starts(Ask.DEPARTURES).first())
        assertEquals(listOf(0L), city.starts(Ask.NUMBER))
        assertEquals(listOf(300L), city.starts(Ask.BOARD))
        assertEquals(1, city.times.times.value.trains.size)
    }

    @Test
    fun afterARestartOfThePhoneTheTrainsKeepTheirFloor() = runTest {
        val store = MemGateStore()
        val before = Gates.build(store, FakeClock({ testScheduler.currentTime }))
        before.getValue(Gates.OEBB_BOARD).call(0) { Outcome.Ok(Unit) }.also { assertTrue(it.outcome is Outcome.Ok) }
        val after = Gates.build(store, FakeClock({ testScheduler.currentTime }, bootCount = 2))
        assertEquals(60_000L, after.getValue(Gates.OEBB_BOARD).nextAllowedUp)
        assertEquals("never asked", 0L, after.getValue(Gates.OEBB_GEO).nextAllowedUp)
    }

    /** Every way of opening the app: what comes when, from the first moment on. */
    @Test
    fun openingBringsDeparturesAndOebbAtOnceAndTheListAsSoonAsTheGateOpens() = runTest {
        val city = FakeCity(this)
        repeat(5) { i ->
            val opened = city.now
            val before = city.sent.size
            city.open(train)
            city.run(19_000)
            val first = city.sent.drop(before).groupBy { it.ask }.mapValues { (_, calls) -> calls.first().let { it.end - opened } }
            if (i == 0) println("from opening to the answer: departures ${first[Ask.DEPARTURES]} ms, HimSearch ${first[Ask.HIM]} ms, list ${first[Ask.LIST]} ms")
            assertEquals(mapOf(Ask.DEPARTURES to 300L, Ask.HIM to 300L, Ask.LIST to 15_600L), first.filterKeys { it <= Ask.HIM })
            city.times.stop()
            city.hide()
            city.run(5 * 60_000)
        }
        city.assertLimits()
    }

    /** A commute: the app is opened for a few seconds every five minutes, for two hours. */
    @Test
    fun shortLooksRefreshTheDisruptionsToo() = runTest {
        for (look in listOf(10, 15, 16, 19, 30)) {
            val city = FakeCity(this)
            val from = city.now
            repeat(24) {
                city.open(train)
                city.run(look * 1_000L)
                city.times.stop()
                city.hide()
                city.run((300 - look) * 1_000L)
            }
            val count = Ask.entries.associateWith { city.of(it).size }
            println("24 looks of $look s in two hours: $count")
            assertEquals("HimSearch in every look", 24, count[Ask.HIM])
            // The gate opens 15.3 s after the look began: a shorter one ends before the list can go.
            assertEquals("list", if (look > 15) 24 else 0, count[Ask.LIST])
            assertEquals(24, city.of(Ask.DEPARTURES).count { (it.start - from) % 300_000 == 0L })
            city.assertLimits()
        }
    }

    @Test
    fun movingOnToAnotherTabWaitsForTheGateAndNoLonger() = runTest {
        for (after in listOf(0L, 200L, 1_000L, 3_000L, 10_000L, 15_200L)) {
            val city = FakeCity(this)
            val opened = city.now
            city.open()
            city.run(after)
            city.times.stop()
            city.run(60_000)
            val departures = city.of(Ask.DEPARTURES)
            val gate = departures.singleOrNull()?.let { it.end + 15_000 } ?: opened
            assertEquals("after $after ms", gate, city.starts(Ask.LIST).first())
            assertEquals("after $after ms", opened, city.starts(Ask.HIM).first())
            city.hide()
            city.run(60_000)
            city.assertLimits()
        }
    }

    /** Somebody comes back with a new station while the other tab waits for the gate: the departures still go first. */
    @Test
    fun comingBackBeforeTheListHasGonePutsTheDeparturesFirst() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(3_000)
        city.times.stop()
        city.run(5_000)
        city.times.watch(away)
        city.run(30_000)
        assertEquals(listOf(Ask.DEPARTURES to 0L, Ask.DEPARTURES to 15_300L, Ask.LIST to 30_600L), city.sent.filter { it.wl }.map { it.ask to it.start })
    }

    /** The screen goes and comes back at once, still without a position: the list must not slip in between. */
    @Test
    fun aRotationDoesNotLetTheListGoFirst() = runTest {
        for (gone in listOf(1L, 50L, 320L)) {
            val city = FakeCity(this)
            val opened = city.now
            city.show()
            city.times.watch(nowhere)
            city.run(1_000)
            city.times.stop()
            city.run(gone)
            city.times.watch(nowhere)
            city.run(2_000)
            city.times.watch(home)
            city.run(17_000)
            assertEquals("gone for $gone ms", opened + 3_000 + gone, city.sent.first { it.wl }.start)
            assertEquals("gone for $gone ms", listOf(Ask.DEPARTURES, Ask.LIST), city.sent.filter { it.wl }.map { it.ask })
            city.times.stop()
            city.hide()
            city.run(60_000)
            city.assertLimits()
        }
    }

    /**
     * Polled by the worker, or before the app was hidden: a list that is not a minute old is not asked for again. It
     * goes in a slot, and that may lie up to half a slot before the full minute.
     */
    @Test
    fun aYoungListIsNotAskedForAgain() = runTest {
        val city = FakeCity(this)
        city.poller.pollOnce(10_000) // the worker
        repeat(8) { i ->
            city.run(5_000L * i)
            city.open()
            city.run(90_000)
            city.times.stop()
            city.hide()
        }
        val gaps = city.starts(Ask.LIST).zipWithNext { a, b -> b - a }
        assertTrue("$gaps", gaps.size >= 8 && gaps.all { it >= 50_000 })
        // And in every look of 90 s it had its turn.
        assertTrue("$gaps", gaps.all { it <= 100_000 })
        city.assertLimits()
    }

    // --- nobody watches -------------------------------------------------------------------------

    /** The loop as it was before the departures: every 30 s one poll that waits at most 20 s for a gate. */
    private fun before(ms: Long): List<Pair<Ask, Long>> {
        var out = emptyList<Pair<Ask, Long>>()
        runTest {
            val old = FakeCity(this)
            old.loop.cancel()
            old.holders.value = setOf("watch")
            backgroundScope.launch { TickLoop(old.clock, 30_000) { old.poller.pollOnce(20_000) }.run() }
            old.run(ms)
            out = old.sent.map { it.ask to it.start }
        }
        assertTrue(out.size > 100)
        return out
    }

    @Test
    fun theWatchServicePollsExactlyAsBefore() = runTest {
        val city = FakeCity(this)
        city.holders.value = setOf("watch")
        // A screen that forgot to say goodbye changes nothing while the app is not visible.
        city.times.watch(train)
        city.run(45 * 60_000)
        assertEquals(before(45 * 60_000), city.sent.map { it.ask to it.start })
        city.assertLimits()
    }

    @Test
    fun anotherScreenPollsAsBeforeHalfASecondLater() = runTest {
        val city = FakeCity(this)
        city.show()
        city.run(45 * 60_000 + PollLoop.OPENING_MS)
        assertEquals(before(45 * 60_000).filter { it.first == Ask.LIST }.map { (_, at) -> at + 500 }, city.starts(Ask.LIST))
        // ÖBB has a gate of its own and waits neither for the half second nor for Wiener Linien.
        assertEquals(List(46) { it * 60_000L }, city.starts(Ask.HIM))
        assertEquals(emptyList<Sent>(), city.of(Ask.DEPARTURES, Ask.BOARD, Ask.NUMBER))
        city.assertLimits()
    }

    @Test
    fun theWorkerAsksForTheListOnly() = runTest {
        val city = FakeCity(this)
        city.run(60_000)
        assertEquals("the loop does nothing without a holder", emptyList<Sent>(), city.sent)
        repeat(3) {
            city.poller.pollOnce(maxGateWaitMs = 10_000)
            city.run(15 * 60_000)
        }
        assertEquals(List(3) { listOf(Ask.LIST, Ask.HIM) }.flatten(), city.sent.map { it.ask })
    }

    @Test
    fun leavingForTheListKeepsItsRhythm() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(25_000) // departures at 0, list at 15.3 s
        city.times.stop()
        city.run(100_000)
        assertEquals(listOf(15_300L, 45_300L, 75_300L, 105_300L), city.starts(Ask.LIST))
        assertEquals(1, city.of(Ask.DEPARTURES).size)
        city.assertLimits()
    }

    // --- moving and searching -------------------------------------------------------------------

    @Test
    fun aNewStationIsAnsweredAsSoonAsTheGateOpens() = runTest {
        val city = FakeCity(this)
        city.open()
        var worst = 0L
        repeat(60) { i ->
            city.run(47_000L + 1_371L * i % 60_000)
            val asked = city.now
            val gate = city.store.map.getValue("wl").nextElapsed
            city.times.watch(TimesRequest(listOf(60290000 + i), null))
            city.run(20_000)
            val call = city.of(Ask.DEPARTURES).first { it.start >= asked }
            assertTrue("$call, asked at $asked, gate open at $gate", call.start <= maxOf(asked, gate))
            worst = maxOf(worst, call.end - asked)
        }
        println("a new station after a while at rest: answered after at most $worst ms")
        city.assertLimits()
    }

    @Test
    fun aSearchGoesThroughWhileTheListIsDue() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(2_000)
        city.times.watch(away)
        city.run(18_000)
        // The list had its turn at 20 s; whoever waits goes before it, once.
        assertEquals(listOf(Ask.DEPARTURES to 0L, Ask.DEPARTURES to 15_300L), city.sent.filter { it.wl }.map { it.ask to it.start })
        city.times.watch(home)
        city.run(30_000)
        assertEquals(listOf(Ask.LIST to 30_600L, Ask.DEPARTURES to 45_900L), city.sent.filter { it.wl }.drop(2).map { it.ask to it.start })
    }

    @Test
    fun stationsThatAreKnownAlreadyAreNotAskedAgain() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(1_000)
        repeat(10) {
            city.times.watch(TimesRequest(home.stops.reversed(), null))
            city.times.watch(TimesRequest(home.stops.take(1), null))
            city.run(1_000)
        }
        assertEquals(1, city.sent.count { it.wl })
    }

    /** The order is nearest first: it must show neither in the address nor in the time of a request. */
    @Test
    fun theOrderOfTheStationsLeavesNoTrace() = runTest {
        val stops = List(8) { 60290000 + it * 7 }
        val dice = Random(5)
        fun trace(order: () -> List<Int>): List<Pair<Long, String>> {
            val city = FakeCity(this)
            val from = city.now
            city.open(TimesRequest(order(), FakeCity.STATION))
            repeat(100) { i ->
                city.times.watch(TimesRequest(order(), FakeCity.STATION))
                if (i == 50) city.times.watch(TimesRequest(order().map { it + 1 }, FakeCity.STATION))
                city.run(1_000)
            }
            city.times.stop()
            city.hide()
            city.run(1)
            return city.sent.map { it.start - from to it.req.url }
        }
        val sorted = trace { stops }
        assertTrue(sorted.count { WlMonitor.URL in it.second } > 3)
        repeat(5) { assertEquals(sorted, trace { stops.shuffled(dice) }) }
        // Even too many stations do not tell which are the nearest.
        val many = List(12) { 60290000 + it }
        val one = trace { many }
        repeat(5) { assertEquals(one, trace { many.shuffled(dice) }) }
    }

    /** A screen made anew while the request is out, or somebody who walks there and back: no second request for the same. */
    @Test
    fun whatHasBeenAskedForIsNotAskedTwice() = runTest {
        val city = FakeCity(this).apply { takes = { 900 } }
        city.open()
        city.run(400)
        city.times.stop()
        city.run(20)
        city.times.watch(nowhere)
        city.times.watch(home)
        city.run(10_000)
        city.times.watch(away)
        city.run(2_000)
        city.times.watch(home)
        city.run(26_000)
        assertEquals(listOf(Ask.DEPARTURES, Ask.LIST), city.sent.filter { it.wl }.map { it.ask })
        city.run(3_000)
        assertEquals("the normal rhythm", listOf(0L, 40_000L), city.starts(Ask.DEPARTURES))
        city.assertLimits()
    }

    /** A call that came late, here after a pull to refresh, is not made up for by asking faster afterwards. */
    @Test
    fun afterALateSlotTheRhythmGoesOnFromThere() = runTest {
        val city = FakeCity(this)
        city.poller.pollOnce(0) // the list, just before
        city.open()
        city.run(100_000)
        val departures = city.starts(Ask.DEPARTURES)
        assertEquals(15_300L, departures.first())
        assertTrue("$departures", departures.zipWithNext { a, b -> b - a }.all { it >= 20_000 })
    }

    @Test
    fun oneAnswerOneAge() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(5_000)
        val first = city.times.times.value
        assertEquals(home.stops.toSet(), first.stops.keys)
        assertEquals(TimesState.FRESH, first.wl.state)
        val next = TimesRequest(listOf(home.stops[1], away.stops[0]), null)
        city.times.watch(next)
        // The old answer stays whole until the new one replaces it whole.
        assertEquals(first.stops, city.times.times.value.stops)
        assertEquals(first.wl.answeredAt, city.times.times.value.wl.answeredAt)
        city.run(12_000)
        assertEquals(next.stops.toSet(), city.times.times.value.stops.keys)
        assertTrue(city.times.times.value.wl.answeredAt!! > first.wl.answeredAt!!)
    }

    @Test
    fun atMostEightStationsInOneRequest() = runTest {
        val city = FakeCity(this)
        city.open(TimesRequest(List(12) { 60290000 + it % 10 }, null))
        city.run(1_000)
        assertEquals((60290000..60290007).toSet(), city.times.times.value.stops.keys)
    }

    @Test
    fun refreshAsksAsSoonAsTheGateOpensAndOnlyOnce() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(20_000) // departures at 0, list at 15.3
        repeat(50) { city.times.refresh(); city.run(50) }
        city.run(10_000)
        assertEquals(listOf(0L, 30_600L), city.starts(Ask.DEPARTURES))
        city.run(60_000)
        city.assertLimits()
    }

    // --- leaving --------------------------------------------------------------------------------

    @Test
    fun afterStopNothingIsAsked() = runTest {
        val city = FakeCity(this)
        city.open(train)
        city.run(10_000)
        city.times.watch(away) // waits for the gate
        city.run(1_000)
        city.times.stop()
        city.run(10 * 60_000)
        assertEquals(listOf(0L), city.starts(Ask.DEPARTURES))
        assertEquals(1, city.of(Ask.BOARD).size)
        assertNull(city.times.times.value.wl.nextAt)
        assertNull(city.times.times.value.train.nextAt)
        assertNotNull("the last times stay", city.times.times.value.stops[home.stops[0]])
        city.times.refresh()
        city.run(60_000)
        assertEquals(listOf(0L), city.starts(Ask.DEPARTURES))
        city.assertLimits()
    }

    @Test
    fun inTheBackgroundNothingIsSentAtAll() = runTest {
        val city = FakeCity(this)
        city.open(train)
        city.run(37_000)
        val before = city.sent.size
        city.hide() // the screen does not even say goodbye
        city.run(30 * 60_000)
        assertEquals(before, city.sent.size)
        city.show()
        city.run(1_000)
        assertEquals("back again: departures first", Ask.DEPARTURES, city.sent.drop(before).first { it.wl }.ask)
        assertEquals(city.now - 1_000, city.sent.drop(before).first { it.wl }.start)
        city.assertLimits()
    }

    @Test
    fun aRequestThatIsOutMayFinish() = runTest {
        val city = FakeCity(this).apply { takes = { 4_000 } }
        city.open()
        city.run(1_000)
        city.times.stop()
        city.hide()
        city.run(10_000)
        assertEquals(home.stops.toSet(), city.times.times.value.stops.keys)
        // Opened again within the same slot: the answer is there and nothing is asked twice.
        city.open()
        city.run(5_000)
        assertEquals(listOf(0L), city.starts(Ask.DEPARTURES))
        assertEquals(TimesState.FRESH, city.times.times.value.wl.state)
        city.assertLimits()
    }

    @Test
    fun openingAgainWithinSecondsShowsWhatIsKnown() = runTest {
        val city = FakeCity(this)
        city.open(train)
        repeat(5) {
            city.run(2_000)
            city.times.stop()
            city.hide()
            city.run(1_500)
            city.open(train)
            assertEquals(home.stops.toSet(), city.times.times.value.stops.keys)
            assertEquals(1, city.times.times.value.trains.size)
        }
        // The list had its turn in between, the departures were not asked twice.
        assertEquals(listOf(Ask.DEPARTURES, Ask.LIST), city.sent.filter { it.wl }.map { it.ask })
        assertEquals(1, city.of(Ask.BOARD).size)
        city.assertLimits()
    }

    @Test
    fun withoutNetworkNothingIsSentAndItGoesOnByItself() = runTest {
        val city = FakeCity(this).apply { online = false }
        city.open(train)
        city.run(5 * 60_000)
        assertEquals(emptyList<Sent>(), city.sent)
        val offline = city.times.times.value
        assertEquals(TimesState.NO_ANSWER to "offline", offline.wl.state to offline.wl.why)
        assertEquals(TimesState.NO_ANSWER to "offline", offline.train.state to offline.train.why)
        city.online = true
        val back = city.now
        city.run(3_000)
        val first = city.sent.first { it.wl }
        assertEquals(Ask.DEPARTURES, first.ask)
        assertTrue("only after ${first.start - back} ms", first.start - back <= 1_000)
        assertEquals(TimesState.FRESH, city.times.times.value.wl.state)
        assertNull(city.times.times.value.wl.why)
        city.assertLimits()
    }

    // --- refusals -------------------------------------------------------------------------------

    @Test
    fun aRefusalPausesBothAndTheLastTimesStay() = runTest {
        val city = FakeCity(this)
        city.open(train)
        city.run(39_000)
        val good = city.times.times.value
        city.reply = { if (it == Ask.DEPARTURES) FakeCity.FORBIDDEN else null }
        city.run(5_000)
        val refused = city.times.times.value
        assertEquals(TimesState.REFUSED to "http_403", refused.wl.state to refused.wl.why)
        assertEquals(good.stops, refused.stops)
        assertEquals(good.wl.answeredAt, refused.wl.answeredAt)
        assertEquals(city.clock.wallBase + 40_300 + 5 * 60_000, refused.wl.nextAt)

        city.reply = { null }
        city.run(5 * 60_000 - 5_000)
        assertEquals("a pause for the list too", 3, city.sent.count { it.wl })
        assertEquals("ÖBB goes on meanwhile", 6, city.of(Ask.HIM).size)
        assertEquals("the trains too", 6, city.of(Ask.BOARD).size)
        assertEquals(TimesState.FRESH, city.times.times.value.train.state)
        city.run(60_000)
        assertEquals(listOf(Ask.DEPARTURES, Ask.LIST), city.sent.filter { it.wl }.drop(3).take(2).map { it.ask })
        assertEquals(340_300L, city.sent.filter { it.wl }[3].start)
        assertEquals(TimesState.FRESH, city.times.times.value.wl.state)
        city.assertLimits()
    }

    @Test
    fun aRefusedListIsShownOnceTheTimesAreOld() = runTest {
        val city = FakeCity(this)
        city.reply = { if (it == Ask.LIST) FakeCity.FORBIDDEN else null }
        city.open()
        city.run(60_000) // the list is refused at 15.3 s
        assertEquals(TimesState.FRESH, city.times.times.value.wl.state)
        city.run(45_000)
        val paused = city.times.times.value.wl
        assertEquals(TimesState.REFUSED to "paused", paused.state to paused.why)
        assertEquals(city.clock.wallBase + 15_600 + 5 * 60_000, paused.nextAt)
        city.run(5 * 60_000)
        assertEquals(TimesState.FRESH, city.times.times.value.wl.state)
        assertEquals("departures first after the pause", Ask.DEPARTURES, city.sent.filter { it.wl }[2].ask)
        city.assertLimits()
    }

    /** One service is refused every time, the other answers: the pauses grow as if it were alone. */
    @Test
    fun theSuccessOfOneServiceDoesNotShortenThePausesOfTheOther() = runTest {
        for (who in listOf(Ask.LIST, Ask.DEPARTURES)) {
            val city = FakeCity(this)
            city.reply = { if (it == who) FakeCity.FORBIDDEN else null }
            city.open()
            city.run(3 * 60 * 60_000)
            val refused = city.of(who)
            val pauses = refused.map { call -> city.sent.filter { it.wl }.let { wl -> wl.getOrNull(wl.indexOf(call) + 1) }?.let { it.start - call.end } }
            println("$who refused every time: ${refused.size / 3.0} refused requests an hour, pauses ${pauses.take(5).map { it?.div(60_000) }} min")
            assertEquals(listOf(5L, 10L, 15L, 15L), pauses.take(4).map { it!! / 60_000 })
            assertTrue("${refused.size} refused in three hours", refused.size <= 14)
            assertTrue("the other one goes on", city.sent.any { it.wl && it.ask != who && it.start > refused[3].start })
            city.times.stop()
            city.hide()
            city.assertLimits()
        }
    }

    @Test
    fun thePausesGrowOnInTheNextProcess() = runTest {
        val store = MemGateStore()
        val first = FakeCity(this, store)
        first.reply = { if (it == Ask.LIST) FakeCity.FORBIDDEN else null }
        first.open()
        first.run(6 * 60_000) // refused, five minutes, departures, refused again
        assertEquals(2, first.of(Ask.LIST).size)
        first.times.stop()
        first.hide()
        first.run(20 * 60_000)
        first.loop.cancel()

        val next = FakeCity(this, store, asked = false)
        next.reply = first.reply
        next.open()
        next.run(16_000)
        assertEquals(1, next.of(Ask.LIST).size)
        assertEquals("the third refusal in a row", next.of(Ask.LIST).single().end + 15 * 60_000, next.store.map.getValue("wl").nextElapsed)
    }

    @Test
    fun noDataKeepsTheLastTimesAndTheRhythm() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(39_000)
        val good = city.times.times.value
        city.reply = { if (it == Ask.DEPARTURES) FakeCity.answer(200, """{"message":{"value":"x","messageCode":322}}""") else null }
        city.run(10 * 60_000)
        val night = city.times.times.value
        assertEquals(TimesState.NO_ANSWER to "mc_322", night.wl.state to night.wl.why)
        assertEquals("the last times stay, with their age", good.stops to good.wl.answeredAt, night.stops to night.wl.answeredAt)
        assertTrue(good.stops.values.all { it.isNotEmpty() })
        // No pause for anybody: departures, list, departures, as always.
        val wl = city.sent.filter { it.wl }
        assertEquals(wl.indices.map { if (it % 3 == 1) Ask.LIST else Ask.DEPARTURES }, wl.map { it.ask })
        assertTrue(wl.filter { it.ask == Ask.DEPARTURES }.zipWithNext { a, b -> b.start - a.start }.all { it == 20_000L || it == 40_000L })
        city.reply = { null }
        city.run(41_000)
        assertEquals(TimesState.FRESH, city.times.times.value.wl.state)
        assertNull(city.times.times.value.wl.why)
        city.assertLimits()
    }

    @Test
    fun noDataFromTheStartShowsNoStationAsEmpty() = runTest {
        val city = FakeCity(this)
        city.reply = { if (it == Ask.DEPARTURES) FakeCity.answer(200, """{"message":{"messageCode":322}}""") else null }
        city.open()
        city.run(5_000)
        val times = city.times.times.value
        assertEquals(emptyMap<Int, Any>(), times.stops)
        assertEquals(TimesState.NO_ANSWER to null, times.wl.state to times.wl.answeredAt)
        // Nothing to show yet, and still no hurry: it has been asked for.
        city.run(100_000)
        assertEquals(listOf(0L, 40_000L, 60_000L, 100_000L), city.starts(Ask.DEPARTURES))
        city.assertLimits()
    }

    @Test
    fun departuresThatAlwaysFailDoNotStarveTheList() = runTest {
        for (answer in listOf(FakeCity.FORBIDDEN, FakeCity.SILENCE)) {
            val city = FakeCity(this)
            val start = city.now
            city.reply = { if (it == Ask.DEPARTURES) answer else null }
            city.open()
            city.run(60 * 60_000)
            val lists = city.of(Ask.LIST).map { it.end }
            val worst = (listOf(start) + lists + city.now).zipWithNext { a, b -> b - a }.max()
            println("departures always ${answer.javaClass.simpleName}: ${lists.size} lists in an hour, at most ${worst / 1000} s apart")
            assertTrue("only ${lists.size} lists", lists.size >= 3)
            city.times.stop()
            city.hide()
            city.assertLimits()
        }
    }

    @Test
    fun openingAgainAfterFailuresStartsAfresh() = runTest {
        val city = FakeCity(this)
        city.reply = { if (it == Ask.DEPARTURES) FakeCity.SILENCE else null }
        city.open()
        city.run(50_000) // two attempts failed: the list would be next
        assertEquals(listOf(Ask.DEPARTURES, Ask.DEPARTURES), city.sent.filter { it.wl }.map { it.ask })
        city.hide()
        city.times.stop()
        city.run(5 * 60_000)
        city.reply = { null }
        city.open()
        city.run(5 * 60_000)
        val wl = city.sent.filter { it.wl }.drop(2)
        assertEquals(listOf(Ask.DEPARTURES, Ask.LIST, Ask.DEPARTURES), wl.take(3).map { it.ask })
        assertTrue(wl.filter { it.ask == Ask.LIST }.zipWithNext { a, b -> b.start - a.start }.all { it == 60_000L })
        city.assertLimits()
    }

    @Test
    fun silenceIsNoAnswerAndGoesOnAfterThirtySeconds() = runTest {
        val city = FakeCity(this)
        var left = 1
        city.reply = { if (it == Ask.DEPARTURES && left-- > 0) FakeCity.SILENCE else null }
        city.open()
        city.run(1_000)
        val wl = city.times.times.value.wl
        assertEquals(TimesState.NO_ANSWER to "SocketTimeoutException", wl.state to wl.why)
        assertNull(wl.answeredAt)
        city.run(60_000)
        assertEquals(listOf(Ask.DEPARTURES to 0L, Ask.DEPARTURES to 30_300L, Ask.LIST to 45_600L), city.sent.filter { it.wl }.take(3).map { it.ask to it.start })
        city.assertLimits()
    }

    @Test
    fun oldTimesAreCalledStale() = runTest {
        val city = FakeCity(this)
        city.open()
        city.run(1_000)
        city.hide()
        city.times.stop()
        city.run(2 * 60_000)
        city.online = false
        city.times.watch(home)
        assertEquals(TimesState.STALE, city.times.times.value.wl.state)
        assertEquals(home.stops.toSet(), city.times.times.value.stops.keys)
    }

    // --- trains ---------------------------------------------------------------------------------

    @Test
    fun aStationIsLookedUpOnceAndNeverAgain() = runTest {
        val numbers = MemNumbers()
        val city = FakeCity(this, numbers = numbers)
        city.open(train)
        city.run(10 * 60_000)
        assertEquals(listOf(0L), city.starts(Ask.NUMBER))
        assertEquals("the board follows at once, then every minute", List(10) { 300L + it * 60_000 }, city.starts(Ask.BOARD))
        assertTrue(city.of(Ask.BOARD).all { "A=1@L=${FakeCity.SECRET_NUMBER}@" in it.req.body!! })
        assertTrue("the station's own coordinates", """"x":16654321,"y":48123456""" in city.of(Ask.NUMBER).single().req.body!!)
        val times = city.times.times.value
        assertEquals(listOf("S45"), times.trains.map { it.line })
        assertEquals(FakeCity.STATION, times.trainStation)

        // The next process knows the number.
        city.hide()
        city.times.stop()
        val next = FakeCity(this, numbers = numbers)
        next.open(train)
        next.run(1_000)
        assertEquals(listOf(Ask.DEPARTURES, Ask.HIM, Ask.BOARD), next.sent.map { it.ask }.sorted())
        city.assertLimits()
    }

    @Test
    fun anotherStationWaitsForTheGatesAndShowsNoForeignTrains() = runTest {
        val city = FakeCity(this)
        val other = TrainStation("Anderer Bahnhof", GeoPoint(48.2, 16.3))
        city.open(train)
        city.run(10_000)
        city.times.watch(TimesRequest(home.stops, other))
        city.run(1_000)
        val waiting = city.times.times.value
        assertEquals(other, waiting.trainStation)
        assertTrue(waiting.trains.isEmpty())
        assertEquals(TimesState.LOADING, waiting.train.state)
        assertEquals(city.clock.wallBase + 60_000, waiting.train.nextAt)
        // Back again: the trains of a moment ago, with their own age.
        city.times.watch(train)
        assertEquals(1, city.times.times.value.trains.size)
        city.times.watch(TimesRequest(home.stops, other))
        city.run(60_000)
        assertEquals(listOf(0L, 60_000L), city.starts(Ask.NUMBER))
        assertEquals(listOf(300L, 60_300L), city.starts(Ask.BOARD))
        assertEquals(1, city.times.times.value.trains.size)
        city.times.watch(home)
        city.run(1_000)
        assertNull(city.times.times.value.trainStation)
        assertTrue(city.times.times.value.trains.isEmpty())
        city.assertLimits()
    }

    @Test
    fun aRefusalOfOebbConcernsTheTrainsOnly() = runTest {
        var undisturbed = emptyList<String>()
        for (refused in listOf(emptySet(), setOf(Ask.NUMBER), setOf(Ask.BOARD))) {
            val city = FakeCity(this)
            val start = city.now
            city.reply = { if (it in refused) FakeCity.answer(200, """{"err":"PARSE","errTxt":"x"}""") else null }
            city.open(train)
            city.run(10 * 60_000)
            val wl = city.sent.filter { it.wl }.map { "${it.ask} ${it.start - start}" }
            if (refused.isEmpty()) undisturbed = wl
            assertEquals(undisturbed, wl)
            val times = city.times.times.value
            assertEquals(TimesState.FRESH, times.wl.state)
            assertNull(times.wl.why)
            if (refused.isNotEmpty()) {
                assertEquals(TimesState.REFUSED to "err_PARSE", times.train.state to times.train.why)
                // Pauses of 2, 4 and 8 minutes.
                assertEquals(3, city.of(refused.single()).size)
                assertEquals(refused.single() == Ask.BOARD, city.of(Ask.BOARD).isNotEmpty())
            }
            assertEquals("the disruptions of ÖBB go on", 11, city.of(Ask.HIM).size)
            city.times.stop()
            city.hide()
            city.assertLimits()
        }
    }

    @Test
    fun aStationWithoutTrainsIsAskedOnce() = runTest {
        val city = FakeCity(this)
        city.reply = { if (it == Ask.NUMBER) FakeCity.answer(200, """{"err":"OK","svcResL":[{"err":"OK","res":{}}]}""") else null }
        city.open(train)
        city.run(10 * 60_000)
        assertEquals(1, city.of(Ask.NUMBER).size)
        assertEquals(0, city.of(Ask.BOARD).size)
        assertEquals(TimesState.REFUSED to "no_station", city.times.times.value.train.let { it.state to it.why })
        city.reply = { null }
        city.times.refresh()
        city.run(1_000)
        assertEquals(1, city.of(Ask.BOARD).size)
        city.assertLimits()
    }

    @Test
    fun theNumbersSurviveInTheirFileAndADamagedFileOnlyCostsALookup() {
        val dir = Files.createTempDirectory("numbers").toFile()
        try {
            val file = File(dir, "stations.json")
            assertNull(FileStationNumbers(file).load(FakeCity.STATION))
            FileStationNumbers(file).save(FakeCity.STATION, "1")
            FileStationNumbers(file).apply { save(TrainStation("B \"2\"", GeoPoint(1.0, 2.0)), "2") }
            // Name and number, and nothing else: no coordinates, no time, no second file.
            val stored = Json.parseToJsonElement(file.readText())
            assertEquals(JsonObject(mapOf(FakeCity.STATION.name to JsonPrimitive("1"), "B \"2\"" to JsonPrimitive("2"))), stored)
            assertEquals(listOf(file), dir.listFiles()!!.toList())
            assertEquals("1", FileStationNumbers(file).load(FakeCity.STATION))
            assertEquals("2", FileStationNumbers(file).load(TrainStation("B \"2\"", GeoPoint(1.0, 2.0))))
            file.writeText("{\"Beispiel")
            assertNull(FileStationNumbers(file).load(FakeCity.STATION))
            FileStationNumbers(File(dir, "missing/stations.json")).apply {
                save(FakeCity.STATION, "3")
                assertEquals("3", load(FakeCity.STATION))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- privacy --------------------------------------------------------------------------------

    @Test
    fun nothingPrivateReachesTheLogTheRecorderTheDatabaseOrTheGates() = runTest {
        val city = FakeCity(this)
        var n = 0
        // Good answers, refusals with a telling body, silence, requests cut off half way.
        city.takes = { if (n++ % 7 == 6) 20_000 else 500 }
        // The refused list has a body of its own: the recorder keeps the first one, and it knows no station.
        city.reply = { ask ->
            val own = ask != Ask.LIST && ask != Ask.HIM && ask != Ask.CONFIG
            if (n % 5 == 4) (if (own) FakeCity.FORBIDDEN else FakeCity.answer(403, "svcResL")) else if (n % 11 == 10) FakeCity.SILENCE else null
        }
        repeat(40) { i ->
            city.open(if (i % 2 == 0) train else away.copy(train = TrainStation("Anderer Bahnhof", GeoPoint(48.2, 16.3))))
            city.run(100_000)
            if (i % 3 == 0) city.times.stop()
            if (i % 5 == 0) city.hide()
            city.run(5_000)
        }
        val own = city.lines.filter { it.key == "oebb:StationBoard" || it.key == "oebb:LocGeoPos" }
        assertTrue(own.any { it.out == "ok" } && own.any { it.out == "refused" })
        assertTrue(city.lines.count { it.key == "wl" && it.out == "ok" } > city.of(Ask.LIST).size / 2)

        val kept = city.lines.joinToString("\n") + city.recorded.joinToString("\n") + city.sink.inputs.joinToString("\n") +
            city.store.map.entries.joinToString("\n")
        val secrets = listOf(
            "602990", FakeCity.SECRET_NAME, FakeCity.SECRET_NUMBER, "Beispiel", "Anderer", "48.1", "48.2", "16.6", "48123456", "16654321",
            "diva", "monitor", "http:", "https:", "@L=",
        )
        for (secret in secrets) assertFalse("a secret got out: $secret", secret in kept)
        assertTrue("departures were refused too", city.of(Ask.DEPARTURES, Ask.BOARD, Ask.NUMBER).count { it.answer === FakeCity.FORBIDDEN } > 3)
        // The evidence line has fixed fields; whatever is free text in it is a short token.
        assertTrue(city.lines.all { Regex("[A-Za-z0-9_]{0,32}").matches(it.why) && it.items == 0 && it.newIds == 0 })
        // What the recorder and the database got came from the disruption sources only.
        assertTrue(city.recorded.all { "trafficInfos" in it || "svcResL" in it && "locL" !in it && "jnyL" !in it })
    }
}
