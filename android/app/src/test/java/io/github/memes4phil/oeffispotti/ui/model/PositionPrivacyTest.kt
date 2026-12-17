package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.Walk
import io.github.memes4phil.oeffispotti.departures.stops.StopList
import io.github.memes4phil.oeffispotti.departures.stops.metresFrom
import io.github.memes4phil.oeffispotti.ui.star
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a request tells about the user, with the station list that the app ships. The app promises that the operators
 * only see which station the user is near.
 */
class PositionPrivacyTest {
    private val index: StopList by lazy {
        val dir = listOf("src/main/assets/stops", "app/src/main/assets/stops", "android/app/src/main/assets/stops").map { File(it) }.first { it.isDirectory }
        StopList.parse(File(dir, StopList.STATIONS).readText(), File(dir, StopList.TRAINS).readText())
    }
    private val perLon = cos(Math.toRadians(48.2)) * PER_LAT

    private fun GeoPoint.moved(north: Double, east: Double) = GeoPoint(lat + north / PER_LAT, lon + east / perLon)

    /** Places evenly over the whole area of the station list, none farther than 1 km from a station. */
    private fun anywhere(dice: Random, n: Int): List<GeoPoint> {
        val lat = index.stops.map { it.at.lat }
        val lon = index.stops.map { it.at.lon }
        return generateSequence { GeoPoint(dice.nextDouble(lat.min(), lat.max()), dice.nextDouble(lon.min(), lon.max())) }
            .filter { index.near(it, limit = 1).isNotEmpty() }.take(n).toList()
    }

    /** Places up to 200 m north, south, east and west of a station: where people are, so to speak. */
    private fun around(dice: Random, n: Int): List<GeoPoint> =
        List(n) { index.stops[dice.nextInt(index.stops.size)].at.moved(dice.nextDouble(-200.0, 200.0), dice.nextDouble(-200.0, 200.0)) }

    private fun plan(at: GeoPoint, stars: List<Star> = emptyList(), picked: Stop? = null) = StationPlan.of(index, at, stars, picked)

    /** Whoever is near the same station sends the same request, also with stars and a searched station. */
    @Test
    fun theSameNearestStationGivesTheSameRequest() {
        val dice = Random(1)
        var compared = 0
        for (station in List(150) { index.stops[dice.nextInt(index.stops.size)] }) {
            val places = List(12) { station.at.moved(dice.nextDouble(-400.0, 400.0), dice.nextDouble(-400.0, 400.0)) }
                .filter { p -> index.near(p, limit = 1).firstOrNull()?.place?.diva == station.diva }
            // Starred: two stations around, so that they are sometimes within and sometimes just beyond the limit.
            val stars = List(2) { index.near(station.at.moved(dice.nextDouble(-2_100.0, 2_100.0), 0.0), limit = 1).firstOrNull()?.place }
                .filterNotNull().map { star(it, "1", "Prater") } + index.nearestTrain(station.at.moved(1_900.0, 0.0), 3_000)?.place.let { if (it == null) emptyList() else listOf(star(it, "S1", "Mödling")) }
            for ((s, picked) in listOf(emptyList<Star>() to null, stars to null, stars to index.stops[dice.nextInt(index.stops.size)])) {
                val requests = places.map { plan(it, s, picked).request }.toSet()
                assertTrue("${station.name}: $requests", requests.size <= 1)
                compared += places.size
            }
        }
        assertTrue("$compared", compared > 1_500)
    }

    /** Also after a walk the request is one of those fixed ones: nothing of the way is mixed into it. */
    @Test
    fun theRequestOfAWalkIsAlwaysThatOfOneStation() {
        val dice = Random(2)
        val fixed = HashMap<Int, TimesRequest?>()
        for (start in around(dice, 40)) {
            var at = start
            var old: StationPlan? = null
            val north = dice.nextDouble(-25.0, 25.0)
            val east = dice.nextDouble(-25.0, 25.0)
            repeat(40) {
                val plan = StationPlan.next(old, index, at, emptyList(), null)
                val anchor = plan.anchor
                if (anchor != null) assertEquals(anchor.name, fixed.getOrPut(anchor.diva) { plan.request }, plan.request)
                old = plan
                at = at.moved(north + dice.nextDouble(-8.0, 8.0), east + dice.nextDouble(-8.0, 8.0))
            }
        }
        assertTrue(fixed.size > 50)
    }

    private class Covered(val rank: Int) {
        var places = 0
        var missing = 0
        val percent get() = 100.0 * missing / places
    }

    private fun covered(places: List<GeoPoint>, plan: (GeoPoint) -> StationPlan): List<Covered> {
        val ranks = (1..5).map { Covered(it) }
        for (at in places) {
            val asked = plan(at).stops.map { it.diva }.toSet()
            index.near(at, limit = 5).forEachIndexed { i, near ->
                ranks[i].places++
                if (near.place.diva !in asked) ranks[i].missing++
            }
        }
        return ranks
    }

    private fun report(what: String, ranks: List<Covered>) =
        println("COVERED $what: " + ranks.joinToString { "${it.rank}. nearest missing in %.2f %%".format(it.percent) } + " (${ranks[0].places} places)")

    /** The real nearest station is always asked for, the second and the third practically always. */
    @Test
    fun theStationsReallyNearestAreAskedFor() {
        val dice = Random(3)
        val town = covered(around(dice, 1_500)) { plan(it) }
        val area = covered(anywhere(dice, 1_500)) { plan(it) }
        report("within 200 m of a station", town)
        report("anywhere", area)
        // One more starred station takes one of the eight places; three take three.
        for (n in listOf(1, 3)) {
            val stars = covered(around(dice, 600)) { at ->
                val far = index.near(at, withinM = 1_900, limit = 60).map { it.place }.drop(12).shuffled(dice).take(n).map { star(it, "1", "Prater") }
                plan(at, far)
            }
            report("within 200 m of a station, $n starred stations farther away", stars)
            assertEquals(0, stars[0].missing)
        }
        // After a walk the anchor may be the second nearest for a while.
        val walked = covered(around(dice, 800)) { at -> StationPlan.next(plan(at.moved(dice.nextDouble(-150.0, 150.0), dice.nextDouble(-150.0, 150.0))), index, at, emptyList(), null) }
        report("within 200 m of a station, after 150 m on foot", walked)
        assertEquals(0, town[0].missing)
        assertEquals(0, area[0].missing)
        assertTrue(town[1].percent < 0.5 && town[2].percent < 1.5)
        assertTrue(area[1].percent < 1.5 && area[2].percent < 3.5)
        assertTrue(walked[0].percent < 0.5)
    }

    private fun List<Int>.at(part: Double) = sorted()[(part * (size - 1)).roundToInt()]

    private fun middle(places: List<GeoPoint>) = GeoPoint(places.map { it.lat }.average(), places.map { it.lon }.average())

    /** The places of a grid around [center], every [stepM] metres. */
    private fun grid(center: GeoPoint, halfM: Int, stepM: Int) = (-halfM..halfM step stepM).flatMap { i -> (-halfM..halfM step stepM).map { j -> center.moved(1.0 * i, 1.0 * j) } }

    /**
     * The reviewer's attack as it was: which places have exactly these eight stations as their nearest, in this order
     * or in any? Their middle was 17 m (with the order) and 63 m (without) from the user.
     */
    @Test
    fun theOldAttackIsFarOffNow() {
        val dice = Random(7)
        val places = around(dice, 400).filter { plan(it).stops.size == 8 }.take(40)
        var byOrder = 0
        val bySet = ArrayList<Int>()
        for (here in places) {
            val asked = plan(here).request!!.stops
            val center = middle(asked.map { index.byDiva(it)!!.at })
            val local = index.stops.filter { abs(it.at.lat - center.lat) * PER_LAT < 2_200 && abs(it.at.lon - center.lon) * perLon < 2_200 }
            val hits = grid(center, 1_050, 30).filter { g ->
                val eight = local.map { it.diva to hypot((g.lat - it.at.lat) * PER_LAT, (g.lon - it.at.lon) * perLon) }.filter { it.second <= 1_000 }.sortedBy { it.second }.take(8).map { it.first }
                if (eight == asked) byOrder++
                eight.size == asked.size && asked.containsAll(eight)
            }
            if (hits.isNotEmpty()) bySet += Walk.metres(middle(hits), here)
        }
        println("ATTACK as before: the order explains ${if (byOrder == 0) "no" else "$byOrder"} place; the set explains ${bySet.size} of ${places.size} requests" + if (bySet.isEmpty()) "" else ", off by ${bySet.at(.5)} m (median), ${bySet.at(.9)} m (90 %)")
        assertEquals(0, byOrder)
        assertTrue(bySet.isEmpty() || bySet.at(.5) > 120)
    }

    /** What is sent by somebody who is nearest to [station]; another one may be nearer even at one of its platforms. */
    private fun requestNear(station: Stop): TimesRequest? = (station.platforms + station.at).asSequence()
        .flatMap { p -> sequenceOf(p) + grid(p, 200, 20) }.plus(grid(station.at, 1_000, 20)).map { plan(it) }.firstOrNull { it.anchor?.diva == station.diva }?.request

    /**
     * The best attack there is now, by someone who knows this code: one of the stations in the request is the anchor.
     * Which of them send this request, and where are the places at which they are the nearest?
     */
    @Test
    fun whoKnowsTheRuleFindsTheStationAndNoMore() {
        val dice = Random(8)
        val sent = HashMap<Int, TimesRequest?>()
        for ((what, all) in listOf("within 200 m of a station" to around(dice, 60), "anywhere" to anywhere(dice, 60))) {
            val off = ArrayList<Int>()
            val area = ArrayList<Int>()
            var ambiguous = 0
            for (here in all) {
                val asked = plan(here).request
                val senders = asked!!.stops.map { index.byDiva(it)!! }.filter { s -> sent.getOrPut(s.diva) { requestNear(s) } == asked }
                assertTrue("the attacker misses the real station", plan(here).anchor in senders)
                val fits = senders.flatMap { s ->
                    val others = index.near(s.at, 3_000, 40).map { it.place }.filter { it.diva != s.diva }
                    grid(s.at, 1_200, 25).filter { g -> s.metresFrom(g).let { own -> own <= 1_000 && others.none { it.metresFrom(g) < own } } }
                }
                if (senders.size > 1) ambiguous++
                off += Walk.metres(middle(fits), here)
                area += fits.size * 25 * 25
            }
            val toStation = all.map { here -> index.near(here, limit = 1).single().metres }
            println(
                "ATTACK knowing the rule, $what: off by ${off.at(.1)} m (10 %), ${off.at(.5)} m (median), ${off.at(.9)} m (90 %); places that fit: ${area.at(.1) / 10_000.0} ha (10 %), ${area.at(.5) / 10_000.0} ha (median); " +
                    "several stations possible in $ambiguous of ${all.size}; for comparison: user to the nearest station ${toStation.at(.5)} m (median)",
            )
            assertTrue(off.at(.5) > 60)
            assertTrue(area.at(.5) > 40_000)
        }
    }

    /**
     * What a whole walk tells. In the moment the request changes from one station to the next, the user is where the
     * second has just become nearer by [StationPlan.LEAD_M]. That is a line and no point, but it says more than one
     * request alone. The operators then also see the stations along the way, one after the other.
     */
    @Test
    fun aWalkTellsTheStationsAlongTheWay() {
        val dice = Random(9)
        val off = ArrayList<Int>()
        var metresWalked = 0
        for (start in around(dice, 120)) {
            val north = dice.nextDouble(-5.0, 5.0)
            val east = dice.nextDouble(-5.0, 5.0)
            var at = start
            var plan = plan(at)
            repeat(200) {
                at = at.moved(north, east)
                metresWalked += hypot(north, east).roundToInt()
                val next = StationPlan.next(plan, index, at, emptyList(), null)
                val from = plan.anchor
                val to = next.anchor
                if (from != null && to != null && from.diva != to.diva && next.request != plan.request) {
                    val others = index.near(to.at, 3_000, 40).map { it.place }.filter { it.diva != to.diva }
                    val fits = grid(to.at, 900, 15).filter { g ->
                        val own = to.metresFrom(g)
                        from.metresFrom(g) - own in StationPlan.LEAD_M..StationPlan.LEAD_M + 20 && others.none { it.metresFrom(g) < own }
                    }
                    if (fits.isNotEmpty()) off += Walk.metres(middle(fits), at)
                }
                plan = next
            }
        }
        println("ATTACK on a walk, at the moment the request changes: off by ${off.at(.1)} m (10 %), ${off.at(.5)} m (median), ${off.at(.9)} m (90 %); one change every ${metresWalked / off.size} m (${off.size} changes)")
        assertTrue(off.size > 50)
        assertTrue(off.at(.5) > 30)
    }

    private companion object {
        const val PER_LAT = 111_195.0
    }
}
