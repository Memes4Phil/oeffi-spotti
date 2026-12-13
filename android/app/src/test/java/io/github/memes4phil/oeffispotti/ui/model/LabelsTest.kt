package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Precision
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.ui.StringsXml
import io.github.memes4phil.oeffispotti.ui.inBoth
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The words around times, in German and English, resolved against the real string files. */
class LabelsTest {
    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(TimeFmt.VIENNA).toInstant().toEpochMilli()

    private val now = at("2026-12-12T22:30:00")

    private fun both(text: UiText?): Pair<String, String>? = text?.inBoth()

    private fun end(kind: ExpectedEndKind, at: Long?, precision: Precision? = Precision.MINUTE, from: String? = "text") =
        ExpectedEnd(kind, at, precision, from, null)

    @Test
    fun expectedEndStatedByTheSourceIsAnEstimate() {
        assertEquals(
            "bis ca. 17:15" to "until about 17:15",
            both(Labels.expectedEnd(end(ExpectedEndKind.AT, at("2026-12-12T17:15:00")), null, now, Lang.DE)) ,
        )
        // The English label is built with English date words; each language is resolved with its own Lang.
        assertEquals("until about 17:15", StringsXml.EN.resolve(Labels.expectedEnd(end(ExpectedEndKind.AT, at("2026-12-12T17:15:00")), null, now, Lang.EN)!!))
        // From the field time.end of a control-centre message: the same wording.
        assertEquals(
            "bis ca. 22:11",
            StringsXml.DE.resolve(Labels.expectedEnd(end(ExpectedEndKind.AT, at("2026-12-12T22:11:00"), from = "field:time.end"), null, now, Lang.DE)!!),
        )
        // On another day the date is added.
        assertEquals("bis ca. 13.12. 06:00", StringsXml.DE.resolve(Labels.expectedEnd(end(ExpectedEndKind.AT, at("2026-12-13T06:00:00")), null, now, Lang.DE)!!))
        assertEquals("until about 13 Dec 06:00", StringsXml.EN.resolve(Labels.expectedEnd(end(ExpectedEndKind.AT, at("2026-12-13T06:00:00")), null, now, Lang.EN)!!))
    }

    @Test
    fun expectedEndOfLiftsByDayOrYear() {
        val day = end(ExpectedEndKind.AT, at("2026-12-31T00:00:00"), Precision.DAY, "text")
        assertEquals("bis ca. 31.12.2026", StringsXml.DE.resolve(Labels.expectedEnd(day, null, now, Lang.DE)!!))
        assertEquals("until about 31 Dec 2026", StringsXml.EN.resolve(Labels.expectedEnd(day, null, now, Lang.EN)!!))
        val year = end(ExpectedEndKind.AT, at("2030-01-01T00:00:00"), Precision.YEAR, "text")
        assertEquals("bis ca. 2030", StringsXml.DE.resolve(Labels.expectedEnd(year, null, now, Lang.DE)!!))
        assertEquals("until about 2030", StringsXml.EN.resolve(Labels.expectedEnd(year, null, now, Lang.EN)!!))
    }

    @Test
    fun oebbPeriodEndIsShownWithItsOrigin() {
        val period = end(ExpectedEndKind.AT, at("2026-12-12T23:59:00"), Precision.MINUTE, "field:eDate+eTime")
        assertEquals("laut Zeitraum bis 23:59", StringsXml.DE.resolve(Labels.expectedEnd(period, null, now, Lang.DE)!!))
        assertEquals("period ends 23:59", StringsXml.EN.resolve(Labels.expectedEnd(period, null, now, Lang.EN)!!))
    }

    @Test
    fun notForeseeableOnlyWhenTheSourceSaysSo() {
        val nf = end(ExpectedEndKind.NOT_FORESEEABLE, null, null, "text")
        assertEquals("Ende nicht absehbar" to "End not foreseeable", both(Labels.expectedEnd(nf, null, now, Lang.DE)))
        // Unknown is not "not foreseeable": without a display time nothing is said at all.
        assertNull(Labels.expectedEnd(ExpectedEnd.UNKNOWN, null, now, Lang.DE))
        assertEquals("Ende unbekannt" to "End unknown", both(Labels.expectedEndOrUnknown(ExpectedEnd.UNKNOWN, null, now, Lang.DE)))
    }

    @Test
    fun displayUntilIsShownOnlyWithoutAnEstimate() {
        val until = at("2026-12-12T23:30:00")
        assertEquals("Anzeige bis 23:30" to "On display until 23:30", both(Labels.expectedEnd(ExpectedEnd.UNKNOWN, until, now, Lang.DE)))
        assertEquals("Anzeige bis 23:30" to "On display until 23:30", both(Labels.displayUntil(until, now, Lang.DE)))
        // A stated estimate wins over the display time.
        assertEquals(
            "bis ca. 22:11",
            StringsXml.DE.resolve(Labels.expectedEnd(end(ExpectedEndKind.AT, at("2026-12-12T22:11:00")), until, now, Lang.DE)!!),
        )
        // And "not foreseeable" too.
        assertEquals(
            "Ende nicht absehbar",
            StringsXml.DE.resolve(Labels.expectedEnd(end(ExpectedEndKind.NOT_FORESEEABLE, null, null), until, now, Lang.DE)!!),
        )
        // On the next day the date is part of it.
        assertEquals("Anzeige bis 13.12. 01:00", StringsXml.DE.resolve(Labels.displayUntil(at("2026-12-13T01:00:00"), now, Lang.DE)))
        assertEquals("On display until 13 Dec 01:00", StringsXml.EN.resolve(Labels.displayUntil(at("2026-12-13T01:00:00"), now, Lang.EN)))
    }

    @Test
    fun endedBetweenNamesBothPolls() {
        val between = at("2026-12-12T22:04:31") to at("2026-12-12T22:05:01")
        assertEquals("beendet zwischen 22:04 und 22:05", StringsXml.DE.resolve(Labels.endedBetween(between, now, Lang.DE)))
        assertEquals("ended between 22:04 and 22:05", StringsXml.EN.resolve(Labels.endedBetween(between, now, Lang.EN)))
        // Across midnight both ends carry their date.
        val night = at("2026-12-11T23:58:00") to at("2026-12-12T00:01:00")
        assertEquals("beendet zwischen 11.12. 23:58 und 00:01", StringsXml.DE.resolve(Labels.endedBetween(night, now, Lang.DE)))
        assertEquals("ended between 11 Dec 23:58 and 00:01", StringsXml.EN.resolve(Labels.endedBetween(night, now, Lang.EN)))
    }

    @Test
    fun catchUpSaysTheExactTimeIsUnknown() {
        val gap = at("2026-12-12T16:57:38") to at("2026-12-12T21:23:18")
        assertEquals("zwischen 16:57 und 21:23", StringsXml.DE.resolve(Labels.between(gap, now, Lang.DE)))
        assertEquals("between 16:57 and 21:23", StringsXml.EN.resolve(Labels.between(gap, now, Lang.EN)))
        assertEquals(
            "Während du weg warst, 16:57 bis 21:23",
            StringsXml.DE.resolve(Labels.catchUpHeader(gap.first, gap.second, now, Lang.DE)),
        )
        assertEquals(
            "While you were away, 16:57 to 21:23",
            StringsXml.EN.resolve(Labels.catchUpHeader(gap.first, gap.second, now, Lang.EN)),
        )
    }

    @Test
    fun sinceAndFrom() {
        assertEquals("seit 16:51" to "since 16:51", both(Labels.since(at("2026-12-12T16:51:00"), Status.ACTIVE, now, Lang.DE)))
        assertEquals("ab 23:15" to "from 23:15", both(Labels.since(at("2026-12-12T23:15:00"), Status.PLANNED, now, Lang.DE)))
        assertEquals("seit 10.12. 06:12", StringsXml.DE.resolve(Labels.since(at("2026-12-10T06:12:00"), Status.ACTIVE, now, Lang.DE)!!))
        assertEquals("seit 03.03.2025 06:12", StringsXml.DE.resolve(Labels.since(at("2025-03-03T06:12:00"), Status.ACTIVE, now, Lang.DE)!!))
        assertNull(Labels.since(null, Status.ACTIVE, now, Lang.DE))
    }

    @Test
    fun dayHeaders() {
        assertEquals("Heute" to "Today", both(Labels.dayHeader(at("2026-12-12T08:00:00"), now, Lang.DE)))
        assertEquals("Gestern" to "Yesterday", both(Labels.dayHeader(at("2026-12-11T23:59:00"), now, Lang.DE)))
        assertEquals("Do 10.12.", StringsXml.DE.resolve(Labels.dayHeader(at("2026-12-10T12:00:00"), now, Lang.DE)))
        assertEquals("Thu 10 Dec", StringsXml.EN.resolve(Labels.dayHeader(at("2026-12-10T12:00:00"), now, Lang.EN)))
    }

    @Test
    fun namesAndChanges() {
        assertEquals("Wiener Linien und ÖBB" to "Wiener Linien and ÖBB", both(Labels.sources(SourceId.entries)))
        assertEquals("Geändert: Schwere, erwartetes Ende" to "Changed: severity, expected end", both(Labels.changed(listOf("SEVERITY", "EXPECTED_END"))))
        assertEquals("NEU" to "NEW", both(Labels.feedType(FeedType.NEW)))
        assertEquals("BEENDET" to "ENDED", both(Labels.feedType(FeedType.ENDED)))
        assertEquals("GEÄNDERT" to "CHANGED", both(Labels.feedType(FeedType.UPDATED)))
        assertEquals("Betrieb nur auf Teilstrecke" to "Runs on part of the route", both(Labels.effectRule("kurzfuehrung", Effect.REDUCED_SERVICE)))
        // No rule matched: the effect itself.
        assertEquals("Auswirkung unbekannt" to "Effect unknown", both(Labels.effectRule(null, Effect.UNKNOWN_EFFECT)))
        // Expected end as a facet value: minutes since the epoch.
        val minutes = at("2026-12-12T22:11:00") / 60_000
        assertEquals("22:11", StringsXml.DE.resolve(Labels.facetValue("EXPECTED_END", "AT:$minutes", now, Lang.DE)!!))
        assertEquals("Ende unbekannt", StringsXml.DE.resolve(Labels.facetValue("EXPECTED_END", "UNKNOWN", now, Lang.DE)!!))
        assertEquals("Schwer", StringsXml.DE.resolve(Labels.facetValue("SEVERITY", "SEVERE", now, Lang.DE)!!))
        assertNull(Labels.facetValue("TEXT", "a1b2c3", now, Lang.DE))
        // Lines and follow-ups readable: "18, O", and "keine" / "none" for no lines or no follow-up yet.
        assertEquals("18, O" to "18, O", both(Labels.facetValue("LINES", "18,O", now, Lang.DE)))
        assertEquals("keine" to "none", both(Labels.facetValue("LINES", "", now, Lang.DE)))
        assertEquals("keine" to "none", both(Labels.facetValue("FOLLOW_UP", "0", now, Lang.DE)))
        assertEquals("2" to "2", both(Labels.facetValue("FOLLOW_UP", "2", now, Lang.DE)))
    }

    @Test
    fun durations() {
        assertEquals("45 s", TimeFmt.duration(45_000, Lang.DE))
        assertEquals("1 min 01 s", TimeFmt.duration(61_535, Lang.EN))
        assertEquals("2 h 05 min", TimeFmt.duration((2 * 3600 + 5 * 60) * 1000L, Lang.DE))
        assertEquals("3 T 4 h", TimeFmt.duration((3 * 86400 + 4 * 3600) * 1000L, Lang.DE))
        assertEquals("3 d 4 h", TimeFmt.duration((3 * 86400 + 4 * 3600) * 1000L, Lang.EN))
        assertEquals("−5 min 00 s", TimeFmt.duration(-300_000, Lang.EN))
    }

    /** The size line of the health view (risk 16 of the incident rules). */
    @Test
    fun sizes() {
        assertEquals("0 kB", StringsXml.DE.resolve(Labels.size(0, Lang.DE)))
        assertEquals("840 kB", StringsXml.EN.resolve(Labels.size(840L * 1024, Lang.EN)))
        assertEquals("1,0 MB", StringsXml.DE.resolve(Labels.size(1024L * 1024, Lang.DE)))
        assertEquals("1.2 MB", StringsXml.EN.resolve(Labels.size(1_250_000, Lang.EN)))
        assertEquals("Gespeicherter Verlauf auf diesem Telefon" to "Stored history on this phone", UiText.res(io.github.memes4phil.oeffispotti.R.string.more_storage).inBoth())
    }
}
