package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.ui.line
import io.github.memes4phil.oeffispotti.ui.live
import io.github.memes4phil.oeffispotti.ui.north
import io.github.memes4phil.oeffispotti.ui.star
import io.github.memes4phil.oeffispotti.ui.stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarsTest {
    private val here = stop(60201040, 100, "Praterstern")

    @Test
    fun oneTapAddsTheNextTakesAway() {
        val a = star(here, "U1", "Leopoldau")
        val b = star(here, "U1", "Oberlaa", "2")
        val both = Stars.tap(Stars.tap(emptyList(), a, emptyList()), b, emptyList())
        assertEquals(listOf(a, b), both)
        assertEquals(listOf(b), Stars.tap(both, a, listOf(a)))
        // The same destination in another spelling is the same star; another station is another one.
        assertEquals(listOf(b), Stars.tap(both, a, listOf(star(here, "U1", "LEOPOLDAU S U", null))))
        assertEquals(3, Stars.tap(both, star(stop(2, 200, "Praterstern"), "U1", "Leopoldau"), emptyList()).size)
        // Two quick taps before the row is drawn again: the star is there once.
        assertEquals(listOf(b, a), Stars.tap(both, a, emptyList()))
    }

    @Test
    fun theDestinationIsComparedWithoutItsSpelling() {
        for (s in listOf("Praterstern S U", "Praterstern SU", "Praterstern S+U", "PRATERSTERN", " Praterstern  U ", "Praterstern")) assertEquals(s, "PRATERSTERN", Directions.key(s))
        assertNotEquals(Directions.key("Kagran"), Directions.key("Kagraner Platz"))
        // Letters that are the whole name stay.
        assertEquals("S U", Directions.key("S U"))
        assertEquals("", Directions.key(""))
    }

    /** Trains: a platform serves many directions, so only the destination counts. */
    @Test
    fun aTrainStarMatchesItsDestinationOnly() {
        val hbf = TrainStation("Hauptbahnhof", north(500))
        val directions = Directions.of(listOf(line("S1", "Gänserndorf", live(1), platform = "1", operator = Operator.OEBB)))
        assertTrue(Stars.match(star(hbf, "S1", "Mödling").copy(platform = "1"), directions).isEmpty())
        assertEquals("Gänserndorf", Stars.match(star(hbf, "S1", "Gänserndorf"), directions).single().towards)
    }

    @Test
    fun aStarDoesNotJumpToAnotherLineOrPlatform() {
        val directions = Directions.of(listOf(line("U2", "Seestadt", live(1), platform = "2"), line("U1", "Oberlaa", live(1), platform = "1")))
        assertTrue(Stars.match(star(here, "U2", "Karlsplatz", "1"), directions).isEmpty())
        assertTrue(Stars.match(star(here, "U2", "Karlsplatz", null), directions).isEmpty())
        assertEquals("Seestadt", Stars.match(star(here, "U2", "Aspernstraße", "2"), directions).single().towards)
    }

    /** Whoever stars the U2 takes the next train, whether it ends at Seestadt or at Aspernstraße. */
    @Test
    fun oneStarCoversEveryDestinationOfItsPlatform() {
        val directions = Directions.of(
            listOf(line("U2", "Seestadt", live(1), platform = "2"), line("U2", "Aspernstraße", live(4), platform = "2"), line("U2", "Karlsplatz", live(2), platform = "1")),
        )
        val star = star(here, "U2", "Aspernstraße", "2")
        assertEquals(listOf("Aspernstraße", "Seestadt"), Stars.match(star, directions).map { it.towards })
        val covering = Stars.covering(listOf(star), directions)
        assertEquals(2, covering.size)
        // Tapping the star of either row takes the one star away.
        assertTrue(covering.values.all { Stars.tap(listOf(star), it.first(), it).isEmpty() })
    }

    /** Whatever was starred before: after a tap on a filled star it is empty. */
    @Test
    fun aTapEmptiesTheStarAlsoWhenTwoStarsCoverTheRow() {
        val directions = Directions.of(
            listOf(line("U2", "Seestadt", live(1), platform = "2"), line("U2", "Aspernstraße", live(4), platform = "2"), line("U2", "Karlsplatz", live(2), platform = "1")),
        )
        val other = star(here, "U2", "Karlsplatz", "1")
        val stars = listOf(star(here, "U2", "Aspernstraße", "2"), star(here, "U2", "Seestadt", "2"), other)
        val covering = Stars.covering(stars, directions)
        // The star that names the destination stands first.
        for (d in directions) assertEquals(d.towards, covering.getValue(d.key).first().towards)
        for (d in directions.filter { it.towards != "Karlsplatz" }) {
            val after = Stars.tap(stars, covering.getValue(d.key).first(), covering.getValue(d.key))
            assertFalse(d.towards, d.key in Stars.covering(after, directions))
            assertEquals(listOf(other), after)
        }
    }

    /** During works both directions can leave from one platform: the operator's own direction tells them apart. */
    @Test
    fun theDirectionOfTravelGoesBeforeThePlatform() {
        val directions = Directions.of(listOf(line("U4", "Hütteldorf", live(1), platform = "1", direction = "H"), line("U4", "Heiligenstadt", live(2), platform = "1", direction = "R")))
        assertEquals(listOf("Hütteldorf"), Stars.match(star(here, "U4", "Hütteldorf", "1", "H"), directions).map { it.towards })
        // Another last stop in the same direction, and from another platform than usual.
        assertEquals(listOf("Heiligenstadt"), Stars.match(star(here, "U4", "Schwedenplatz", "2", "R"), directions).map { it.towards })
        // A star from before the direction was known, or an answer without it: the platform decides as before.
        assertEquals(2, Stars.match(star(here, "U4", "Hütteldorf", "1"), directions).size)
        val silent = Directions.of(listOf(line("U4", "Schönbrunn", live(1), platform = "1"), line("U4", "Heiligenstadt", live(2), platform = "2")))
        assertEquals(listOf("Schönbrunn"), Stars.match(star(here, "U4", "Hütteldorf", "1", "H"), silent).map { it.towards })
        // What a new star remembers; a destination that both directions share belongs to neither.
        val h = directions.first { it.towards == "Hütteldorf" }
        assertEquals("H", Stars.of(h, here).direction)
        val ring = Directions.of(listOf(line("90A", "Ring", live(1), platform = "1", direction = "H"), line("90A", "Ring", live(2), platform = "2", direction = "R"))).single()
        assertNull(Stars.of(ring, here).direction)
    }

    @Test
    fun storedAndReadAgain() {
        val stars = listOf(star(here, "U1", "Leopoldau"), star(TrainStation("Hauptbahnhof", north(500)), "S1", "Mödling"))
        assertEquals(stars, Stars.decode(Stars.encode(stars)))
        val withDirection = listOf(star(here, "U1", "Leopoldau", "1", "H"))
        assertEquals(withDirection, Stars.decode(Stars.encode(withDirection)))
        assertEquals(emptyList<Star>(), Stars.decode(""))
        assertEquals(emptyList<Star>(), Stars.decode("{\"half\": "))
        assertEquals(emptyList<Star>(), Stars.decode("[{\"operator\":\"SOMEONE\",\"station\":\"x\",\"lat\":1,\"lon\":1,\"line\":\"1\",\"towards\":\"y\"}]"))
        // A field that a later version adds does not cost the stars.
        val later = Stars.encode(stars.take(1)).replace("\"line\"", "\"note\":\"x\",\"line\"")
        assertEquals(stars.take(1), Stars.decode(later))
    }
}
