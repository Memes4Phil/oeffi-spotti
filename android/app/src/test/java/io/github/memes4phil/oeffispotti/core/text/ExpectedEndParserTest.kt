package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.VIENNA
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.Precision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpectedEndParserTest {
    private val zone = VIENNA

    @Test
    fun wienerLinienTimesAreReadWithTheirOffset() {
        assertEquals(at("2026-12-12T16:15:00"), SourceTime.wl("2026-12-12T16:15:00.000+0100"))
        assertEquals(at("2026-07-13T13:56:00"), SourceTime.wl("2026-07-13T13:56:00.000+0200"))
        assertNull(SourceTime.wl(null))
        assertNull(SourceTime.wl(""))
        assertNull(SourceTime.wl("13.12.2026 20:45"))
    }

    @Test
    fun railwayDatesAreLocalTime() {
        assertEquals(at("2026-12-12T23:15:00"), SourceTime.him("20261212", "231500", zone))
        // Summer time is taken from the zone, not from a fixed offset.
        assertEquals(at("2026-09-14T00:00:00"), SourceTime.him("20260914", "000000", zone))
        assertEquals(at("2026-12-12T00:00:00"), SourceTime.him("20261212", null, zone))
        assertNull(SourceTime.him(null, "120000", zone))
        assertNull(SourceTime.him("2026-12", "120000", zone))
    }

    @Test
    fun stampAndIsoFormats() {
        val t = at("2026-12-12T21:23:18.482")
        assertEquals("20261212T202318Z", SourceTime.stamp(t))
        assertEquals("2026-12-12T21:23:18.482+01:00", SourceTime.iso(t, zone))
        assertEquals("2026-07-13T13:56:00.000+02:00", SourceTime.iso(at("2026-07-13T13:56:00"), zone))
        assertEquals(t, SourceTime.parseIso("2026-12-12T21:23:18.482+01:00"))
        assertNull(SourceTime.parseIso("gestern"))
    }

    @Test
    fun statedDurationInTheMessageTextIsOnTheDayOfTheStart() {
        val start = at("2026-12-12T16:51:00")
        val text = "Linie 1: Fahrtbehinderung in Richtung Stefan-Fadinger-Platz. Voraussichtliche Dauer: 17:15 Uhr. Grund: Verkehrsunfall im Bereich Schwedenplatz."
        val end = ExpectedEndParser.ofMessage(text, start, null, zone)
        assertEquals(ExpectedEnd(ExpectedEndKind.AT, at("2026-12-12T17:15:00"), Precision.MINUTE, "text", "Voraussichtliche Dauer: 17:15 Uhr"), end)
    }

    @Test
    fun aClockTimeMoreThanAnHourBeforeTheStartIsOnTheNextDay() {
        val late = at("2026-12-12T23:40:00")
        assertEquals(at("2026-12-13T00:30:00"), ExpectedEndParser.ofMessage("Voraussichtliche Dauer: 00:30 Uhr.", late, null, zone).at)
        assertEquals(at("2026-12-13T00:30:00"), ExpectedEndParser.ofMessage("Voraussichtliche Dauer: 0.30 Uhr", late, null, zone).at)
        // Up to an hour before the start it stays on the same day: the estimate has simply run out.
        val start = at("2026-12-12T17:30:00")
        assertEquals(at("2026-12-12T17:15:00"), ExpectedEndParser.ofMessage("Voraussichtliche Dauer: 17:15 Uhr.", start, null, zone).at)
        assertEquals(at("2026-12-12T16:30:00"), ExpectedEndParser.clockOn(start, 16, 30, zone))
        assertEquals(at("2026-12-13T16:29:00"), ExpectedEndParser.clockOn(start, 16, 29, zone))
        assertNull(ExpectedEndParser.clockOn(null, 16, 29, zone))
    }

    @Test
    fun theTextComesBeforeTheField() {
        val start = at("2026-12-12T16:15:00")
        val both = ExpectedEndParser.ofMessage("Voraussichtliche Dauer: 18:00 Uhr.", start, "2026-12-12T17:09:00.000+0100", zone)
        assertEquals("text", both.from)
        assertEquals(at("2026-12-12T18:00:00"), both.at)
        val field = ExpectedEndParser.ofMessage("Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.", start, "2026-12-12T17:09:00.000+0100", zone)
        assertEquals(ExpectedEnd(ExpectedEndKind.AT, at("2026-12-12T17:09:00"), Precision.MINUTE, "field:time.end", "2026-12-12T17:09:00.000+0100"), field)
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofMessage("Linie O: Unregelmäßige Intervalle in beiden Richtungen.", start, null, zone))
    }

    @Test
    fun openEndWordsWinOverEverything() {
        val end = ExpectedEndParser.ofMessage("Kein Betrieb bis auf weiteres. Voraussichtliche Dauer: 18:00 Uhr.", at("2026-12-12T16:15:00"), "2026-12-12T17:09:00.000+0100", zone)
        assertEquals(ExpectedEndKind.NOT_FORESEEABLE, end.kind)
        assertNull(end.at)
        assertEquals("text", end.from)
        assertEquals("bis auf weiteres", end.raw)
        assertEquals(ExpectedEndKind.NOT_FORESEEABLE, ExpectedEndParser.ofMessage("Ende nicht absehbar.", null, null, zone).kind)
        assertEquals(ExpectedEndKind.NOT_FORESEEABLE, ExpectedEndParser.ofMessage("Auf unbestimmte Zeit gesperrt.", null, null, zone).kind)
    }

    @Test
    fun displayTextWithAClockTime() {
        val start = at("2026-12-12T15:01:37")
        val end = ExpectedEndParser.ofDisplay("Kein Halt\nbis 22:30 Uhr\nNo Stop\nuntil 10:30 PM", start, zone)
        assertEquals(ExpectedEnd(ExpectedEndKind.AT, at("2026-12-12T22:30:00"), Precision.MINUTE, "text", "bis 22:30 Uhr"), end)
        assertEquals(at("2026-12-13T01:00:00"), ExpectedEndParser.ofDisplay("Bauarbeiten\nbis 1.00 Uhr", start, zone).at)
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofDisplay("Demonstration\nBetrieb ab Rennweg", start, zone))
        // "Betrieb bis Rennweg" is a place, not a time.
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofDisplay("Demonstration\nBetrieb bis Rennweg", start, zone))
        // Without a start the clock time cannot be placed on a day.
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofDisplay("Kein Halt\nbis 22:30 Uhr", null, zone))
    }

    @Test
    fun deviceReasonWithADayOrAYear() {
        val day = ExpectedEndParser.ofDevice("Aufzug ist wegen Bauarbeiten bis 31.12.2026 außer Betrieb!", zone)
        assertEquals(ExpectedEnd(ExpectedEndKind.AT, at("2026-12-31T23:59:00"), Precision.DAY, "text", "bis 31.12.2026"), day)
        val renewal = ExpectedEndParser.ofDevice("AUFZUGSERNEUERUNG Voraussichtlich bis 18.12.2026 außer Betrieb!", zone)
        assertEquals(at("2026-12-18T23:59:00"), renewal.at)
        assertEquals(Precision.DAY, renewal.precision)
        val summer = ExpectedEndParser.ofDevice("bis 1.7.2027", zone)
        assertEquals(at("2027-07-01T23:59:00"), summer.at)
        val year = ExpectedEndParser.ofDevice("Aufzugsanlage ist wegen Bauarbeiten bis 2030 außer Betrieb!", zone)
        assertEquals(ExpectedEnd(ExpectedEndKind.AT, at("2030-12-31T23:59:00"), Precision.YEAR, "text", "bis 2030"), year)
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofDevice("An der Instandsetzung wird bereits gearbeitet.", zone))
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofDevice(null, zone))
    }

    @Test
    fun railwayMessageUsesOpenEndWordsThenItsPeriodEnd() {
        val end = at("2027-11-30T23:59:00")
        val stated = ExpectedEndParser.ofHim("Strecke gesperrt zwischen A und B", end, "20271130 235900")
        assertEquals(ExpectedEnd(ExpectedEndKind.AT, end, Precision.MINUTE, "field:eDate+eTime", "20271130 235900"), stated)
        val open = ExpectedEndParser.ofHim("Strecke bis auf weiteres gesperrt", end, "20271130 235900")
        assertEquals(ExpectedEndKind.NOT_FORESEEABLE, open.kind)
        assertNull(open.raw)
        assertEquals(ExpectedEnd.UNKNOWN, ExpectedEndParser.ofHim("Strecke gesperrt", null, ""))
    }
}
