package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.departures.stops.StopList
import io.github.memes4phil.oeffispotti.departures.stops.metresFrom
import io.github.memes4phil.oeffispotti.ui.FakeIndex
import io.github.memes4phil.oeffispotti.ui.HERE
import io.github.memes4phil.oeffispotti.ui.north
import io.github.memes4phil.oeffispotti.ui.star
import io.github.memes4phil.oeffispotti.ui.stop
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stations are asked for, and when that changes. */
class StationPlanTest {
    /** Twenty stations to the north, 90 m apart: 1 at 90 m, 2 at 180 m and so on. */
    private val row = (1..20).map { stop(it, it * 90) }
    private val index = FakeIndex(row)

    private fun StationPlan.divas() = stops.map { it.diva }

    @Test
    fun atMostEightTheNearestOnes() {
        val plan = StationPlan.of(index, HERE, emptyList(), null)
        assertEquals((1..8).toList(), plan.divas())
        assertEquals((1..8).toSet(), plan.nearby)
        assertEquals(TimesRequest((1..8).toList(), null), plan.request)
    }

    /** The anchor and four neighbours are always in; a starred station goes before the others. */
    @Test
    fun starredStationsWithinReachGoBeforeTheSixthNearest() {
        val stars = listOf(star(row[14], "1", "Prater"), star(row[11], "2", "Dornbach"), star(stop(99, 2_100), "3", "X"))
        val plan = StationPlan.of(index, HERE, stars, null)
        assertEquals(listOf(1, 2, 3, 4, 5, 12, 15, 6), plan.divas())
        // Beyond 1 km they are asked for, but are no stations near the user.
        assertEquals(setOf(1, 2, 3, 4, 5, 6), plan.nearby)
        val many = (10..19).map { star(row[it], "1", "Prater") }
        assertEquals(listOf(1, 2, 3, 4, 5, 11, 12, 13), StationPlan.of(index, HERE, many, null).divas())
    }

    @Test
    fun aSearchedStationComesFirstAndCountsOnce() {
        assertEquals(listOf(20, 1, 2, 3, 4, 5, 6, 7), StationPlan.of(index, HERE, emptyList(), row[19]).divas())
        assertEquals(listOf(3, 1, 2, 4, 5, 6, 7, 8), StationPlan.of(index, HERE, emptyList(), row[2]).divas())
    }

    @Test
    fun withoutAPositionTheStarredOnes() {
        val hbf = TrainStation("Hauptbahnhof", north(500))
        val stars = listOf(star(row[7], "1", "Prater"), star(hbf, "S1", "Mödling"), star(row[2], "2", "Dornbach"), star(row[7], "1", "Stefan-Fadinger-Platz", "2"))
        val plan = StationPlan.of(index, null, stars, null)
        assertEquals(listOf(8, 3), plan.divas())
        assertEquals(hbf, plan.train)
        assertTrue(plan.nearby.isEmpty())
        assertEquals(8, StationPlan.of(index, null, row.map { star(it, "1", "Prater") }, null).stops.size)
        // They need no station list; nothing starred and nothing searched means nothing to ask for.
        assertEquals(listOf(8, 3), StationPlan.of(null, null, stars, null).divas())
        assertNull(StationPlan.of(index, null, emptyList(), null).request)
    }

    @Test
    fun withNoStationNearTheStarredOnesHoweverFar() {
        val home = stop(50, 7_000)
        val work = stop(51, 4_000)
        val stars = listOf(star(home, "1", "A"), star(work, "2", "B"))
        val plan = StationPlan.of(FakeIndex(listOf(home, work)), HERE, stars, null)
        // In the order of the stars: which of them is nearer does not show in the request.
        assertEquals(listOf(50, 51), plan.divas())
        assertTrue(plan.nearby.isEmpty())
        assertNull(plan.anchor)
        assertEquals(setOf("50", "51"), plan.mine)
        assertEquals(plan.request, StationPlan.of(FakeIndex(listOf(home, work)), north(5_700), stars, null).request)
    }

    /** The number is the station: a name that the list spells differently by now is taken from the list. */
    @Test
    fun aStarFollowsItsStationNumber() {
        val now = stop(7, 300, "Märzstraße (West)")
        val plan = StationPlan.of(FakeIndex(listOf(now)), null, listOf(star(stop(7, 310, "Märzstraße"), "49", "Ring")), null)
        assertEquals(now, plan.stops.single())
    }

    @Test
    fun thePlanWaitsForTheStationList() {
        assertFalse(StationPlan.of(null, HERE, emptyList(), null).complete)
        assertTrue(StationPlan.of(null, null, emptyList(), null).complete)
        val waiting = StationPlan.next(null, null, HERE, emptyList(), null)
        assertEquals((1..8).toList(), StationPlan.next(waiting, index, HERE, emptyList(), null).divas())
    }

    /** Walking 900 m in steps of 5 m past a station every 90 m: a new request per station at most, never one to and fro. */
    @Test
    fun walkingChangesTheRequestOncePerStation() {
        var plan = StationPlan.next(null, index, HERE, emptyList(), null)
        val anchors = arrayListOf(plan.anchor!!.diva)
        var changes = 0
        for (m in 5..900 step 5) {
            val next = StationPlan.next(plan, index, north(m), emptyList(), null)
            if (next.request != plan.request) changes++
            if (next.anchor != plan.anchor) anchors += next.anchor!!.diva
            assertTrue("$m", index.near(north(m), limit = 1).single().place.diva in next.nearby)
            assertTrue(next.stops.size <= StationPlan.MAX)
            plan = next
        }
        assertEquals("every station once, in the order of the way", anchors.sorted().distinct(), anchors)
        assertTrue("$changes changes", changes < anchors.size)
    }

    /** The position jumps around between two stations that are equally far: no request tells that the user is there. */
    @Test
    fun standingBetweenTwoStationsChangesNothing() {
        val first = StationPlan.next(null, index, north(135), emptyList(), null)
        var plan = first
        for (m in listOf(138, 121, 150, 134, 119, 155, 110, 160)) {
            plan = StationPlan.next(plan, index, north(m), emptyList(), null)
            assertEquals("$m", first.request, plan.request)
        }
        // Clearly at the next one: now it changes, and does not go back for a step in the other direction.
        val on = StationPlan.next(plan, index, north(185), emptyList(), null)
        assertEquals(2, on.anchor!!.diva)
        assertEquals(2, StationPlan.next(on, index, north(125), emptyList(), null).anchor!!.diva)
    }

    @Test
    fun theListChangesWhenSomethingNewMatters() {
        val plan = StationPlan.next(null, index, HERE, emptyList(), null)
        // A new star at a station that is asked for already: the same request.
        assertEquals(plan.request, StationPlan.next(plan, index, HERE, listOf(star(row[3], "1", "Prater")), null).request)
        assertTrue(StationPlan.next(plan, index, HERE, listOf(star(row[12], "1", "Prater")), null).divas().contains(13))
        assertEquals(20, StationPlan.next(plan, index, HERE, emptyList(), row[19]).divas().first())
        val picked = StationPlan.next(plan, index, HERE, emptyList(), row[19])
        assertEquals((1..8).toList(), StationPlan.next(picked, index, HERE, emptyList(), null).divas())
        // The position is gone, or the user is somewhere else.
        assertTrue(StationPlan.next(plan, index, null, emptyList(), null).stops.isEmpty())
        assertTrue(StationPlan.next(plan, index, north(50_000), emptyList(), null).stops.isEmpty())
    }

    /** The numbers are sorted: in the order of the plan the first one would name the station. */
    @Test
    fun theRequestDoesNotSayWhichStationIsTheNearest() {
        val plan = StationPlan.of(index, north(620), listOf(star(row[19], "1", "Prater")), null)
        assertEquals(7, plan.divas().first())
        assertEquals(plan.divas().sorted(), plan.request!!.stops)
    }

    /** Asked for because of the station, but too far from the user to be called near. */
    @Test
    fun onlyWhatIsReallyNearIsShownAsNear() {
        val east = (1..8).map { stop(it, it * 190) }
        val plan = StationPlan.of(FakeIndex(east), HERE, emptyList(), null)
        assertEquals(8, plan.stops.size)
        assertEquals((1..5).toSet(), plan.nearby)
        assertFalse(plan.more)
        // A little beyond the limit it stays, so that it does not come and go.
        assertEquals((1..5).toSet(), StationPlan.next(plan, FakeIndex(east), north(-60), emptyList(), null).nearby)
        assertEquals((1..4).toSet(), StationPlan.of(FakeIndex(east), north(-60), emptyList(), null).nearby)
    }

    /** With the station list that the app ships: one request around the Praterstern, one at the edge of the city. */
    @Test
    fun theRealStationList() {
        val dir = listOf("src/main/assets/stops", "app/src/main/assets/stops", "android/app/src/main/assets/stops").map { File(it) }.first { it.isDirectory }
        val real = StopList.parse(File(dir, StopList.STATIONS).readText(), File(dir, StopList.TRAINS).readText())
        val plan = StationPlan.of(real, GeoPoint(48.2185, 16.3925), emptyList(), null)
        assertEquals(60201040, plan.divas().first())
        assertEquals("Praterstern", plan.train!!.name)
        assertEquals(8, plan.divas().distinct().size)
        val nowhere = StationPlan.of(real, GeoPoint(48.3500, 16.9000), emptyList(), null)
        assertTrue(nowhere.nearby.isEmpty())
        assertNull(nowhere.request)
    }

    /** A starred S45 is asked for, although another train station is nearer; beyond 2 km the nearest one counts again. */
    @Test
    fun aStarredTrainStationGoesBeforeANearerOne() {
        val near = TrainStation("Breitensee", north(300))
        val starred = TrainStation("Ottakring", north(1_400))
        val also = TrainStation("Hernals", north(1_900))
        val index = FakeIndex(row, listOf(near, starred, also))
        val stars = listOf(star(also, "S45", "Handelskai"), star(starred, "S45", "Handelskai"))
        val plan = StationPlan.of(index, HERE, stars, null)
        assertEquals(starred, plan.train)
        assertEquals("the nearer one is named", near, plan.nearerTrain)
        assertEquals(setOf("train:Ottakring", "train:Hernals"), plan.mine)
        val far = listOf(star(TrainStation("Meidling", north(2_100)), "S1", "Mödling"))
        assertEquals(near, StationPlan.of(index, HERE, far, null).train)
        assertNull(StationPlan.of(index, HERE, far, null).nearerTrain)
        assertTrue(StationPlan.of(index, HERE, far, null).mine.isEmpty())
        // The star is set or taken away while the screen is open: at once, not only after a walk.
        val before = StationPlan.next(null, index, HERE, emptyList(), null)
        assertEquals(near, before.train)
        val after = StationPlan.next(before, index, HERE, stars.drop(1), null)
        assertEquals(starred to near, after.train to after.nearerTrain)
        val again = StationPlan.next(after, index, HERE, emptyList(), null)
        assertEquals(near to null, again.train to again.nearerTrain)
    }

    /** The train station follows from the anchor, not from the position; when that is clearly not the user's, it is said. */
    @Test
    fun theTrainStationIsTheOneNearestToTheAnchor() {
        val station = stop(1, 0)
        val a = TrainStation("A", north(-700))
        val b = TrainStation("B", north(800))
        val index = FakeIndex(listOf(station), listOf(a, b))
        for (m in listOf(-600, -100, 40, 60, 400, 900)) assertEquals("$m", a, StationPlan.of(index, north(m), emptyList(), null).train)
        assertNull(StationPlan.of(index, north(60), emptyList(), null).nearerTrain)
        assertEquals(b, StationPlan.of(index, north(400), emptyList(), null).nearerTrain)
        // No Wiener Linien station near: the train station is the anchor.
        assertEquals(b, StationPlan.of(FakeIndex(listOf(stop(1, 9_000)), listOf(a, b)), north(400), emptyList(), null).train)
        assertNull(StationPlan.of(FakeIndex(emptyList(), listOf(a, b)), north(5_000), emptyList(), null).train)
    }

    @Test
    fun stationsThatDoNotFitAreMentioned() {
        assertTrue(StationPlan.of(index, HERE, emptyList(), null).more)
        assertFalse(StationPlan.of(FakeIndex(row.take(8)), HERE, emptyList(), null).more)
        // Eight in reach, but three places went to starred stations beyond 1 km.
        val stars = (1..3).map { star(stop(90 + it, 1_200 + it), "1", "A") }
        val plan = StationPlan.of(FakeIndex(row.take(8)), HERE, stars, null)
        assertEquals(5, plan.nearby.size)
        assertTrue(plan.more)
        // Known again at every step, also when the list itself is kept.
        val small = FakeIndex(row.take(9))
        val first = StationPlan.next(null, small, HERE, emptyList(), null)
        assertTrue(first.more)
        assertFalse("the ninth is out of reach now", StationPlan.next(first, small, north(-200), emptyList(), null).more)
    }

    /** Hauptbahnhof is 350 m wide: whoever stands on its platform is at the station. */
    @Test
    fun aStationIsAsFarAsItsNearestPlatform() {
        val hbf = stop(60201349, 350, "Hauptbahnhof", platforms = listOf(north(5), north(340)))
        assertEquals(5, hbf.metresFrom(HERE))
        assertEquals(350, stop(1, 350).metresFrom(HERE))
        // Near through a platform, its own point 1,500 m away: the plan stays as it is at every step.
        val index = FakeIndex(listOf(stop(1, 1_500, platforms = listOf(north(950), north(1_550)))))
        val plan = StationPlan.next(null, index, HERE, emptyList(), null)
        assertEquals(setOf(1), plan.nearby)
        for (m in listOf(-5, -100, -250)) assertEquals("$m", plan.request to plan.nearby, StationPlan.next(plan, index, north(m), emptyList(), null).let { it.request to it.nearby })
        // A starred station that reaches into the 2 km with one platform counts.
        val wide = stop(9, 2_200, platforms = listOf(north(1_950)))
        assertEquals(listOf(9), StationPlan.of(FakeIndex(listOf(stop(1, 100), wide)), HERE, listOf(star(wide, "1", "A")), null).stops.map { it.diva }.filter { it == 9 })
    }
}
