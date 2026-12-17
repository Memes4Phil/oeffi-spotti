package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.BoardRow
import io.github.memes4phil.oeffispotti.core.display.BoardSection
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.ui.StringsXml
import io.github.memes4phil.oeffispotti.ui.inBoth
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshnessTest {
    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(TimeFmt.VIENNA).toInstant().toEpochMilli()

    private val now = at("2026-12-12T22:30:00")

    private fun health(
        source: SourceId = SourceId.WL,
        lastOkAgoMs: Long? = 10_000,
        outcome: String = "OK",
        why: String = "",
        partial: List<String> = emptyList(),
        down: Boolean = false,
        nextAllowedAt: Long = 0,
    ) = SourceHealth(
        source = source,
        lastAttemptAt = if (outcome == "NONE") 0 else now - 5_000,
        lastOkAt = lastOkAgoMs?.let { now - it } ?: 0,
        outcome = outcome,
        why = why,
        consecutiveFails = if (outcome == "REFUSED" || outcome == "NO_ANSWER") 1 else 0,
        down = down,
        partial = partial,
        itemCount = 63,
        nextAllowedAt = nextAllowedAt,
        lastHours = emptyList(),
    )

    @Test
    fun freshnessOfASourceFromItsHealthAndTheClock() {
        assertEquals(Freshness.FRESH, SourceFreshness.of(health(lastOkAgoMs = 0), now))
        assertEquals(Freshness.FRESH, SourceFreshness.of(health(lastOkAgoMs = 150_000), now))
        // Older than 150 s while the app is open: no current data.
        assertEquals(Freshness.STALE, SourceFreshness.of(health(lastOkAgoMs = 150_001), now))
        assertEquals(Freshness.REFUSED, SourceFreshness.of(health(outcome = "REFUSED", why = "http_403"), now))
        assertEquals(Freshness.REFUSED, SourceFreshness.of(health(outcome = "REFUSED", why = "mc_316", lastOkAgoMs = null), now))
        assertEquals(Freshness.NO_ANSWER, SourceFreshness.of(health(outcome = "NO_ANSWER", why = "SocketTimeoutException"), now))
        assertEquals(Freshness.NO_DATA_YET, SourceFreshness.of(health(outcome = "NONE", lastOkAgoMs = null), now))
        // A held line category makes the answer incomplete; a held escalator list does not touch line disruptions.
        assertEquals(Freshness.PARTIAL, SourceFreshness.of(health(outcome = "PARTIAL", why = "held:stoerungkurz", partial = listOf("stoerungkurz")), now))
        assertEquals(Freshness.FRESH, SourceFreshness.of(health(outcome = "PARTIAL", why = "held:fahrtreppeninfo", partial = listOf("fahrtreppeninfo")), now))
        assertEquals(Freshness.STALE, SourceFreshness.of(health(outcome = "PARTIAL", partial = listOf("stoerungkurz"), lastOkAgoMs = 600_000), now))
        // A missing source has no data yet.
        assertEquals(Freshness.NO_DATA_YET, SourceFreshness.all(listOf(health()), now)[SourceId.OEBB])
    }

    @Test
    fun theBoardStandsForTheOlderOfTheLastGoodAnswers() {
        val wl = health(SourceId.WL, lastOkAgoMs = 10_000)
        assertEquals(now - 40_000, SourceFreshness.asOf(listOf(wl, health(SourceId.OEBB, lastOkAgoMs = 40_000))))
        // A source that fails keeps the time of its last good answer.
        assertEquals(now - 600_000, SourceFreshness.asOf(listOf(wl, health(SourceId.OEBB, lastOkAgoMs = 600_000, outcome = "NO_ANSWER"))))
        assertEquals(null, SourceFreshness.asOf(listOf(wl, health(SourceId.OEBB, lastOkAgoMs = null, outcome = "NONE"))))
        assertEquals(null, SourceFreshness.asOf(listOf(wl)))
        assertEquals(null, SourceFreshness.asOf(emptyList()))
    }

    @Test
    fun healthStripLines() {
        val fresh = health(lastOkAgoMs = 21_482)
        assertEquals("aktuell · 22:29:38" to "current · 22:29:38", SourceFreshness.line(Freshness.FRESH, fresh, now, Lang.DE).inBoth())
        val stale = health(lastOkAgoMs = 600_000)
        assertEquals(
            "keine aktuellen Daten · zuletzt Daten 22:20:00" to "no current data · last data 22:20:00",
            SourceFreshness.line(Freshness.STALE, stale, now, Lang.DE).inBoth(),
        )
        val refused = health(outcome = "REFUSED", why = "http_403", lastOkAgoMs = 600_000)
        assertEquals(
            "abgelehnt (http_403) · zuletzt Daten 22:20:00" to "refused (http_403) · last data 22:20:00",
            SourceFreshness.line(Freshness.REFUSED, refused, now, Lang.DE).inBoth(),
        )
        val never = health(outcome = "NO_ANSWER", lastOkAgoMs = null)
        assertEquals("keine Antwort · noch nie Daten" to "no answer · never had data", SourceFreshness.line(Freshness.NO_ANSWER, never, now, Lang.DE).inBoth())
        assertEquals("noch keine Daten" to "no data yet", SourceFreshness.line(Freshness.NO_DATA_YET, null, now, Lang.DE).inBoth())
        val partial = health(outcome = "PARTIAL", partial = listOf("stoerungkurz"))
        assertEquals(
            "unvollständig (es fehlen Anzeigetexte) · zuletzt Daten 22:29:50",
            StringsXml.DE.resolve(SourceFreshness.line(Freshness.PARTIAL, partial, now, Lang.DE)),
        )
    }

    private fun row(id: String) = BoardRow(
        rowId = id, incidentIds = listOf(id), operator = Operator.WL, kind = Kind.LINE, lines = listOf(LineRef(131, "31", "ptTram")),
        title = "31: Falschparker", severity = Severity.WARNING, effect = Effect.REDUCED_SERVICE, effectRule = "kurzfuehrung",
        status = Status.ACTIVE, scope = Scope.LOCAL, since = now - 3_600_000, expectedEnd = ExpectedEnd.UNKNOWN, displayUntil = null,
        stopCount = 7, firstSeenKind = FirstSeenKind.LIVE,
    )

    private fun board(allFresh: Boolean, nowRows: List<BoardRow>, plannedRows: List<BoardRow> = emptyList()) = BoardModel(
        asOf = now,
        sections = SectionId.entries.map { id ->
            val rows = when (id) {
                SectionId.NOW -> nowRows
                SectionId.PLANNED -> plannedRows
                else -> emptyList()
            }
            BoardSection(id, rows.size, rows, emptyList())
        },
        lineStatus = emptyList(),
        hiddenCount = 0,
        allFresh = allFresh,
    )

    private val bothFresh = mapOf(SourceId.WL to Freshness.FRESH, SourceId.OEBB to Freshness.FRESH)

    @Test
    fun allClearOnlyWhenEverySourceIsFresh() {
        assertEquals(BoardNotice.AllClear, BoardNotice.of(board(allFresh = true, nowRows = emptyList()), bothFresh))
        // Planned works do not stop "no disruptions reported".
        assertEquals(BoardNotice.AllClear, BoardNotice.of(board(true, emptyList(), plannedRows = listOf(row("p"))), bothFresh))
        // The board says not all fresh: never all clear, even if the screen's clock thinks so.
        assertEquals(BoardNotice.NoCurrentData(SourceId.entries), BoardNotice.of(board(false, emptyList()), bothFresh))
        // The board was fresh, but ÖBB has gone stale since: name ÖBB.
        val oebbStale = mapOf(SourceId.WL to Freshness.FRESH, SourceId.OEBB to Freshness.STALE)
        assertEquals(BoardNotice.NoCurrentData(listOf(SourceId.OEBB)), BoardNotice.of(board(true, emptyList()), oebbStale))
        // With disruptions on the list: a stale banner, or nothing.
        assertEquals(BoardNotice.Stale(listOf(SourceId.OEBB)), BoardNotice.of(board(true, listOf(row("a"))), oebbStale))
        assertEquals(BoardNotice.None, BoardNotice.of(board(true, listOf(row("a"))), bothFresh))
    }

    @Test
    fun noCombinationWithoutFreshDataSaysAllClear() {
        for (allFresh in listOf(true, false)) {
            for (wl in Freshness.entries) for (oebb in Freshness.entries) {
                val fresh = mapOf(SourceId.WL to wl, SourceId.OEBB to oebb)
                val notice = BoardNotice.of(board(allFresh, emptyList()), fresh)
                val truth = allFresh && wl == Freshness.FRESH && oebb == Freshness.FRESH
                assertEquals("allFresh=$allFresh wl=$wl oebb=$oebb", truth, notice == BoardNotice.AllClear)
                if (!truth) {
                    assertTrue(notice is BoardNotice.NoCurrentData)
                    val named = (notice as BoardNotice.NoCurrentData).sources
                    if (wl != Freshness.FRESH) assertTrue(SourceId.WL in named)
                    if (oebb != Freshness.FRESH) assertTrue(SourceId.OEBB in named)
                }
            }
        }
    }

    @Test
    fun noCurrentDataNamesTheSource() {
        assertEquals(
            "Keine aktuellen Daten von ÖBB" to "No current data from ÖBB",
            UiText.res(io.github.memes4phil.oeffispotti.R.string.board_no_current_data, Labels.sources(listOf(SourceId.OEBB))).inBoth(),
        )
        assertEquals(
            "Keine aktuellen Daten von Wiener Linien und ÖBB" to "No current data from Wiener Linien and ÖBB",
            UiText.res(io.github.memes4phil.oeffispotti.R.string.board_no_current_data, Labels.sources(SourceId.entries)).inBoth(),
        )
    }

    @Test
    fun pullToRefreshWaitsForTheGates() {
        val wl = health(SourceId.WL, nextAllowedAt = now - 1)
        val oebb = health(SourceId.OEBB, nextAllowedAt = at("2026-12-12T22:30:42"))
        val waits = RefreshWait.of(listOf(wl, oebb), now)
        assertEquals(listOf(SourceId.OEBB to at("2026-12-12T22:30:42")), waits)
        assertEquals(
            "ÖBB: nächste Anfrage um 22:30:42" to "ÖBB: next request at 22:30:42",
            RefreshWait.label(SourceId.OEBB, waits.single().second, now, Lang.DE).inBoth(),
        )
        assertTrue(RefreshWait.of(listOf(wl), now).isEmpty())
    }
}
