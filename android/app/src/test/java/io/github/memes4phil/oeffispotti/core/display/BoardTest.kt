package io.github.memes4phil.oeffispotti.core.display

import io.github.memes4phil.oeffispotti.core.HOUR
import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Recorded
import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incident rules, section 2.6: sections, row fold and sort of the board, and the feed view. */
class BoardTest {
    private val t0 = at("2026-12-12T16:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L

    private fun health(source: SourceId, lastOkAt: Long, outcome: String = "OK", down: Boolean = false, partial: List<String> = emptyList()) =
        SourceHealth(source, lastOkAt, lastOkAt, outcome, "", 0, down, partial, 10, lastOkAt + 15_000, emptyList())

    private fun fresh(now: Long) = listOf(health(SourceId.WL, now - 10_000), health(SourceId.OEBB, now - 40_000))

    private fun BoardModel.section(id: SectionId) = sections.single { it.id == id }

    @Test
    fun theRecordedAnswerOf1657GivesTheBoardOfTheSpec() {
        val run = Run().also { it.wl(Recorded.pcAt, Recorded.pcAll4()) }
        val board = Board.build(run.open(), fresh(Recorded.pcAt), hiddenCount = 0, now = Recorded.pcAt)
        assertEquals(SectionId.entries, board.sections.map { it.id })

        val now = board.section(SectionId.NOW)
        assertEquals(7, now.incidentCount)
        // Severity descending, then stated start descending.
        assertEquals(
            listOf("1: Verkehrsunfall", "31: Falschparker", "60: Rettungseinsatz", "Kein Halt", "12: Verkehrsunfall", "71: Demonstration", "O: Verkehrsüberlastung"),
            now.rows.map { it.title },
        )
        assertEquals(listOf(Severity.WARNING, Severity.WARNING, Severity.WARNING, Severity.WARNING, Severity.WARNING, Severity.WARNING, Severity.INFO), now.rows.map { it.severity })
        val line31 = now.rows[1]
        assertEquals(Effect.REDUCED_SERVICE, line31.effect)
        assertEquals("kurzfuehrung", line31.effectRule)
        assertEquals(at("2026-12-12T17:09:00"), line31.expectedEnd.at)
        assertEquals(at("2026-12-12T16:15:00"), line31.since)
        assertEquals(7, line31.stopCount)
        assertEquals(listOf("31"), line31.lines.map { it.name })
        val noStop = now.rows[3]
        assertEquals(Kind.STOP, noStop.kind)
        assertEquals(2, noStop.stopCount)
        assertEquals("text", noStop.expectedEnd.from)
        assertEquals(at("2026-12-12T22:30:00"), noStop.expectedEnd.at)
        val line71 = now.rows[5]
        assertEquals(Effect.DETOUR, line71.effect)
        assertEquals(ExpectedEndKind.UNKNOWN, line71.expectedEnd.kind)
        assertEquals(at("2026-12-12T23:30:00"), line71.displayUntil)

        // 1A, 2A and 3A carry the same text: three incidents, one row.
        val planned = board.section(SectionId.PLANNED)
        assertEquals(7, planned.incidentCount)
        assertEquals(5, planned.rows.size)
        val fold = planned.rows.first()
        assertEquals("1A, 2A, 3A: Einkaufssamstag", fold.title)
        assertEquals(3, fold.incidentIds.size)
        // The folded row stands where its first incident stands (3A has the latest start) and carries its id.
        assertTrue(fold.rowId.startsWith("wl:kurz:403:36fca34a0dc6@"))
        assertEquals(listOf("403", "402", "401"), fold.incidentIds.map { it.split(':')[2] })
        assertEquals(Severity.SEVERE, fold.severity)
        assertEquals(Effect.NO_SERVICE, fold.effect)
        assertEquals(at("2026-12-12T19:30:00"), fold.displayUntil)
        assertEquals(at("2026-12-12T09:40:07"), fold.since)
        assertEquals(setOf("13A: Einkaufssamstag", "80A: Bauarbeiten", "66A: Bauarbeiten", "74A: Bauarbeiten"), planned.rows.drop(1).map { it.title }.toSet())
        assertEquals(listOf(Severity.SEVERE, Severity.WARNING, Severity.WARNING, Severity.INFO, Severity.INFO), planned.rows.map { it.severity })

        val longRunning = board.section(SectionId.LONG_RUNNING)
        assertEquals(3, longRunning.incidentCount)
        assertEquals(3, longRunning.rows.size)
        assertTrue(longRunning.rows.all { it.kind == Kind.STOP && it.severity == Severity.WARNING })

        val facilities = board.section(SectionId.FACILITIES)
        assertEquals(34, facilities.incidentCount)
        assertTrue(facilities.rows.isEmpty())
        assertEquals(23, facilities.stations.size)
        assertEquals(8, facilities.stations.sumOf { it.lifts.size })
        assertEquals(26, facilities.stations.sumOf { it.escalators.size })
        val kliebergasse = facilities.stations.single { it.station == "Kliebergasse" }
        assertEquals(2, kliebergasse.lifts.size)
        assertEquals(Operator.WL, kliebergasse.operator)
        assertEquals(facilities.stations.map { it.station }.sorted(), facilities.stations.map { it.station })

        // 20 rows minus the 5 that only the railway has, and 23 station groups.
        assertEquals(15, board.sections.sumOf { it.rows.size })
        assertTrue(board.allFresh)
        assertEquals(0, board.hiddenCount)
        // One chip per line with a disruption or planned works; lifts do not count.
        assertEquals(listOf("1", "12", "13A", "1A", "2A", "31", "3A", "60", "66A", "71", "74A", "80A", "O"), board.lineStatus.map { it.line.name })
        assertEquals(
            listOf("1", "1A", "2A", "3A", "12", "13A", "31", "60", "66A", "71", "74A", "80A", "O"),
            board.lineStatus.map { it.line }.sortedWith(Board.LINE_ORDER).map { it.name },
        )
        assertEquals(Severity.SEVERE, board.lineStatus.single { it.line.name == "2A" }.worst)
        assertEquals("ptTram", board.lineStatus.single { it.line.name == "31" }.line.type)
    }

    @Test
    fun longRunningDevicesOfTheRecordedAnswer() {
        val run = Run().also { it.wl(Recorded.pcAt, Recorded.pcAll4()) }
        val devices = run.open().filter { it.kind == Kind.LIFT || it.kind == Kind.ESCALATOR }
        assertEquals(34, devices.size)
        assertEquals(5, devices.count { it.kind == Kind.LIFT && it.longRunning })
        assertEquals(3, devices.count { it.kind == Kind.ESCALATOR && it.longRunning })
        // Expected end of devices: 8 with a day, 2 with a year, 24 unknown.
        assertEquals(24, devices.count { it.expectedEnd.kind == ExpectedEndKind.UNKNOWN })
        assertEquals(8, devices.count { it.expectedEnd.precision?.name == "DAY" })
        assertEquals(2, devices.count { it.expectedEnd.precision?.name == "YEAR" })
    }

    private fun railway(): Run = Run().also {
        it.him(
            t(0),
            Him.body(
                Him.Msg(9000001, "Bauarbeiten Probestrecke", "Zwischen Mitte und Nord fahren keine Züge.", from = Him.INSIDE_A, to = Him.INSIDE_B, sDate = "20261101", eDate = "20270630"),
                Him.Msg(9000002, "Bauarbeiten Fernstrecke", "Die Züge werden umgeleitet.", from = Him.INSIDE_A, to = Him.OUTSIDE_A, sDate = "20261210", eDate = "20261214"),
                Him.Msg(9000003, "Bauarbeiten im Westen", "Schienenersatzverkehr.", from = Him.OUTSIDE_A, to = Him.OUTSIDE_B),
                Him.Msg(9000004, "Aufzug außer Betrieb", "Der Aufzug zu Bahnsteig 2 ist gestört.", comp = "VL KI HIM ADHOC", from = Him.INSIDE_B),
                Him.Msg(9000005, "Rolltreppe außer Betrieb", "Die Rolltreppe zu Bahnsteig 1 ist gestört.", comp = "VL KI HIM ADHOC", from = Him.INSIDE_B),
                Him.Msg(9000006, "Signalstörung", "Es kommt zu Verspätungen.", comp = "VL KI HIM ADHOC", from = Him.INSIDE_A, to = Him.INSIDE_B, sDate = "20261212", sTime = "150000"),
            ),
        )
    }

    @Test
    fun sectionsByCategoryLongRunningAndScope() {
        val run = railway()
        val all = run.open()
        val hidden = all.count { it.scope == Scope.ELSEWHERE }
        assertEquals(1, hidden)
        val board = Board.build(all, fresh(t(1)), hiddenCount = hidden, now = t(1), stationNames = run.incidentStates().flatMap { it.stationNames.entries }.associate { it.key to it.value })
        assertEquals(listOf("oebb:him:9000006"), board.section(SectionId.NOW).rows.map { it.rowId.substringBefore('@') })
        assertEquals(listOf("oebb:him:9000002"), board.section(SectionId.PLANNED).rows.map { it.rowId.substringBefore('@') })
        assertEquals(listOf("oebb:him:9000001"), board.section(SectionId.LONG_RUNNING).rows.map { it.rowId.substringBefore('@') })
        // The message that only touches Vienna is shown with its scope; the one outside is counted, not shown.
        assertEquals(Scope.TOUCHES, board.section(SectionId.PLANNED).rows.single().scope)
        assertEquals(1, board.hiddenCount)
        assertEquals(5, board.sections.sumOf { it.incidentCount })
        // Two facility messages at one station: one group, the lift before the escalator.
        val group = board.section(SectionId.FACILITIES).stations.single()
        assertEquals("Probebahnhof Nord", group.station)
        assertEquals(Operator.OEBB, group.operator)
        assertEquals(listOf(Kind.LIFT), group.lifts.map { it.kind })
        assertEquals(listOf(Kind.ESCALATOR), group.escalators.map { it.kind })
        // Without names the group is called by the station id.
        assertEquals("9900002", Board.build(all, fresh(t(1)), hidden, t(1)).section(SectionId.FACILITIES).stations.single().station)
        assertTrue(board.lineStatus.isEmpty())
    }

    @Test
    fun worksFirstSeenLongAgoCountAsLongRunning() {
        val run = Run().also { it.wlItems(t(0), Wl.display(1974, 466, "Bauarbeiten\nBusse halten Salvatorianerplatz", t0 - HOUR, t0 + 5 * HOUR, line = "66A")) }
        val incident = run.open().single()
        assertFalse(incident.longRunning)
        assertEquals(SectionId.PLANNED, Board.section(incident, t0 + 13 * 24 * HOUR))
        assertEquals(SectionId.LONG_RUNNING, Board.section(incident, t0 + 14 * 24 * HOUR))
        assertNull(Board.section(incident.copy(status = Status.RESOLVED), t0))
        assertNull(Board.section(incident.copy(scope = Scope.ELSEWHERE), t0))
    }

    /** Line 12 listed at [seen] and missing from the next good answer at [absent], which lists only line 60. */
    private fun missingOnce(seen: Long, absent: Long): Run = Run().also {
        val stays = Wl.message("I20261212-0002", "60", "Rettungseinsatz", "Linie 60: Fahrtbehinderung.", t0 - 10 * MIN, lineId = 160)
        it.wlItems(seen, Wl.message("I20261212-0001", "12", "Verkehrsunfall", "Linie 12: Fahrtbehinderung.", t0 - 20 * MIN, lineId = 112), stays)
        it.wlItems(absent, stays)
    }

    private fun linesNow(run: Run, now: Long): List<String> {
        val board = Board.build(run.open(), fresh(now), 0, now)
        val rows = board.section(SectionId.NOW).rows.map { it.lines.single().name }
        assertEquals("chips and rows name the same lines", rows.sorted(), board.lineStatus.map { it.line.name })
        assertEquals(rows.size, board.section(SectionId.NOW).incidentCount)
        return rows.sorted()
    }

    @Test
    fun whatTheFirstAnswerAfterALongPauseNoLongerListsIsNotShown() {
        val later = t0 + 4 * HOUR
        val run = missingOnce(t0, later)
        assertEquals("still open: only the board leaves it out", 2, run.open().size)
        assertEquals(listOf("60"), linesNow(run, later))
        // Listed again by the next answer: it was never confirmed as ended, so it is simply back.
        run.wlItems(later + 30_000, Wl.message("I20261212-0001", "12", "Verkehrsunfall", "Linie 12: Fahrtbehinderung.", t0 - 20 * MIN, lineId = 112))
        assertTrue("12" in linesNow(run, later + 30_000))
    }

    @Test
    fun aSingleGapDuringNormalPollingStaysOnTheBoard() {
        assertEquals(listOf("12", "60"), linesNow(missingOnce(t0, t0 + 30_000), t0 + 30_000))
        val limit = Rules.V1.boardFreshMs
        assertEquals(listOf("12", "60"), linesNow(missingOnce(t0, t0 + limit), t0 + limit))
        assertEquals(listOf("60"), linesNow(missingOnce(t0, t0 + limit + 1), t0 + limit + 1))
    }

    @Test
    fun withoutAnAnswerAfterThePauseNothingIsLeftOut() {
        val run = Run().also {
            it.wlItems(t0, Wl.message("I20261212-0001", "12", "Verkehrsunfall", "Linie 12: Fahrtbehinderung.", t0 - 20 * MIN, lineId = 112))
            it.noAnswer(SourceId.WL, t0 + 4 * HOUR)
        }
        assertEquals(listOf("12"), linesNow(run, t0 + 4 * HOUR))
    }

    @Test
    fun rowsFoldOnlyWhenAllLivePartsAreDisplayTextsWithTheSameTexts() {
        val run = Run()
        val text = "Veranstaltung\nKein Betrieb"
        run.wlItems(
            t(0),
            Wl.display(1, 401, text, t0, t0 + 2 * HOUR, line = "1A"), Wl.display(2, 402, text, t0 - MIN, t0 + 2 * HOUR, line = "2A"),
            // 3A has a second text of the same cause: another set of texts, its own row.
            Wl.display(3, 403, text, t0 - 5 * MIN, t0 + 2 * HOUR, line = "3A"),
            Wl.display(4, 403, "Veranstaltung\nBetrieb ab Oper", t0 - 5 * MIN, t0 + 2 * HOUR, line = "3A"),
        )
        val rows = Board.build(run.open(), fresh(t(0)), 0, t(0)).section(SectionId.PLANNED).rows
        assertEquals(listOf("1A, 2A: Veranstaltung", "3A: Veranstaltung"), rows.map { it.title })
        assertEquals(listOf(2, 1), rows.map { it.incidentIds.size })
        assertEquals(t0 - MIN, rows[0].since)
        assertEquals(2, rows[0].stopCount)
    }

    @Test
    fun sortIsSeverityThenStatedStartThenId() {
        val run = Run()
        fun msg(n: Int, line: String, text: String, start: Long) = Wl.message("I20261212-000$n", line, "Verkehrsunfall", text, start, lineId = 100 + n)
        run.wlItems(
            t(0),
            msg(1, "1", "Linie 1: Unregelmäßige Intervalle.", t0 - 10 * MIN),
            msg(2, "2", "Linie 2: Fahrtbehinderung.", t0 - 30 * MIN),
            msg(3, "5", "Linie 5: Fahrtbehinderung.", t0 - 20 * MIN),
            msg(4, "6", "Linie 6: Kein Betrieb.", t0 - 50 * MIN),
            msg(5, "9", "Linie 9: Fahrtbehinderung.", t0 - 20 * MIN),
        )
        val rows = Board.build(run.open(), fresh(t(0)), 0, t(0)).section(SectionId.NOW).rows
        assertEquals(listOf("6", "5", "9", "2", "1"), rows.map { it.lines.single().name })
        assertEquals(listOf("U1", "U2", "1", "13A", "62", "D", "N25", "WLB"), listOf("WLB", "62", "U2", "N25", "13A", "D", "1", "U1").map { LineRef(null, it, null) }.sortedWith(Board.LINE_ORDER).map { it.name })
    }

    @Test
    fun allFreshNeedsEverySourceFreshAndComplete() {
        val now = t(10)
        fun allFresh(vararg health: SourceHealth) = Board.build(emptyList(), health.toList(), 0, now).allFresh
        val wl = health(SourceId.WL, now - 20_000)
        val oebb = health(SourceId.OEBB, now - 50_000)
        assertTrue(allFresh(wl, oebb))
        // A source nobody has heard of yet, a stale one, a refused one, one that is down.
        assertFalse(allFresh(wl))
        assertFalse(allFresh(wl, health(SourceId.OEBB, 0, outcome = "NONE")))
        assertFalse(allFresh(wl, health(SourceId.OEBB, now - Rules.V1.boardFreshMs - 1)))
        assertTrue(allFresh(wl, health(SourceId.OEBB, now - Rules.V1.boardFreshMs)))
        assertFalse(allFresh(wl, health(SourceId.OEBB, now - 50_000, outcome = "REFUSED")))
        assertFalse(allFresh(wl, health(SourceId.OEBB, now - 50_000, down = true)))
        // A partial answer is fine for the list of disruptions only when it lacks no line category.
        assertTrue(allFresh(health(SourceId.WL, now - 20_000, outcome = "PARTIAL", partial = listOf("fahrtreppeninfo")), oebb))
        assertFalse(allFresh(health(SourceId.WL, now - 20_000, outcome = "PARTIAL", partial = listOf("stoerungkurz")), oebb))
        assertFalse(allFresh(wl, health(SourceId.OEBB, now - 50_000, outcome = "PARTIAL", partial = listOf("cap"))))
    }

    @Test
    fun healthOfASourceFromItsStoredState() {
        val run = Run()
        val five = (1..5).map { Wl.device("ftazS_$it", "Station $it", "Störung bekannt.", escalator = true) }
        val none = run.engine.state().sourceState(SourceId.WL).toHealth(nextAllowedAt = 0)
        assertEquals(listOf("NONE", 0L, 0L), listOf(none.outcome, none.lastOkAt, none.lastAttemptAt))
        assertFalse(Board.fresh(none, t(0)))
        run.wl(t(0), Wl.body(five))
        val ok = run.deltas.last().sourceState.toHealth(nextAllowedAt = t(0) + 15_000)
        assertEquals(listOf("OK", t(0), 5, t(0) + 15_000), listOf(ok.outcome, ok.lastOkAt, ok.itemCount, ok.nextAllowedAt))
        assertTrue(ok.partial.isEmpty())
        assertTrue(Board.fresh(ok, t(1)))
        // A held category that is no line category leaves the source fresh.
        val held = run.wlItems(t(1)).sourceState.toHealth(0)
        assertEquals(listOf("PARTIAL", listOf("fahrtreppeninfo")), listOf(held.outcome, held.partial))
        assertTrue(Board.fresh(held, t(1)))
        val refused = run.refused(SourceId.WL, t(2), "http_403").sourceState.toHealth(0)
        assertEquals(listOf("REFUSED", "http_403", 1, t(1), t(2)), listOf(refused.outcome, refused.why, refused.consecutiveFails, refused.lastOkAt, refused.lastAttemptAt))
        assertFalse(Board.fresh(refused, t(2)))
    }

    // --- feed view --------------------------------------------------------------------------------

    @Test
    fun facilityEventsOfOnePollFoldIntoOneRowPerType() {
        val run = Run().also { it.wlItems(t(0)) }
        val a = Wl.device("ftazS_1", "Karlsplatz", "Störung bekannt.", escalator = true, line = "U1")
        val b = Wl.device("ftazS_2", "Stephansplatz", "Störung bekannt.", escalator = true, line = "U3")
        val lift = Wl.device("ftazS_3", "Volkstheater", "Störung bekannt.", line = "U2")
        val message = Wl.message("I20261212-0042", "60", "Rettungseinsatz", "Linie 60: Unregelmäßige Intervalle.", t0, lineId = 160)
        run.wlItems(t(1), a, b, message)
        run.wlItems(t(2), lift, message)
        run.wlItems(t(3), lift, message)
        val rows = FeedView.rows(run.events)
        assertEquals(listOf(FeedType.BASELINE, FeedType.NEW, FeedType.NEW, FeedType.NEW, FeedType.ENDED), rows.map { it.type })
        // The line row comes first in its poll (kind order), the two escalators are one row.
        assertEquals(listOf(1, 1, 2, 1, 2), rows.map { it.count })
        val folded = rows[2]
        assertEquals(2, folded.eventIds.size)
        assertEquals(Kind.ESCALATOR, folded.kind)
        assertNull(folded.incidentId)
        assertNull(folded.title)
        assertEquals(listOf("U1", "U3"), folded.lines)
        assertEquals(Audience.QUIET, folded.audience)
        val single = rows[3]
        assertEquals("Volkstheater", single.title)
        assertEquals(Kind.LIFT, single.kind)
        assertEquals(Operator.WL, single.operator)
        // The two escalators ended in the same poll with the same bounds: the folded row keeps them.
        val ended = rows[4]
        assertEquals(Pair(t(1), t(2)), ended.endedBetween)
        assertNull(ended.evidence)
        assertNull(rows[0].operator)
        assertEquals(run.events.map { it.id }, rows.flatMap { it.eventIds })
    }

    @Test
    fun aLineRowCarriesFacetsEvidenceAndBounds() {
        val run = Run().also { it.wlItems(t(0)) }
        fun message(end: Long? = null) = Wl.message("I20261212-0042", "60", "Rettungseinsatz", "Linie 60: Unregelmäßige Intervalle.", t0, end = end, lineId = 160)
        run.wlItems(t(1), message())
        run.wlItems(t(2), message(end = t0 + 45_000))
        run.wlItems(t(3))
        run.wlItems(t(4))
        val rows = FeedView.rows(run.events.reversed())
        assertEquals(listOf(FeedType.ENDED, FeedType.UPDATED, FeedType.NEW, FeedType.BASELINE), rows.map { it.type })
        assertEquals(EndEvidence.ABSENT_AFTER_STATED_END, rows[0].evidence)
        assertEquals(Pair(t(2), t(3)), rows[0].endedBetween)
        assertEquals(listOf("EXPECTED_END"), rows[1].facets)
        assertEquals(listOf("60"), rows[2].lines)
        assertEquals(Severity.INFO, rows[2].severity)
        assertFalse(rows[2].catchUp)
        assertNull(rows[2].seenBetween)
    }

    @Test
    fun catchUpRowsCarryTheTwoPollsBetweenWhichItHappened() {
        val run = Run().also { it.wlItems(t(0), Wl.device("ftazS_3", "Volkstheater", "Störung bekannt.")) }
        val later = t(0) + 4 * HOUR
        run.wlItems(later, Wl.message("I20261212-0042", "60", "Rettungseinsatz", "Linie 60: Unregelmäßige Intervalle.", later - 5 * MIN, lineId = 160))
        run.wlItems(later + 30_000)
        val rows = FeedView.rows(run.events)
        val new = rows.single { it.type == FeedType.NEW }
        assertTrue(new.catchUp)
        assertEquals(Pair(t(0), later), new.seenBetween)
        val ended = rows.single { it.type == FeedType.ENDED && it.kind == Kind.LIFT }
        assertTrue(ended.catchUp)
        assertEquals(Pair(t(0), later), ended.endedBetween)
    }

    @Test
    fun filterPresets() {
        val run = Run().also {
            it.wlItems(t(0))
            it.him(t(0), Him.body())
        }
        run.wlItems(
            t(1),
            Wl.message("I20261212-0042", "60", "Rettungseinsatz", "Linie 60: Unregelmäßige Intervalle.", t0, lineId = 160),
            Wl.display(1974, 466, "Bauarbeiten\nBusse halten Salvatorianerplatz", t0 - HOUR, t0 + 5 * HOUR, line = "66A"),
            Wl.device("ftazS_1", "Karlsplatz", "Störung bekannt."),
            Wl.device("ftazS_2", "Karlsplatz", "Störung bekannt.", escalator = true),
        )
        run.him(t(1), Him.body(Him.Msg(9000003, "Bauarbeiten im Westen", "Schienenersatzverkehr.", from = Him.OUTSIDE_A, to = Him.OUTSIDE_B)))
        fun pass(filter: FeedFilter) = run.events.filter { FeedView.matches(filter, it) }.map { it.kind?.name ?: it.type.name }
        assertEquals(listOf("BASELINE", "BASELINE", "LINE", "LIFT"), pass(FeedFilter.ALL))
        assertEquals(listOf("LINE"), pass(FeedFilter.DISRUPTIONS))
        // The planned notice has kind LINE too; the hidden railway works pass no filter.
        assertEquals(listOf("LINE"), pass(FeedFilter.PLANNED))
        assertEquals(listOf("LIFT", "ESCALATOR"), pass(FeedFilter.FACILITIES))
        assertEquals(1, run.events.count { it.audience == Audience.HIDDEN })
    }
}
