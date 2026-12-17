package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.display.FeedFilter
import io.github.memes4phil.oeffispotti.core.display.FeedRow
import io.github.memes4phil.oeffispotti.core.display.FeedView
import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.ui.StringsXml
import io.github.memes4phil.oeffispotti.ui.inBoth
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedPresetsTest {
    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(TimeFmt.VIENNA).toInstant().toEpochMilli()

    private val now = at("2026-12-12T22:30:00")

    @Test
    fun chipsAreAlleStoerungenGeplantAufzuege() {
        assertEquals(listOf(FeedFilter.ALL, FeedFilter.DISRUPTIONS, FeedFilter.PLANNED, FeedFilter.FACILITIES), FeedChip.entries.map { it.filter })
        assertEquals(listOf("Alle", "Störungen", "Geplant", "Aufzüge"), FeedChip.entries.map { StringsXml.DE.resolve(UiText.res(it.label)) })
        assertEquals(listOf("All", "Disruptions", "Planned", "Lifts"), FeedChip.entries.map { StringsXml.EN.resolve(UiText.res(it.label)) })
    }

    private var nextId = 1L

    private fun event(type: FeedType, category: Category?, kind: Kind?, audience: Audience, source: SourceId = SourceId.WL) = FeedEvent(
        id = nextId++, at = now, pollId = 1, type = type, source = source, incidentId = if (category == null) null else "i${nextId}",
        kind = kind, category = category, severity = if (category == null) null else Severity.WARNING, audience = audience,
        catchUp = false, wouldNotify = false, notifiedAt = null, title = "t", lines = emptyList(), detail = JsonObject(emptyMap()),
    )

    /** What each chip shows, decision 12.2: "Alle" is disruptions and lifts plus source and first-start entries. */
    @Test
    fun presetsSelectWhatTheirChipSays() {
        val disruption = event(FeedType.NEW, Category.DISRUPTION, Kind.LINE, Audience.MAIN)
        val planned = event(FeedType.NEW, Category.WORKS, Kind.LINE, Audience.QUIET)
        val longRunningEnd = event(FeedType.ENDED, Category.WORKS, Kind.LINE, Audience.MAIN)
        val lift = event(FeedType.NEW, Category.FACILITY, Kind.LIFT, Audience.QUIET)
        val escalator = event(FeedType.ENDED, Category.FACILITY, Kind.ESCALATOR, Audience.QUIET)
        val baseline = event(FeedType.BASELINE, null, null, Audience.SYSTEM)
        val down = event(FeedType.SOURCE_DOWN, null, null, Audience.SYSTEM, SourceId.OEBB)
        val elsewhere = event(FeedType.NEW, Category.DISRUPTION, Kind.RAIL, Audience.HIDDEN, SourceId.OEBB)
        val all = listOf(disruption, planned, longRunningEnd, lift, escalator, baseline, down, elsewhere)
        fun shown(chip: FeedChip) = all.filter { FeedView.matches(chip.filter, it) }
        assertEquals(listOf(disruption, longRunningEnd, lift, baseline, down), shown(FeedChip.ALL))
        assertEquals(listOf(disruption), shown(FeedChip.DISRUPTIONS))
        assertEquals(listOf(planned, longRunningEnd), shown(FeedChip.PLANNED))
        assertEquals(listOf(lift, escalator), shown(FeedChip.LIFTS))
        // Nothing outside Vienna under any chip.
        for (chip in FeedChip.entries) assertFalse(elsewhere in shown(chip))
    }

    private fun row(
        at: Long,
        type: FeedType = FeedType.NEW,
        catchUp: Boolean = false,
        seenBetween: Pair<Long, Long>? = null,
        endedBetween: Pair<Long, Long>? = null,
        kind: Kind? = Kind.LINE,
        title: String? = "31: Falschparker",
        count: Int = 1,
        facets: List<String> = emptyList(),
        audience: Audience = Audience.MAIN,
        source: SourceId = SourceId.WL,
    ) = FeedRow(
        eventIds = listOf(nextId++), at = at, type = type, audience = audience, incidentId = if (count > 1 || title == null) null else "x$nextId",
        operator = Operator.WL, source = source, kind = kind, lines = listOf("31"), title = title, severity = Severity.WARNING, catchUp = catchUp,
        seenBetween = seenBetween, facets = facets, endedBetween = endedBetween, evidence = if (type == FeedType.ENDED) EndEvidence.ABSENT_2 else null,
        count = count,
    )

    @Test
    fun daySeparatorsAndOneHeaderOverTheCatchUpOfAPoll() {
        val back = at("2026-12-12T21:23:18")
        val left = at("2026-12-12T16:57:38")
        val rows = listOf(
            row(at("2026-12-12T22:05:01"), FeedType.ENDED, endedBetween = at("2026-12-12T22:04:31") to at("2026-12-12T22:05:01")),
            row(back, catchUp = true, seenBetween = left to back),
            row(back, FeedType.ENDED, catchUp = true, endedBetween = left to back),
            row(back, catchUp = true, seenBetween = left to back, kind = Kind.LIFT, title = "Stephansplatz", audience = Audience.QUIET),
            row(at("2026-12-12T16:57:38"), FeedType.BASELINE, kind = null, title = null, audience = Audience.SYSTEM),
            row(at("2026-12-11T18:00:00")),
        )
        val items = FeedItems.build(rows, now, Lang.DE)
        val shape = items.map {
            when (it) {
                is FeedItem.Day -> "D"
                is FeedItem.CatchUp -> "C"
                is FeedItem.Entry -> if (it.inCatchUp) "e" else "E"
            }
        }.joinToString("")
        assertEquals("DECeeeEDE", shape)
        val days = items.filterIsInstance<FeedItem.Day>()
        assertEquals(listOf(LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 11)), days.map { it.date })
        assertEquals(listOf("Heute", "Gestern"), days.map { StringsXml.DE.resolve(it.label) })
        val header = items.filterIsInstance<FeedItem.CatchUp>().single()
        assertEquals("Während du weg warst, 16:57 bis 21:23" to "While you were away, 16:57 to 21:23", header.label.inBoth())
        assertEquals(
            "Während du weg warst, 16:57 bis 21:23",
            StringsXml.DE.resolve(Labels.catchUpHeader(header.from, header.to, now, Lang.DE)),
        )
        // Catch-up rows show no exact time, but between which polls it happened.
        val catchUp = rows[1]
        assertNull(FeedItems.time(catchUp))
        assertEquals("zwischen 16:57 und 21:23" to "between 16:57 and 21:23", FeedItems.detail(catchUp, now, Lang.DE)!!.inBoth())
        assertEquals("22:05", FeedItems.time(rows[0]))
        assertEquals("beendet zwischen 22:04 und 22:05", StringsXml.DE.resolve(FeedItems.detail(rows[0], now, Lang.DE)!!))
    }

    @Test
    fun rowWords() {
        // Lift entries are quiet; folded lift rows too.
        assertTrue(FeedItems.quiet(row(now, kind = Kind.LIFT, audience = Audience.QUIET)))
        assertTrue(FeedItems.quiet(row(now, kind = Kind.ESCALATOR, title = null, count = 3, audience = Audience.QUIET)))
        assertFalse(FeedItems.quiet(row(now)))
        assertEquals("31: Falschparker", StringsXml.DE.resolve(FeedItems.headline(row(now))))
        assertEquals("3 Rolltreppen" to "3 escalators", FeedItems.headline(row(now, kind = Kind.ESCALATOR, title = null, count = 3)).inBoth())
        assertEquals("2 Aufzüge und Rolltreppen" to "2 lifts and escalators", FeedItems.headline(row(now, kind = null, title = null, count = 2)).inBoth())
        // The rows of a source itself name it.
        assertEquals(
            "Wiener Linien antwortet nicht mehr." to "Wiener Linien stopped answering.",
            FeedItems.headline(row(now, FeedType.SOURCE_DOWN, kind = null, title = null)).inBoth(),
        )
        assertEquals(
            "ÖBB antwortet wieder." to "ÖBB is answering again.",
            FeedItems.headline(row(now, FeedType.SOURCE_BACK, kind = null, title = null, source = SourceId.OEBB)).inBoth(),
        )
        assertEquals(
            "Erster Abruf von ÖBB: Der aktuelle Stand wurde ohne Einzelmeldungen gespeichert." to
                "First check of ÖBB: the current state was stored without single entries.",
            FeedItems.headline(row(now, FeedType.BASELINE, kind = null, title = null, source = SourceId.OEBB)).inBoth(),
        )
        assertEquals(
            "Geändert: erwartetes Ende" to "Changed: expected end",
            FeedItems.detail(row(now, FeedType.UPDATED, facets = listOf("EXPECTED_END")), now, Lang.DE)!!.inBoth(),
        )
        assertNull(FeedItems.detail(row(now), now, Lang.DE))
    }

    /** Wiener Linien titles a lift or escalator with its station only, which reads like trouble on the line. */
    @Test
    fun aSingleWienerLinienLiftOrEscalatorSaysWhatItIs() {
        for (type in listOf(FeedType.NEW, FeedType.UPDATED, FeedType.ENDED, FeedType.REOPENED)) {
            assertEquals(
                "Aufzug außer Betrieb: Simmering" to "Lift out of service: Simmering",
                FeedItems.headline(row(now, type, kind = Kind.LIFT, title = "Simmering", audience = Audience.QUIET)).inBoth(),
            )
            assertEquals(
                "Rolltreppe außer Betrieb: Tscherttegasse" to "Escalator out of service: Tscherttegasse",
                FeedItems.headline(row(now, type, kind = Kind.ESCALATOR, title = "Tscherttegasse", audience = Audience.QUIET)).inBoth(),
            )
        }
        // ÖBB titles are full sentences already.
        val sentence = "Der Lift zu Bahnsteig 9 steht bis Freitag still."
        for (kind in listOf(Kind.LIFT, Kind.ESCALATOR)) {
            assertEquals(
                sentence to sentence,
                FeedItems.headline(row(now, kind = kind, title = sentence, audience = Audience.QUIET, source = SourceId.OEBB)).inBoth(),
            )
        }
        // Folded rows and line disruptions keep their words.
        assertEquals("4 Aufzüge" to "4 lifts", FeedItems.headline(row(now, kind = Kind.LIFT, title = null, count = 4)).inBoth())
        assertEquals("31: Falschparker" to "31: Falschparker", FeedItems.headline(row(now)).inBoth())
    }
}
