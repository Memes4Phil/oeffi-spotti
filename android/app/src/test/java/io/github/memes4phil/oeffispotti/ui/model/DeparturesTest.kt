package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.BoardRow
import io.github.memes4phil.oeffispotti.core.display.BoardSection
import io.github.memes4phil.oeffispotti.core.display.LineStatus
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Precision
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.departures.Departure
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.departures.SourceTimes
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.TimesSnapshot
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.ui.FakeIndex
import io.github.memes4phil.oeffispotti.ui.HERE
import io.github.memes4phil.oeffispotti.ui.RecordedMonitor
import io.github.memes4phil.oeffispotti.ui.Scene
import io.github.memes4phil.oeffispotti.ui.cancelled
import io.github.memes4phil.oeffispotti.ui.de
import io.github.memes4phil.oeffispotti.ui.en
import io.github.memes4phil.oeffispotti.ui.inBoth
import io.github.memes4phil.oeffispotti.ui.line
import io.github.memes4phil.oeffispotti.ui.live
import io.github.memes4phil.oeffispotti.ui.north
import io.github.memes4phil.oeffispotti.ui.reads
import io.github.memes4phil.oeffispotti.ui.star
import io.github.memes4phil.oeffispotti.ui.stop
import io.github.memes4phil.oeffispotti.ui.timetable
import io.github.memes4phil.oeffispotti.ui.vienna
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every rule of the departures screen, in German and English, resolved against the real string files. */
class DeparturesTest {
    private val now = vienna("2026-12-17T08:00:00")

    private fun min(minutes: Int, seconds: Int = 0) = now + minutes * 60_000L + seconds * 1_000L

    private fun cells(vararg d: Departure, old: Boolean = false, metres: Int? = null, at: Long = now) = Departures.cells(d.toList(), old, metres, at)

    private fun reads(vararg d: Departure, old: Boolean = false, metres: Int? = null, at: Long = now, lang: Lang = Lang.DE) =
        cells(*d, old = old, metres = metres, at = at).map { it.reads(lang) }

    // ---------- one departure ----------

    @Test
    fun minutesAreRoundedDownAndNowIsBelowHalfAMinute() {
        assertEquals(listOf("4 min"), reads(live(min(4, 59))))
        assertEquals(listOf("1 min"), reads(live(min(1, 59))))
        assertEquals(listOf("1 min"), reads(live(min(0, 30))))
        assertEquals(listOf("jetzt"), reads(live(min(0, 29))))
        assertEquals(listOf("now"), reads(live(min(0, 29)), lang = Lang.EN))
        assertEquals(listOf("jetzt"), reads(live(now)))
        // From an hour on the clock says more than the count.
        assertEquals(listOf("59 min"), reads(live(min(59, 59))))
        assertEquals(listOf("09:00"), reads(live(min(60))))
    }

    /** A departure leaves while it is on the screen: only the clock moves, there is no new answer. */
    @Test
    fun aDepartureThatHasLeftDisappearsAndTheNextMovesUp() {
        val times = arrayOf(live(min(0, 40)), live(min(6)), live(min(12)), live(min(18)))
        assertEquals(listOf("1 min", "6 min", "12 min"), reads(*times))
        assertEquals(listOf("jetzt", "5 min", "11 min"), reads(*times, at = min(0, 41)))
        assertEquals(listOf("jetzt", "5 min", "11 min"), reads(*times, at = min(0, 54)))
        assertEquals(listOf("5 min", "11 min", "17 min"), reads(*times, at = min(0, 55)))
        assertTrue(cells(*times, at = min(0, 55))[0].main)
        assertEquals(emptyList<String>(), reads(*times, at = min(30)))
    }

    @Test
    fun timesAcrossMidnight() {
        val late = vienna("2026-12-17T23:58:00")
        assertEquals(listOf("5 min", "00:58"), reads(live(vienna("2026-12-18T00:03:00")), timetable(vienna("2026-12-18T00:58:10")).copy(live = vienna("2026-12-18T00:58:10")), at = late))
        assertEquals(listOf("00:03"), reads(live(vienna("2026-12-18T00:03:00")), old = true, at = late))
        // The age of an answer from before midnight carries its date.
        val s = SourceTimes(TimesState.NO_ANSWER, answeredAt = late)
        val after = vienna("2026-12-18T00:02:00")
        assertEquals("Keine Antwort von Wiener Linien, Uhrzeiten mit Stand 17.12. 23:58", Departures.age(Operator.WL, s, after, Lang.DE)!!.text.de())
        assertEquals("No answer from Wiener Linien, clock times as of 17 Dec 23:58", Departures.age(Operator.WL, s, after, Lang.EN)!!.text.en())
    }

    @Test
    fun liveAndTimetableDifferInMoreThanColour() {
        val c = cells(live(min(4)), timetable(min(12)))
        assertEquals(listOf(TimeKind.LIVE, TimeKind.TIMETABLE), c.map { it.kind })
        assertEquals("in 4 Minuten" to "in 4 minutes", c[0].spoken.inBoth())
        assertEquals("in 12 Minuten laut Fahrplan" to "in 12 minutes by timetable", c[1].spoken.inBoth())
        assertEquals("in 1 Minute" to "in 1 minute", cells(live(min(1)))[0].spoken.inBoth())
    }

    /** The vehicle is ahead of its timetable: the live time counts, for the order and for leaving the screen. */
    @Test
    fun liveTimesEarlierThanPlanned() {
        assertEquals(listOf("2 min"), reads(live(min(2), planned = min(5))))
        assertEquals(emptyList<String>(), reads(live(min(0, -20), planned = min(1))))
        assertEquals(listOf("3 min", "(4 min)"), reads(timetable(min(4)), live(min(3), planned = min(9))))
        // And behind it: the planned time is over, the vehicle is still to come.
        assertEquals(listOf("2 min"), reads(live(min(2), planned = min(-6))))
    }

    @Test
    fun cancelledIsSaidInWordsAndDoesNotHideTheNextRealOne() {
        val times = arrayOf(cancelled(min(3)), cancelled(min(9)), live(min(15)), live(min(21)), live(min(27)), live(min(33)))
        assertEquals(listOf("08:03 entfällt", "08:09 entfällt", "15 min", "21 min", "27 min"), reads(*times))
        assertEquals(listOf("08:03 cancelled", "08:09 cancelled", "15 min", "21 min", "27 min"), reads(*times, lang = Lang.EN))
        val c = cells(*times)
        assertEquals("08:03 entfällt" to "08:03 cancelled", c[0].spoken.inBoth())
        assertEquals(listOf(false, false, true, false, false), c.map { it.main })
        // A long run of cancelled ones stays one row.
        assertEquals(Departures.MAX_CELLS, cells(*Array(9) { cancelled(min(it + 1)) }).size)
    }

    @Test
    fun theCancelledLastTramStaysUntilItsTimeIsOver() {
        assertEquals(listOf("08:04 entfällt"), reads(cancelled(min(4))))
        assertFalse(cells(cancelled(min(4)))[0].main)
        assertEquals(emptyList<String>(), reads(cancelled(min(4)), at = min(4, 15)))
        // In the station: first the row, then the reason that there is nothing.
        val s = stop(1, 300)
        val times = mapOf(1 to listOf(line("71", "Börse", cancelled(min(4)))))
        assertEquals(listOf("71 Börse: 08:04 entfällt"), Scene(now, listOf(s), times = times).model().nearby.single().reads())
        val later = Scene(min(5), listOf(s), times = times, wl = SourceTimes(TimesState.FRESH, min(5))).model()
        assertTrue(later.nearby.isEmpty())
        assertEquals("Derzeit keine Abfahrten gemeldet: Station 1", later.nearbyNotes.single().de())
    }

    @Test
    fun departuresWithoutAnyTimeAreLeftOut() = assertEquals(listOf("4 min"), reads(Departure(null, null), live(min(4))))

    // ---------- on foot ----------

    /** Dimmed is only what is out of reach even in a hurry: 100 m of straight line a minute. */
    @Test
    fun whatIsClearlyOutOfReachIsDimmedNotHidden() {
        assertEquals(listOf("-3 min", "3 min", "12 min"), reads(live(min(3, 29)), live(min(3, 30)), live(min(12)), metres = 350))
        assertEquals(listOf(false, true, false), cells(live(min(3)), live(min(6)), live(min(12)), metres = 350).map { it.main })
        assertEquals("in 3 Minuten, zu Fuß wahrscheinlich zu spät" to "in 3 minutes, probably too late on foot", cells(live(min(3)), metres = 350)[0].spoken.inBoth())
        // Without a position nobody knows.
        assertEquals(listOf("3 min"), reads(live(min(3)), metres = null))
        // At the station even "now" can be reached.
        assertEquals(listOf("jetzt"), reads(live(now), metres = 80))
        assertEquals(listOf("-jetzt"), reads(live(now), metres = 120))
    }

    @Test
    fun theDistanceDecidesPerStationAndOnlyWithAPosition() {
        val s = stop(1, 500)
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4)), live(min(9)))))
        val known = Scene(now, listOf(s), times = times).model()
        assertEquals(listOf("U1 Leopoldau: -4 min, 9 min"), known.nearby.single().reads())
        assertTrue(known.hasUnreachable)
        assertEquals("500 m · ~9 min zu Fuß" to "500 m · ~9 min walk", known.nearby.single().meta!!.inBoth())
        val unknown = Scene(now, listOf(s), times = times, at = null, stars = listOf(star(s, "U1", "Leopoldau"))).model()
        assertEquals(listOf("U1 Leopoldau: 4 min, 9 min"), unknown.mine.single().reads())
        assertNull(unknown.mine.single().meta)
        assertFalse(unknown.hasUnreachable)
    }

    /** On the U1 platform at Hauptbahnhof: the station's own point lies 350 m away. */
    @Test
    fun aLineIsAsFarAsThePlaceWhereItLeaves() {
        val times = listOf(line("U1", "Oberlaa", live(now), live(min(5)), at = north(0)), line("13A", "Alser Straße", live(min(2)), at = north(400)), line("D", "Nußdorf", live(min(1))))
        fun rows(s: Stop) = Scene(now, listOf(s), times = mapOf(1 to times)).model().nearby.single()
        val known = rows(stop(1, 350, "Hauptbahnhof", platforms = listOf(north(10), north(400))))
        assertEquals("10 m · ~1 min zu Fuß", known.meta!!.de())
        // The D does not say where it leaves: the nearest platform counts, so nothing is dimmed that could be caught.
        assertEquals(listOf("U1 Oberlaa: jetzt, 5 min", "13A Alser Straße: -2 min", "D Nußdorf: 1 min"), known.reads())
        assertEquals(listOf(null, "~7 min zu Fuß" to "~7 min walk", null), known.rows.map { it.way?.inBoth() })
        assertEquals("13A Richtung Alser Straße, ~7 min zu Fuß: in 2 Minuten, zu Fuß wahrscheinlich zu spät", known.rows[1].spoken.de())
        // No platforms known: the line still says where it leaves, and that it is nearer than its station.
        val bare = rows(stop(1, 350, "Hauptbahnhof"))
        assertEquals("350 m · ~6 min zu Fuß", bare.meta!!.de())
        assertEquals(listOf("U1 Oberlaa: jetzt, 5 min", "13A Alser Straße: -2 min", "D Nußdorf: -1 min"), bare.reads())
        assertEquals(listOf("~1 min zu Fuß", null, null), bare.rows.map { it.way?.de() })
        // From two platforms the nearer one counts; a place far from its station is a mistake and does not.
        val two = mapOf(1 to listOf(line("U1", "Oberlaa", live(min(1)), at = north(700)), line("U1", "Oberlaa", live(min(2)), platform = "2", at = north(20))))
        assertFalse(Scene(now, listOf(stop(1, 350)), times = two).model().hasUnreachable)
        val stray = mapOf(1 to listOf(line("O", "Raxstraße", live(min(4)), at = north(5_300))))
        assertFalse(Scene(now, listOf(stop(1, 350)), times = stray).model().hasUnreachable)
    }

    /** A position known to within 100 m: what could be 250 m away may still be caught. */
    @Test
    fun theAccuracyOfThePositionIsTakenOff() {
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(3)), live(min(9)))))
        fun at(accuracyM: Float) = Scene(now, listOf(stop(1, 350)), times = times, accuracyM = accuracyM).model().nearby.single()
        assertEquals(listOf("U1 Leopoldau: -3 min, 9 min"), at(0f).reads())
        assertEquals(listOf("U1 Leopoldau: -3 min, 9 min"), at(40f).reads())
        assertEquals(listOf("U1 Leopoldau: 3 min, 9 min"), at(50f).reads())
        // The distance itself is shown as it was measured.
        assertEquals("350 m · ~6 min zu Fuß", at(250f).meta!!.de())
    }

    @Test
    fun anOldPositionSaysItsAge() {
        fun age(ms: Long) = Scene(now, listOf(stop(1, 50)), ageMs = ms).model().positionAge?.inBoth()
        assertNull(age(0))
        assertNull(age(119_999))
        assertEquals("Position 2 min alt" to "Position 2 min old", age(120_000))
        assertEquals("Position 15 min alt" to "Position 15 min old", age(959_000))
        assertNull(Scene(now, listOf(stop(1, 50)), at = null, ageMs = 900_000).model().positionAge)
    }

    @Test
    fun distances() {
        assertEquals("0 m", Departures.distance(3, Lang.DE).de())
        assertEquals("120 m", Departures.distance(123, Lang.DE).de())
        assertEquals("990 m", Departures.distance(994, Lang.DE).de())
        assertEquals("1,0 km", Departures.distance(995, Lang.DE).de())
        assertEquals("1.2 km", Departures.distance(1_234, Lang.EN).en())
    }

    // ---------- stations ----------

    @Test
    fun everyLineAndDirectionOfAStationInTheOrderOfTheLines() {
        val rows = listOf(
            line("80A", "Schlachthausgasse U", live(min(1))), line("U2", "Seestadt", live(min(2)), platform = "2"), line("O", "Raxstraße", live(min(3))),
            line("U1", "Oberlaa", live(min(4)), platform = "2"), line("5", "Westbahnhof", live(min(5))), line("U1", "Leopoldau", live(min(6))),
        )
        val m = Scene(now, listOf(stop(1, 50)), times = mapOf(1 to rows)).model()
        assertEquals(listOf("U1 Leopoldau", "U1 Oberlaa", "U2 Seestadt", "5 Westbahnhof", "80A Schlachthausgasse U", "O Raxstraße"), m.nearby.single().rows.map { "${it.line.name} ${it.towards}" })
        assertEquals("U1 Richtung Leopoldau: in 6 Minuten" to "U1 towards Leopoldau: in 6 minutes", m.nearby.single().rows[0].spoken.inBoth())
    }

    @Test
    fun theNearestStationKeepsALineThatSeveralHave() {
        val near = stop(1, 100)
        val far = stop(2, 400)
        val times = mapOf(
            1 to listOf(line("5", "Praterstern S U", live(min(3)))),
            2 to listOf(line("5", "Praterstern", live(min(1))), line("5", "Westbahnhof", live(min(8)), platform = "2")),
        )
        // Listed the other way round: the distance decides, not the order.
        val m = Scene(now, listOf(far, near), times = times).model()
        assertEquals(listOf("Station 1", "Station 2"), m.nearby.map { it.name })
        assertEquals(listOf(listOf("5 Praterstern S U: 3 min"), listOf("5 Westbahnhof: 8 min")), m.nearby.map { it.reads() })
    }

    @Test
    fun aLineStarredAtTheFartherStationIsShownThereToo() {
        val near = stop(1, 100)
        val far = stop(2, 400)
        val times = mapOf(1 to listOf(line("5", "Praterstern", live(min(3)))), 2 to listOf(line("5", "Praterstern", live(min(9)))))
        val m = Scene(now, listOf(near, far), times = times, stars = listOf(star(far, "5", "Praterstern"))).model()
        assertEquals(listOf("Station 2"), m.mine.map { it.name })
        assertEquals(listOf("Station 1", "Station 2"), m.nearby.map { it.name })
        assertEquals(listOf(false, true), m.nearby.map { it.rows.single().starred })
        // Both are full cards, nothing is left out.
        assertTrue(m.nearby.all { it.hints.isEmpty() })
        // Without the star the farther station has nothing of its own: it is named, with the reason.
        val plain = Scene(now, listOf(near, far), times = times).model()
        assertEquals(listOf("Station 1"), plain.nearby.map { it.name })
        assertEquals("Auch in deiner Nähe, mit denselben Linien: Station 2" to "Also near you, with the same lines: Station 2", plain.nearbyNotes.single().inBoth())
    }

    /** What a card leaves out, it names, with the place where it is shown. */
    @Test
    fun aCardSaysWhereItsOtherLinesAre() {
        val stops = listOf(stop(1, 100, "Praterstern"), stop(2, 300, "Vivariumstraße"), stop(3, 500, "Mühlfeldgasse"))
        val times = mapOf(
            1 to listOf(line("5", "Praterstern", live(min(3))), line("O", "Raxstraße", live(min(4)))),
            2 to listOf(line("80A", "Schlachthausgasse U", live(min(5)))),
            3 to listOf(
                line("80A", "Schlachthausgasse", live(min(8))), line("O", "Raxstraße", live(min(9))), line("5", "Praterstern S U", live(min(9))),
                line("5", "Westbahnhof", live(min(7)), platform = "2"), line("80A", "Neu Marx", live(min(8)), platform = "2"),
            ),
        )
        val m = Scene(now, stops, times = times).model()
        assertEquals(listOf("5 Westbahnhof: 7 min", "80A Neu Marx: 8 min"), m.nearby[2].reads())
        // With the destination where the card shows the other direction of the same line.
        assertEquals(
            "5 Praterstern S U, O: siehe Praterstern · 80A Schlachthausgasse: siehe Vivariumstraße" to "5 Praterstern S U, O: see Praterstern · 80A Schlachthausgasse: see Vivariumstraße",
            m.nearby[2].hints.single().inBoth(),
        )
        assertTrue(m.nearby.take(2).all { it.hints.isEmpty() })
    }

    /** Where a line leaves decides, not how near the station is as a whole. */
    @Test
    fun aLineIsShownWhereItLeavesNearest() {
        val big = stop(1, 400, "Praterstern", platforms = listOf(north(50), north(600)))
        val small = stop(2, 200, "Vivariumstraße")
        val times = mapOf(1 to listOf(line("80A", "Neu Marx", live(min(9)), at = north(600)), line("U1", "Oberlaa", live(min(3)), at = north(50))), 2 to listOf(line("80A", "Neu Marx", live(min(8)), at = north(200))))
        val m = Scene(now, listOf(big, small), times = times).model()
        assertEquals(listOf("Praterstern", "Vivariumstraße"), m.nearby.map { it.name })
        assertEquals(listOf(listOf("U1 Oberlaa: 3 min"), listOf("80A Neu Marx: 8 min")), m.nearby.map { it.reads() })
        assertEquals("80A: siehe Vivariumstraße", m.nearby[0].hints.single().de())
    }

    @Test
    fun theEndOfTheListSaysThatThereAreMoreStations() {
        fun notes(n: Int) = Scene(now, (1..n).map { stop(it, it * 90) }).model().nearbyNotes.map { it.inBoth() }
        assertEquals(listOf("Nur 8 Stationen in deiner Nähe werden gezeigt, die Suche findet die anderen" to "Only 8 of the stations near you are shown, the search finds the others"), notes(11))
        assertTrue(notes(8).isEmpty())
    }

    /** When the nearest one has no more departures of a line, the next station may show it. */
    @Test
    fun aLineThatHasLeftTheNearestStationDoesNotHideTheOthers() {
        val times = mapOf(1 to listOf(line("5", "Praterstern", live(min(-2)))), 2 to listOf(line("5", "Praterstern", live(min(9)))))
        val m = Scene(now, listOf(stop(1, 100), stop(2, 400)), times = times).model()
        assertEquals(listOf("Station 2"), m.nearby.map { it.name })
        assertEquals("Derzeit keine Abfahrten gemeldet: Station 1" to "No departures reported right now: Station 1", m.nearbyNotes.single().inBoth())
    }

    /** From several platforms to the same place: one row, whatever leaves first comes first. */
    @Test
    fun aLineThatRunsFromTwoPlatformsIsOneRow() {
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4)), live(min(12)), platform = "1"), line("U1", "LEOPOLDAU", live(min(8)), platform = "2")))
        val row = Scene(now, listOf(stop(1, 50)), times = times).model().nearby.single().rows.single()
        assertEquals("U1 Leopoldau: 4 min, 8 min, 12 min", row.reads())
        assertNull(row.star.platform)
    }

    /** The operator names no direction, only the destination: a ring that reads the same both ways is one row too. */
    @Test
    fun twoDirectionsWithTheSameNameAreOneRowWithAllTimes() {
        val times = mapOf(1 to listOf(line("90A", "Ring", live(min(7)), platform = "2"), line("90A", "Ring", live(min(2)), platform = "1")))
        val m = Scene(now, listOf(stop(1, 50)), times = times).model()
        assertEquals(listOf("90A Ring: 2 min, 7 min"), m.nearby.single().reads())
        assertEquals(1, m.nearby.single().rows.map { it.key }.distinct().size)
    }

    /** Two stations may carry the same name; the number is the station. */
    @Test
    fun stationsWithTheSameNameStaySeparate() {
        val a = stop(1, 100, "Märzstraße")
        val b = stop(2, 200, "Märzstraße")
        val times = mapOf(1 to listOf(line("49", "Ring", live(min(3)))), 2 to listOf(line("9", "Gersthof", live(min(4)))))
        val m = Scene(now, listOf(a, b), times = times, stars = listOf(star(b, "9", "Gersthof"))).model()
        assertEquals(listOf("near-1", "near-2"), m.nearby.map { it.key })
        assertEquals(listOf(false, true), m.nearby.map { it.rows.single().starred })
        assertEquals("mine-2", m.mine.single().key)
    }

    @Test
    fun eightStationsWithTwelveLinesEach() {
        val stops = (1..8).map { stop(it, it * 100) }
        val times = stops.associate { s -> s.diva to (1..12).map { n -> line("$n${if (s.diva > 1) "A" else ""}", "Ziel ${s.diva}", live(min(20 + n)), live(min(40 + n))) } }
        val m = Scene(now, stops, times = times).model()
        assertEquals(8, m.nearby.size)
        assertTrue(m.nearby.all { it.rows.size == 12 })
        val keys = listOf(m.nearby, m.mine).flatten().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun noStationsAtAll() {
        val m = Scene(now).model()
        assertTrue(m.nearby.isEmpty() && m.mine.isEmpty() && m.ages.isEmpty() && m.nearbyNotes.isEmpty())
        assertNull(m.train)
        assertNull(m.asOf)
        assertNull(m.marksAge)
        // The sentence for this comes from the position, see PlaceNoticeTest.
        assertEquals("Keine Station im Umkreis von 1 km", PlaceNotice.of(io.github.memes4phil.oeffispotti.departures.place.Where.Known(north(0), 0), io.github.memes4phil.oeffispotti.departures.place.Refusal.NONE, false, 0)!!.title.de())
    }

    // ---------- nothing without a reason ----------

    /** Not in the answer means not answered yet, never "no departures". */
    @Test
    fun aStationWithoutAnAnswerIsLoading() {
        val s = listOf(stop(1, 100), stop(2, 200))
        val m = Scene(now, s, times = mapOf(1 to listOf(line("5", "Praterstern", live(min(3)))))).model()
        assertEquals("Lade Abfahrten …" to "Loading departures…", m.nearby[1].note!!.inBoth())
        assertTrue(m.nearbyNotes.isEmpty())
        val first = Scene(now, s, wl = SourceTimes()).model()
        assertEquals(listOf("Lade Abfahrten …", "Lade Abfahrten …"), first.nearby.map { it.note!!.de() })
        assertTrue(first.ages.isEmpty())
        // The operator does not answer: still not "no departures".
        val silent = Scene(now, s, wl = SourceTimes(TimesState.NO_ANSWER, nextAt = now + 12_000)).model()
        assertEquals("Noch keine Antwort" to "No answer yet", silent.nearby[0].note!!.inBoth())
        assertEquals(
            "Keine Antwort von Wiener Linien, keine Abfahrten bekannt · nächste Anfrage um 08:00:12" to
                "No answer from Wiener Linien, no departures known · next request at 08:00:12",
            silent.ages.single().text.inBoth(),
        )
        assertTrue(silent.ages.single().failing)
    }

    @Test
    fun aStationThatWasAnsweredWithoutDeparturesSaysSo() {
        val s = listOf(stop(1, 100), stop(2, 200))
        val m = Scene(now, s, times = mapOf(1 to emptyList(), 2 to emptyList())).model()
        assertTrue(m.nearby.isEmpty())
        assertEquals("Derzeit keine Abfahrten gemeldet: Station 1, Station 2", m.nearbyNotes.single().de())
        // With an old answer nobody knows what leaves now.
        val old = Scene(now, s, times = mapOf(1 to emptyList(), 2 to emptyList()), wl = SourceTimes(TimesState.STALE, now - 600_000)).model()
        assertEquals("Keine Abfahrten bekannt: Station 1, Station 2" to "No departures known: Station 1, Station 2", old.nearbyNotes.single().inBoth())
    }

    // ---------- honest about age ----------

    @Test
    fun clockTimesWhenTheAnswerIsOlderThanNinetySeconds() {
        val s = listOf(stop(1, 50))
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4)), timetable(min(12)))))
        fun at(ageMs: Long, state: TimesState = TimesState.FRESH) = Scene(now, s, times = times, wl = SourceTimes(state, now - ageMs)).model()
        assertEquals(listOf("U1 Leopoldau: 4 min, (12 min)"), at(90_000).nearby.single().reads())
        assertTrue(at(90_000).ages.isEmpty())
        // The screen's own clock decides, also when the state still says fresh.
        val old = at(90_001)
        assertEquals(listOf("U1 Leopoldau: 08:04, (08:12)"), old.nearby.single().reads())
        assertEquals("um 08:04" to "at 08:04", old.nearby.single().rows.single().times[0].spoken.inBoth())
        assertEquals(
            "Wiener Linien: Uhrzeiten mit Stand 07:58 bis zur nächsten Antwort" to "Wiener Linien: clock times as of 07:58 until the next answer",
            old.ages.single().text.inBoth(),
        )
        assertFalse(old.ages.single().failing)
        // No answer, but the last one is young: the minutes are still right.
        assertEquals(listOf("U1 Leopoldau: 4 min, (12 min)"), at(40_000, TimesState.NO_ANSWER).nearby.single().reads())
        assertTrue(at(40_000, TimesState.NO_ANSWER).ages.isEmpty())
        assertEquals("Keine Antwort von Wiener Linien, Uhrzeiten mit Stand 07:57", at(180_000, TimesState.NO_ANSWER).ages.single().text.de())
    }

    /** Wiener Linien did answer, but with "no data": that is neither "no answer" nor "nothing leaves". */
    @Test
    fun noDataIsCalledThat() {
        val s = listOf(stop(1, 50))
        fun at(answeredAt: Long?) = Scene(now, s, wl = SourceTimes(TimesState.NO_ANSWER, answeredAt, why = Departures.NO_DATA)).model()
        val never = at(null)
        assertEquals("Gerade keine Abfahrtsdaten von Wiener Linien" to "No departure data from Wiener Linien right now", never.ages.single().text.inBoth())
        assertFalse(never.ages.single().failing)
        assertEquals("Keine Abfahrten bekannt" to "No departures known", never.nearby.single().note!!.inBoth())
        assertEquals(
            "Gerade keine Abfahrtsdaten von Wiener Linien, Uhrzeiten mit Stand 07:57" to "No departure data from Wiener Linien right now, clock times as of 07:57",
            at(now - 180_000).ages.single().text.inBoth(),
        )
    }

    /** The phone's clock was set back by an hour: the answer looks young, the state knows better. */
    @Test
    fun clockTimesWhenTheStateSaysOld() {
        val s = SourceTimes(TimesState.STALE, answeredAt = now + 3_600_000)
        assertTrue(Departures.old(s, now))
        val m = Scene(now, listOf(stop(1, 50)), times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4))))), wl = s).model()
        assertEquals(listOf("U1 Leopoldau: 08:04"), m.nearby.single().reads())
        assertFalse(Departures.old(SourceTimes(TimesState.FRESH, now), now))
    }

    @Test
    fun clockTimesAfterARefusalHoweverYoung() {
        val s = listOf(stop(1, 50))
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4)))))
        val m = Scene(now, s, times = times, wl = SourceTimes(TimesState.REFUSED, now - 20_000)).model()
        assertEquals(listOf("U1 Leopoldau: 08:04"), m.nearby.single().reads())
        assertEquals(
            "Letzte Anfrage an Wiener Linien abgelehnt, Uhrzeiten mit Stand 07:59" to "Wiener Linien refused the last request, clock times as of 07:59",
            m.ages.single().text.inBoth(),
        )
        val never = Scene(now, s, wl = SourceTimes(TimesState.REFUSED)).model()
        assertEquals(
            "Anfrage an Wiener Linien abgelehnt, keine Abfahrten bekannt" to "Wiener Linien refused the request, no departures known",
            never.ages.single().text.inBoth(),
        )
    }

    private val hbf = TrainStation("Hauptbahnhof", north(600))

    private fun train(line: String, towards: String, vararg d: Departure) = line(line, towards, *d, platform = "3", operator = Operator.OEBB)

    @Test
    fun wienerLinienAndTrainsAgeSeparately() {
        val s = listOf(stop(1, 50))
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(14)))))
        val m = Scene(
            now, s, listOf(hbf), times, trainTimes = listOf(train("S1", "Gänserndorf", live(min(20)))), train = SourceTimes(TimesState.REFUSED, now - 120_000),
        ).model()
        assertEquals(listOf("U1 Leopoldau: 14 min"), m.nearby.single().reads())
        assertTrue(m.ages.isEmpty())
        assertEquals(listOf("S1 Gänserndorf: 08:20"), m.train!!.reads())
        assertEquals("Letzte Anfrage an ÖBB abgelehnt, Uhrzeiten mit Stand 07:58", m.trainAge!!.text.de())
        assertEquals("Wiener Linien: Stand 07:59:50 · ÖBB: Stand 07:58:00" to "Wiener Linien: as of 07:59:50 · ÖBB: as of 07:58:00", m.asOf!!.inBoth())
    }

    // ---------- trains ----------

    @Test
    fun theNearestTrainStationIsABlockOfItsOwn() {
        val farther = TrainStation("Meidling", north(1_500))
        val m = Scene(now, listOf(stop(1, 50)), listOf(farther, hbf), trainTimes = listOf(train("S1", "Gänserndorf", live(min(12))), train("REX3", "Znojmo", timetable(min(16))))).model()
        assertEquals("Hauptbahnhof", m.train!!.name)
        assertEquals("600 m · ~10 min zu Fuß", m.train.meta!!.de())
        assertEquals(listOf("REX3 Znojmo: (16 min)", "S1 Gänserndorf: 12 min"), m.train.reads())
        assertTrue(m.hasTimetable)
        // Trains are still on their way: loading, not "no departures". The answer for another station does not count.
        assertEquals("Lade Abfahrten …", Scene(now, emptyList(), listOf(hbf)).model().train!!.note!!.de())
        val scene = Scene(now, emptyList(), listOf(hbf))
        val other = TimesSnapshot(trainStation = farther, trains = listOf(train("S1", "Gänserndorf", live(min(12)))), train = SourceTimes(TimesState.FRESH, now))
        val moved = Departures.build(other, scene.plan, scene.index, Here(HERE), emptyList(), emptyMap(), emptyMap(), null, now, Lang.DE)
        assertTrue(moved.train!!.rows.isEmpty())
        assertEquals("Lade Abfahrten …", moved.train.note!!.de())
        val changing = Scene(now, emptyList(), listOf(hbf), trainTimes = emptyList(), train = SourceTimes(TimesState.LOADING, now - 30_000)).model()
        assertEquals("Lade Abfahrten …", changing.train!!.note!!.de())
        assertEquals("Derzeit keine Abfahrten gemeldet", Scene(now, emptyList(), listOf(hbf), trainTimes = emptyList()).model().train!!.note!!.de())
    }

    /** ÖBB names no lines in its messages: a train without a mark must not look undisturbed. */
    @Test
    fun theTrainBlockSaysThatThereAreNoMarks() {
        val says = "Für Züge gibt es hier keine Störungszeichen, siehe Aktuell" to "No disruption marks for trains here, see Now"
        val times = listOf(train("S1", "Gänserndorf", live(min(12))))
        val stars = listOf(star(hbf, "S1", "Gänserndorf"))
        val m = Scene(now, listOf(stop(1, 50)), listOf(hbf), trainTimes = times, stars = stars).model()
        assertEquals(listOf(says), m.train!!.hints.map { it.inBoth() })
        assertTrue("once is enough", m.mine.single().hints.isEmpty())
        assertTrue(m.nearby.single().hints.isEmpty())
        // Without a position there is no train block: the starred train says it itself.
        val alone = Scene(now, emptyList(), listOf(hbf), trainTimes = times, stars = stars, at = null).model()
        assertNull(alone.train)
        assertEquals(listOf(says), alone.mine.single().hints.map { it.inBoth() })
    }

    @Test
    fun aStarredTrainShowsItsTimesAlthoughAnotherStationIsNearer() {
        val nearer = TrainStation("Breitensee", north(300))
        val ottakring = TrainStation("Ottakring", north(1_400))
        val m = Scene(now, emptyList(), listOf(nearer, ottakring), trainTimes = listOf(train("S45", "Handelskai", live(min(20)))), stars = listOf(star(ottakring, "S45", "Handelskai"))).model()
        assertEquals(listOf("S45 Handelskai: 20 min"), m.mine.single().reads())
        assertEquals("Ottakring", m.train!!.name)
        assertEquals(
            "Näher: Breitensee. Abgefragt wird nur ein Bahnhof." to "Nearer: Breitensee. Only one train station is asked.",
            m.train.hints.first().inBoth(),
        )
    }

    /** ÖBB answered, so it is no refusal: the station has no train stop in its timetable. */
    @Test
    fun aStationThatTheOperatorDoesNotKnow() {
        val m = Scene(now, emptyList(), listOf(hbf), trainTimes = emptyList(), train = SourceTimes(TimesState.REFUSED, why = Departures.NO_STATION)).model()
        assertEquals("ÖBB kennt hier keinen Zughalt" to "ÖBB knows no train stop here", m.trainAge!!.text.inBoth())
        assertFalse(m.trainAge.failing)
        assertEquals("Keine Abfahrten bekannt", m.train!!.note!!.de())
    }

    // ---------- starred lines ----------

    @Test
    fun starredLinesComeFirstNearestStationFirst() {
        val a = stop(1, 700)
        val b = stop(2, 150)
        val times = mapOf(1 to listOf(line("13A", "Alser Straße", live(min(20)))), 2 to listOf(line("U3", "Ottakring", live(min(5))), line("U3", "Simmering", live(min(6)), platform = "2")))
        val m = Scene(now, listOf(a, b), times = times, stars = listOf(star(a, "13A", "Alser Straße"), star(b, "U3", "Simmering", "2"))).model()
        assertEquals(listOf("Station 2", "Station 1"), m.mine.map { it.name })
        assertEquals(listOf(listOf("U3 Simmering: 6 min"), listOf("13A Alser Straße: 20 min")), m.mine.map { it.reads() })
        assertNull(m.mineNote)
        assertFalse(m.starHint)
    }

    /** The destination on the sign changes from trip to trip; the star stays with its line and platform. */
    @Test
    fun aStarSurvivesAChangedLastStop() {
        val s = stop(1, 50)
        val o = star(s, "O", "Raxstraße", "2")
        fun mine(vararg rows: LineTimes, stars: List<Star> = listOf(o)) =
            Scene(now, listOf(s), times = mapOf(1 to rows.toList()), stars = stars).model()
        // As always, then the evening: the real destination is shown, and the star is the same one.
        assertEquals(listOf("O Raxstraße: 3 min"), mine(line("O", "Raxstraße", live(min(3)), platform = "2")).mine.single().reads())
        val evening = mine(line("O", "Quellenplatz", live(min(3)), platform = "2"), line("O", "Bruno-Marek-Allee", live(min(4)), platform = "1"))
        assertEquals(listOf("O Quellenplatz: 3 min"), evening.mine.single().reads())
        assertEquals(o, evening.mine.single().rows.single().star)
        assertEquals(listOf(false, true), evening.nearby.single().rows.map { it.starred })
        // Both at once: whatever leaves next in that direction comes first.
        assertEquals(listOf("O Quellenplatz: 3 min", "O Raxstraße: 9 min"), mine(line("O", "Quellenplatz", live(min(3)), platform = "2"), line("O", "Raxstraße", live(min(9)), platform = "2")).mine.single().reads())
        // Nothing from that platform: the line stays, with the reason.
        val none = mine(line("O", "Bruno-Marek-Allee", live(min(4)), platform = "1"))
        assertEquals(listOf("O Raxstraße: Derzeit keine Abfahrten gemeldet"), none.mine.single().reads())
        assertEquals("O Richtung Raxstraße: Derzeit keine Abfahrten gemeldet" to "O towards Raxstraße: No departures reported right now", none.mine.single().rows.single().spoken.inBoth())
        // Both destinations starred, one of them not running: the one that runs, not twice and without an empty row.
        val both = mine(line("O", "Quellenplatz", live(min(3)), platform = "2"), stars = listOf(o, star(s, "O", "Quellenplatz", "2")))
        assertEquals(listOf("O Quellenplatz: 3 min"), both.mine.single().reads())
    }

    @Test
    fun withoutALocationTheStarredLinesAreShownWithoutDistances() {
        val a = stop(1, 5_000)
        val m = Scene(now, listOf(a), at = null, times = mapOf(1 to listOf(line("U6", "Siebenhirten", live(min(2))))), stars = listOf(star(a, "U6", "Siebenhirten"))).model()
        assertEquals(listOf("U6 Siebenhirten: 2 min"), m.mine.single().reads())
        assertNull(m.mine.single().meta)
        assertTrue(m.nearby.isEmpty())
        assertNull(m.train)
    }

    @Test
    fun starredLinesFarAwayGiveWayButNotSilently() {
        val here = stop(1, 100)
        val home = stop(2, 6_000)
        val stars = listOf(star(home, "U6", "Siebenhirten"))
        val m = Scene(now, listOf(here, home), times = mapOf(1 to emptyList()), stars = stars).model()
        assertTrue(m.mine.isEmpty())
        assertEquals("Keine deiner Linien fährt hier in der Nähe ab." to "None of your lines leaves near here.", m.mineNote!!.inBoth())
        // With no station near the user they are all there is.
        val alone = Scene(now, listOf(home), times = mapOf(2 to listOf(line("U6", "Siebenhirten", live(min(2)), live(min(99))))), stars = stars).model()
        assertEquals(listOf("U6 Siebenhirten: -2 min, 09:39"), alone.mine.single().reads())
        assertEquals("6,0 km · ~98 min zu Fuß", alone.mine.single().meta!!.de())
    }

    @Test
    fun someStarredLinesFarAwayAreCounted() {
        val here = stop(1, 100)
        val home = stop(2, 6_000)
        fun note(vararg far: Star) = Scene(now, listOf(here, home), times = mapOf(1 to emptyList()), stars = listOf(star(here, "U1", "Oberlaa")) + far).model().mineNote?.inBoth()
        assertNull(note())
        assertEquals("1 weitere deiner Linien fährt weiter entfernt ab" to "1 more of your lines leaves farther away", note(star(home, "U6", "Siebenhirten")))
        assertEquals(
            "2 weitere deiner Linien fahren weiter entfernt ab" to "2 more of your lines leave farther away",
            note(star(home, "U6", "Siebenhirten"), star(home, "U6", "Floridsdorf", "2")),
        )
    }

    /** The next one to leave comes first, also when an earlier one has left meanwhile. */
    @Test
    fun theDestinationsOfAStarAreSortedByWhatStillComes() {
        val s = stop(1, 50)
        val times = mapOf(1 to listOf(line("U2", "Seestadt", live(min(-1)), live(min(9)), platform = "2"), line("U2", "Aspernstraße", live(min(4)), platform = "2")))
        val m = Scene(now, listOf(s), times = times, stars = listOf(star(s, "U2", "Seestadt", "2"))).model()
        assertEquals(listOf("U2 Aspernstraße: 4 min", "U2 Seestadt: 9 min"), m.mine.single().reads())
    }

    /** A star keeps only the station's point; the list knows that one platform of it is near. */
    @Test
    fun aStarredStationIsMeasuredToItsPlatforms() {
        val wide = stop(2, 2_300, "Hauptbahnhof", platforms = listOf(north(1_900), north(2_400)))
        val stars = listOf(star(wide, "U1", "Oberlaa"))
        val m = Scene(now, listOf(stop(1, 100), wide), times = mapOf(1 to emptyList(), 2 to listOf(line("U1", "Oberlaa", live(min(40))))), stars = stars).model()
        assertEquals("1,9 km · ~31 min zu Fuß", m.mine.single().meta!!.de())
        assertNull(m.mineNote)
        // Until the list is loaded its own point has to do.
        val plan = StationPlan.of(null, HERE, stars, null)
        val before = Departures.build(TimesSnapshot(), plan, null, Here(HERE), stars, emptyMap(), emptyMap(), null, now, Lang.DE)
        assertEquals("2,3 km · ~38 min zu Fuß", before.mine.single().meta!!.de())
    }

    /** Both directions from one platform during works: the star stays with its own. */
    @Test
    fun aStarStaysWithItsDirectionWhenBothShareAPlatform() {
        val s = stop(1, 50)
        val times = mapOf(1 to listOf(line("U4", "Hütteldorf", live(min(3)), direction = "H"), line("U4", "Heiligenstadt", live(min(4)), direction = "R")))
        val m = Scene(now, listOf(s), times = times, stars = listOf(star(s, "U4", "Schönbrunn", "1", "H"))).model()
        assertEquals(listOf("U4 Hütteldorf: 3 min"), m.mine.single().reads())
        assertEquals(mapOf("Hütteldorf" to true, "Heiligenstadt" to false), m.nearby.single().rows.associate { it.towards to it.starred })
    }

    @Test
    fun aTapOnARowEmptiesItHoweverManyStarsCoverIt() {
        val s = stop(1, 50)
        val times = mapOf(1 to listOf(line("U2", "Seestadt", live(min(9)), platform = "2"), line("U2", "Aspernstraße", live(min(4)), platform = "2")))
        val stars = listOf(star(s, "U2", "Seestadt", "2"), star(s, "U2", "Aspernstraße", "2"))
        val m = Scene(now, listOf(s), times = times, stars = stars).model()
        // Every destination once, although both stars cover both.
        assertEquals(listOf("U2 Aspernstraße: 4 min", "U2 Seestadt: 9 min"), m.mine.single().reads())
        for (row in m.mine.single().rows + m.nearby.single().rows) {
            val after = Scene(now, listOf(s), times = times, stars = Stars.tap(stars, row.star, row.covering)).model()
            assertTrue(after.nearby.single().rows.none { it.key == row.key && it.starred })
        }
    }

    @Test
    fun aStarredStationThatDidNotFitIsNamed() {
        val stops = (1..9).map { stop(it, 3_000 + it) }
        val m = Scene(now, emptyList(), at = null, stars = stops.map { star(it, "1", "Prater") } + star(hbf, "S1", "Mödling") + star(TrainStation("Meidling", north(1)), "S2", "Mistelbach")).model()
        assertEquals(11, m.mine.size)
        val notes = m.mine.map { it.rows.single().note!!.de() }
        assertEquals(List(8) { "Lade Abfahrten …" } + "Nicht abgefragt: In eine Anfrage passen 8 Stationen und 1 Bahnhof" + "Lade Abfahrten …" + "Nicht abgefragt: In eine Anfrage passen 8 Stationen und 1 Bahnhof", notes)
        assertEquals("Not asked: one request holds 8 stations and 1 train station", m.mine[8].rows.single().note!!.en())
    }

    @Test
    fun theAgeOfTheTrainsStandsAtTheTopWhenAStarredTrainDoes() {
        val m = Scene(now, emptyList(), listOf(hbf), trainTimes = listOf(train("S1", "Mödling", live(min(20)))), train = SourceTimes(TimesState.NO_ANSWER, now - 200_000), stars = listOf(star(hbf, "S1", "Mödling"))).model()
        assertEquals(listOf("S1 Mödling: 08:20"), m.mine.single().reads())
        assertEquals("Keine Antwort von ÖBB, Uhrzeiten mit Stand 07:56", m.ages.single().text.de())
        assertNull(m.trainAge)
    }

    @Test
    fun theHintForTheFirstStar() {
        val s = stop(1, 50)
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4)))))
        assertTrue(Scene(now, listOf(s), times = times).model().starHint)
        assertFalse(Scene(now, listOf(s)).model().starHint)
        assertFalse(Scene(now, listOf(s), times = times, stars = listOf(star(s, "U1", "Leopoldau"))).model().starHint)
    }

    // ---------- the searched station ----------

    @Test
    fun theSearchedStationIsFirstWithAllItsLinesAndNotTwice() {
        val near = stop(1, 100)
        val also = stop(2, 300)
        val times = mapOf(1 to listOf(line("5", "Praterstern", live(min(3)))), 2 to listOf(line("5", "Praterstern", live(min(9))), line("2", "Dornbach", live(min(10)))))
        val m = Scene(now, listOf(near, also), times = times, picked = also).model()
        assertEquals(listOf("2 Dornbach: 10 min", "5 Praterstern: 9 min"), m.picked!!.reads())
        assertEquals(listOf("Station 1"), m.nearby.map { it.name })
        // Far away and without a position it works the same.
        val far = stop(3, 9_000)
        val alone = Scene(now, listOf(near, far), at = null, times = mapOf(3 to listOf(line("U1", "Oberlaa", live(min(1))))), picked = far).model()
        assertEquals(listOf("U1 Oberlaa: 1 min"), alone.picked!!.reads())
        assertNull(alone.picked.meta)
        assertEquals("Lade Abfahrten …", Scene(now, listOf(far), at = null, picked = far).model().picked!!.note!!.de())
        assertEquals("Derzeit keine Abfahrten gemeldet", Scene(now, listOf(far), at = null, times = mapOf(3 to emptyList()), picked = far).model().picked!!.note!!.de())
    }

    /** People look up where they will change: how far it is from here does not matter for that. */
    @Test
    fun theSearchedStationIsNeverDimmed() {
        val far = stop(3, 5_000, platforms = listOf(north(5_000), north(5_400)))
        val times = mapOf(3 to listOf(line("U1", "Oberlaa", live(now), at = north(5_400))), 1 to listOf(line("5", "Ring", live(now))))
        val m = Scene(now, listOf(stop(1, 300), far), times = times, picked = far).model()
        assertEquals(listOf("U1 Oberlaa: jetzt"), m.picked!!.reads())
        assertNull(m.picked.rows.single().way)
        assertEquals("5,0 km · ~82 min zu Fuß", m.picked.meta!!.de())
        assertEquals(listOf("5 Ring: -jetzt"), m.nearby.single().reads())
    }

    /** The search knows no trains; who looks for a train station is told so. */
    @Test
    fun theSearchSaysWhatItKnows() = assertEquals(
        "Keine Station der Wiener Linien mit diesem Namen. Züge erscheinen nur für den nächstgelegenen Bahnhof." to
            "No Wiener Linien station with this name. Trains appear only for the nearest train station.",
        UiText.res(R.string.dep_search_none).inBoth(),
    )

    // ---------- disruptions ----------

    private fun row(
        id: String, severity: Severity, operator: Operator, vararg ids: String, kind: Kind = Kind.LINE, lines: List<String> = emptyList(), title: String = id,
        status: Status = Status.ACTIVE, until: Long? = null, stops: List<Int> = emptyList(),
    ) = BoardRow(
        rowId = id, incidentIds = ids.toList().ifEmpty { listOf(id) }, operator = operator, kind = kind, lines = lines.map { LineRef(null, it, null) }, title = title, severity = severity,
        effect = Effect.UNKNOWN_EFFECT, effectRule = null, status = status, scope = Scope.LOCAL, since = null,
        expectedEnd = if (until == null) ExpectedEnd.UNKNOWN else ExpectedEnd(ExpectedEndKind.AT, until, Precision.MINUTE, "text", null),
        displayUntil = null, stopCount = stops.size, firstSeenKind = FirstSeenKind.LIVE, stops = stops,
    )

    private fun board(rows: List<BoardRow>, planned: List<BoardRow> = emptyList(), vararg status: LineStatus, long: List<BoardRow> = emptyList()) = BoardModel(
        asOf = now, hiddenCount = 0, allFresh = true, lineStatus = status.toList(),
        sections = SectionId.entries.map { id -> BoardSection(id, 0, when (id) {
            SectionId.NOW -> rows
            SectionId.PLANNED -> planned
            SectionId.LONG_RUNNING -> long
            SectionId.FACILITIES -> emptyList()
        }, emptyList()) },
    )

    private fun status(line: String, worst: Severity, vararg ids: String) = LineStatus(LineRef(null, line, null), worst, ids.toList())

    @Test
    fun aDisruptedLineCarriesTheMarkOfItsWorstIncident() {
        val b = board(
            listOf(row("severe", Severity.SEVERE, Operator.WL), row("small", Severity.INFO, Operator.WL)), listOf(row("works", Severity.WARNING, Operator.WL)),
            status("U1", Severity.SEVERE, "severe", "small"), status("5", Severity.WARNING, "works"),
        )
        val times = mapOf(1 to listOf(line("U1", "Leopoldau", live(min(4))), line("5", "Praterstern", live(min(5))), line("O", "Raxstraße", live(min(6)))))
        val m = Scene(now, listOf(stop(1, 50)), times = times, board = b).model()
        assertEquals(listOf(Mark(Severity.SEVERE, "severe"), Mark(Severity.WARNING, "works"), null), m.nearby.single().rows.map { it.mark })
        // A starred line shows it too, even without departures.
        val s = stop(1, 50)
        assertEquals(Mark(Severity.SEVERE, "severe"), Scene(now, listOf(s), board = b, stars = listOf(star(s, "U1", "Leopoldau"))).model().mine.single().rows.single().mark)
    }

    @Test
    fun theMarkBelongsToOneOperatorAndToThisLine() {
        // The status lists a name once for both operators; one row can stand for several lines.
        val b = board(
            listOf(row("oebb", Severity.SEVERE, Operator.OEBB), row("fold", Severity.WARNING, Operator.WL, "a", "b")), emptyList(),
            status("2", Severity.SEVERE, "oebb", "b"), status("5", Severity.INFO, "a"),
        )
        val marks = Departures.marks(b)
        assertEquals(Mark(Severity.SEVERE, "oebb"), marks[Operator.OEBB to "2"])
        assertEquals(Mark(Severity.WARNING, "b"), marks[Operator.WL to "2"])
        assertEquals(Mark(Severity.INFO, "a"), marks[Operator.WL to "5"])
        assertNull(marks[Operator.OEBB to "5"])
        assertTrue(Departures.marks(null).isEmpty())
    }

    private fun health(id: SourceId, okAt: Long, outcome: String = "OK", partial: List<String> = emptyList()) = SourceHealth(
        source = id, lastAttemptAt = now, lastOkAt = okAt, outcome = outcome, why = "", consecutiveFails = 0, down = false, partial = partial, itemCount = 1, nextAllowedAt = 0, lastHours = emptyList(),
    )

    /** Works that have been going on for months: on the board they are folded away, the line carries its mark. */
    @Test
    fun longRunningWorksMarkTheirLinesToo() {
        val long = listOf(
            row("trunk", Severity.WARNING, Operator.WL, lines = listOf("U4", "5")), row("later", Severity.SEVERE, Operator.WL, lines = listOf("O"), status = Status.PLANNED),
            row("sign", Severity.INFO, Operator.WL, lines = listOf("2")), row("same", Severity.WARNING, Operator.WL, lines = listOf("1")),
        )
        val b = board(
            listOf(row("crash", Severity.SEVERE, Operator.WL), row("small", Severity.INFO, Operator.WL), row("now", Severity.WARNING, Operator.WL)), emptyList(),
            status("2", Severity.SEVERE, "crash"), status("5", Severity.INFO, "small"), status("1", Severity.WARNING, "now"), long = long,
        )
        val marks = Departures.marks(b)
        assertEquals(Mark(Severity.WARNING, "trunk"), marks[Operator.WL to "U4"])
        assertEquals("the worse of the two", Mark(Severity.WARNING, "trunk"), marks[Operator.WL to "5"])
        assertEquals(Mark(Severity.SEVERE, "crash"), marks[Operator.WL to "2"])
        assertEquals("what is new goes first", Mark(Severity.WARNING, "now"), marks[Operator.WL to "1"])
        assertNull("not begun yet", marks[Operator.WL to "O"])
    }

    /** "Kein Halt" concerns platforms, not lines: it stands in the card of the station, in the operator's words. */
    @Test
    fun noticesForAStopStandInTheCardOfTheirStation() {
        val b = board(
            listOf(row("stop", Severity.WARNING, Operator.WL, kind = Kind.STOP, title = "Kein Halt", until = vienna("2026-12-17T22:30:00"), stops = listOf(17, 47))), emptyList(),
            long = listOf(
                row("works", Severity.INFO, Operator.WL, kind = Kind.STOP, title = "Sperre Bahnsteig Richtung Floridsdorf", stops = listOf(4644, 9999)),
                row("later", Severity.INFO, Operator.WL, kind = Kind.STOP, title = "Kein Halt", status = Status.PLANNED, stops = listOf(17)),
                row("line", Severity.INFO, Operator.WL, title = "U6: Bauarbeiten", stops = listOf(17)),
            ),
        )
        val small = stop(1, 100, "Börse", platforms = listOf(north(90), north(110)))
        val big = stop(2, 300, "Längenfeldgasse", platforms = listOf(north(290), north(300), north(310)))
        val stopIds = mapOf(17 to 1, 47 to 1, 4644 to 2)
        val times = mapOf(1 to listOf(line("1", "Prater", live(min(5)))), 2 to listOf(line("U6", "Siebenhirten", live(min(6)))))
        fun scene(times: Map<Int, List<LineTimes>>, stars: List<Star> = emptyList(), picked: Stop? = null) =
            Scene(now, listOf(small, big), times = times, board = b, stopIds = stopIds, stars = stars, picked = picked).model()
        val m = scene(times)
        // Both platforms are the whole stop; at the big station it is one of three.
        assertEquals("Kein Halt · bis ca. 22:30" to "Kein Halt · until about 22:30", m.nearby[0].notices.single().text.inBoth())
        assertEquals(Mark(Severity.WARNING, "stop"), m.nearby[0].notices.single().mark)
        assertEquals("An 1 Haltepunkt: Sperre Bahnsteig Richtung Floridsdorf" to "At 1 platform: Sperre Bahnsteig Richtung Floridsdorf", m.nearby[1].notices.single().text.inBoth())
        // The lines there are not marked for it.
        assertTrue(m.nearby.flatMap { it.rows }.all { it.mark == null })
        // Nothing leaves because of it: the card comes all the same, with the reason.
        val closed = scene(mapOf(1 to emptyList(), 2 to times.getValue(2)))
        assertEquals("Derzeit keine Abfahrten gemeldet", closed.nearby[0].note!!.de())
        assertEquals(1, closed.nearby[0].notices.size)
        assertTrue(closed.nearbyNotes.isEmpty())
        // Also with the starred line and at the searched station.
        assertEquals(1, scene(times, stars = listOf(star(small, "1", "Prater"))).mine.single().notices.size)
        assertEquals(1, scene(times, picked = small).picked!!.notices.size)
    }

    @Test
    fun withoutStopNumbersThereAreNoNotices() {
        fun b(vararg stops: Int) = board(listOf(row("stop", Severity.WARNING, Operator.WL, kind = Kind.STOP, stops = stops.toList())))
        assertTrue(Departures.stopMessages(b(17), FakeIndex(listOf(stop(1, 100)))).isEmpty())
        assertTrue(Departures.stopMessages(b(), FakeIndex(listOf(stop(1, 100)), stopIds = mapOf(17 to 1))).isEmpty())
        assertTrue(Departures.stopMessages(null, FakeIndex(emptyList())).isEmpty())
        assertTrue(Departures.stopMessages(b(17), null).isEmpty())
        // How many platforms a station has may be unknown: then only the number that is concerned is said.
        val m = Scene(now, listOf(stop(1, 100)), times = mapOf(1 to emptyList()), board = b(17, 47), stopIds = mapOf(17 to 1, 47 to 1)).model()
        assertEquals("An 2 Haltepunkten: stop" to "At 2 platforms: stop", m.nearby.single().notices.single().text.inBoth())
    }

    /** Old disruption data: a line without a mark must not look undisturbed. */
    @Test
    fun oldDisruptionDataIsSaidInOneLine() {
        fun says(wl: SourceHealth) = Departures.marksAge(listOf(wl), now, Lang.DE)?.de() to Departures.marksAge(listOf(wl), now, Lang.EN)?.en()
        assertEquals(null to null, says(health(SourceId.WL, now - 150_000)))
        assertEquals("Störungszeichen mit Stand 07:40" to "Disruption marks as of 07:40", says(health(SourceId.WL, vienna("2026-12-17T07:40:00"))))
        assertEquals("Störungszeichen mit Stand 16.12. 22:40" to "Disruption marks as of 16 Dec 22:40", says(health(SourceId.WL, vienna("2026-12-16T22:40:00"))))
        assertEquals("Störungszeichen mit Stand 07:59" to "Disruption marks as of 07:59", says(health(SourceId.WL, now - 30_000, "REFUSED")))
        assertEquals("Noch keine Störungsdaten" to "No disruption data yet", says(health(SourceId.WL, 0, "NONE")))
        assertEquals(
            "Unvollständige Störungsdaten von Wiener Linien" to "Disruption data from Wiener Linien is incomplete",
            says(health(SourceId.WL, now - 10_000, "PARTIAL", listOf("stoerungkurz"))),
        )
        assertNull(Departures.marksAge(null, now, Lang.DE))
        // Trains have no marks, so old ÖBB messages say nothing here.
        val oebbOld = listOf(health(SourceId.WL, now - 10_000), health(SourceId.OEBB, now - 3_600_000))
        assertNull(Scene(now, listOf(stop(1, 50)), listOf(hbf), health = oebbOld).model().marksAge)
        assertNotNull(Scene(now, listOf(stop(1, 50)), health = listOf(health(SourceId.WL, now - 3_600_000))).model().marksAge)
    }

    // ---------- pull to refresh ----------

    @Test
    fun aPullSaysWhoHasToWait() {
        val scene = Scene(now, listOf(stop(1, 50)), listOf(hbf))
        val pulled = now - 1_000
        val s = TimesSnapshot(wl = SourceTimes(TimesState.FRESH, now - 8_000, nextAt = now + 7_000), train = SourceTimes(TimesState.FRESH, now - 500, nextAt = now + 59_000))
        // The trains have answered since the pull.
        assertEquals(listOf(SourceId.WL to now + 7_000), Departures.waits(s, scene.plan, pulled, now))
        assertTrue(Departures.waits(s, scene.plan, pulled, now + 7_000).isEmpty())
        assertTrue(Departures.waits(s, StationPlan.of(null, null, emptyList(), null), pulled, now).isEmpty())
    }

    // ---------- the recorded answer ----------

    /** Eight stations around the Praterstern, asked at 23:00:20 on 2026-12-16; four had departures. */
    @Test
    fun theRecordedAnswerAtThePraterstern() {
        val at = RecordedMonitor.SERVER_TIME
        val praterstern = stop(60201040, 60, "Praterstern")
        val stops = listOf(praterstern, stop(60200899, 420, "Mühlfeldgasse"), stop(60201875, 450, "Kleine Stadtgutgasse"), stop(60201427, 500, "Vivariumstraße"), stop(60201848, 600, "Lassallestraße"))
        val scene = Scene(at, stops, times = RecordedMonitor.stops, wl = SourceTimes(TimesState.FRESH, at), stars = listOf(star(praterstern, "O", "Quellenplatz", "2")))
        val m = scene.model()
        assertEquals(
            listOf(
                "U1 Alaudagasse: 13 min, 26 min, 41 min", "U1 Leopoldau: jetzt, 8 min, 16 min", "U1 Oberlaa: 4 min, 19 min, 34 min",
                "U2 Aspernstraße: 5 min, 19 min, 34 min", "U2 Karlsplatz: jetzt, 6 min, 14 min", "U2 Seestadt: 12 min, 27 min, 42 min",
                "5 Westbahnhof S U: 4 min, 19 min, 34 min", "5B Bhf. Heiligenstadt S U: 3 min, 18 min, 33 min", "80A Schlachthausgasse U: jetzt, 15 min, 30 min",
                "O Bruno-Marek-Allee: 9 min, 24 min, (39 min)", "O Quellenplatz: (45 min), (00:01)", "O Raxstraße: 1 min, 15 min, (30 min)",
            ),
            m.nearby[0].reads(),
        )
        // The line O and the 80A are left to the Praterstern; the 5 and the 5B only run the other way there.
        assertEquals(listOf("5 Praterstern S U: 9 min, 25 min, (40 min)"), m.nearby[1].reads())
        assertEquals(listOf("5B Praterstern S U: 12 min, (25 min), (40 min)"), m.nearby[2].reads())
        assertEquals(3, m.nearby.size)
        assertEquals(listOf("O: siehe Praterstern"), m.nearby[1].hints.map { it.de() })
        assertEquals(listOf("Derzeit keine Abfahrten gemeldet: Lassallestraße", "Auch in deiner Nähe, mit denselben Linien: Vivariumstraße"), m.nearbyNotes.map { it.de() })
        // The last trams of the evening end earlier: the star shows both destinations, the next tram first, across midnight too.
        assertEquals(listOf("O Raxstraße: 1 min, 15 min, (30 min)", "O Quellenplatz: (45 min), (00:01)"), m.mine.single().reads())
        // Starred by day with a destination that no train has now: everything in that direction.
        val day = Scene(at, stops, times = RecordedMonitor.stops, wl = SourceTimes(TimesState.FRESH, at), stars = listOf(star(praterstern, "U2", "Hausfeldstraße", "2"))).model()
        assertEquals(listOf("U2 Aspernstraße: 5 min, 19 min, 34 min", "U2 Seestadt: 12 min, 27 min, 42 min"), day.mine.single().reads())
        // 40 s later, without a new answer: what left is gone.
        val later = Scene(at + 40_000, stops, times = RecordedMonitor.stops, wl = SourceTimes(TimesState.FRESH, at)).model()
        assertEquals("U1 Leopoldau: 7 min, 15 min, 23 min", later.nearby[0].reads().first { it.startsWith("U1 Leopoldau") })
    }
}
