package io.github.memes4phil.oeffispotti.core

import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.engine.Replay
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.text.EffectTable
import io.github.memes4phil.oeffispotti.core.text.Normalize
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The numbers of the design on the recorded Wiener Linien answers: raw items in, parts and incidents
 * out, and the events of the evening. Tests that need the phone recordings are skipped when those are
 * not on the machine.
 */
class RecordedAnswersTest {
    private fun single(at: Long, body: String): Run = Run().also { it.wl(at, body) }

    private fun counts(run: Run): Triple<Int, Int, Int> {
        val delta = run.deltas.last()
        return Triple(delta.poll.itemCount!!, run.engine.state().parts().size, run.incidents().size)
    }

    private fun sections(run: Run, now: Long): List<Int> {
        val board = Board.build(run.open(), emptyList(), 0, now)
        return listOf(SectionId.NOW, SectionId.PLANNED, SectionId.LONG_RUNNING, SectionId.FACILITIES).map { id -> board.sections.single { it.id == id }.incidentCount }
    }

    @Test
    fun pc1657Gives62PartsAnd51IncidentsFrom113RawItems() {
        val run = single(Recorded.pcAt, Recorded.pcAll4())
        assertEquals(Triple(113, 62, 51), counts(run))
        val parts = run.engine.state().parts()
        assertEquals(mapOf("stoerunglang" to 4, "stoerungkurz" to 24, "aufzugsinfo" to 8, "fahrtreppeninfo" to 26), parts.groupingBy { it.rawCategory }.eachCount())
        // 13 incidents founded by a display text; 11 display parts joined a message or a sibling.
        val founders = parts.filter { it.part.link.rule == LinkRule.FOUNDER }.groupingBy { it.rawCategory }.eachCount()
        assertEquals(mapOf("stoerunglang" to 4, "stoerungkurz" to 13, "aufzugsinfo" to 8, "fahrtreppeninfo" to 26), founders)
        assertEquals(mapOf(LinkRule.L1 to 9, LinkRule.L2 to 2), parts.filter { it.part.link.rule != LinkRule.FOUNDER }.groupingBy { it.part.link.rule }.eachCount())
        assertEquals(113, parts.sumOf { it.members.size })

        // Display texts: 22 distinct texts, 24 parts (one text sits on three lines), 15 parts with more than one copy.
        val displays = parts.filter { it.part.type == PartType.DISPLAY }
        assertEquals(22, displays.map { it.facts.normText }.toSet().size)
        assertEquals(15, displays.count { it.members.size > 1 })
        assertEquals(12, displays.count { it.part.category == Category.WORKS })
        assertEquals(12, displays.count { it.part.category == Category.DISRUPTION })
        // The label came from relatedLines on all 20 parts that have a line; 4 parts have none.
        assertEquals(mapOf("relatedLines" to 20, null to 4), displays.groupingBy { it.facts.labelFrom }.eachCount())
        // Every text matches a row of the effect table.
        assertTrue(parts.none { it.part.effectRule == null })
        assertTrue(run.deltas.last().anomalies.isEmpty())

        assertEquals(listOf(7, 7, 3, 34), sections(run, Recorded.pcAt))
        // One BASELINE event and nothing else.
        assertEquals(listOf(FeedType.BASELINE), run.events.map { it.type })
        assertEquals("""{"incidents":51,"rawItems":113}""", run.events.single().detail.toString())
        assertEquals(113, run.deltas.last().rawChanges.count { it.change == ChangeKind.APPEARED })

        // Expected end of the 17 line and stop incidents: from text 2, from time.end 1, display end only 12, nothing 2.
        val lineOrStop = run.incidents().filter { it.kind == Kind.LINE || it.kind == Kind.STOP }
        assertEquals(17, lineOrStop.size)
        assertEquals(2, lineOrStop.count { it.expectedEnd.from == "text" })
        assertEquals(1, lineOrStop.count { it.expectedEnd.from == "field:time.end" })
        assertEquals(12, lineOrStop.count { it.expectedEnd.kind == ExpectedEndKind.UNKNOWN && it.displayUntil != null })
        assertEquals(2, lineOrStop.count { it.expectedEnd.kind == ExpectedEndKind.UNKNOWN && it.displayUntil == null })
    }

    @Test
    fun line31At1657IsOneIncidentOfFourPartsAndEightRawItems() {
        val run = single(Recorded.pcAt, Recorded.pcAll4())
        val i = run.incident("wl:lang:I20261212-0029")
        assertEquals("wl:lang:I20261212-0029@20261212T155738Z", i.id)
        assertEquals("31: Falschparker", i.title)
        assertEquals(Kind.LINE, i.kind)
        assertEquals(Category.DISRUPTION, i.category)
        assertEquals(Status.ACTIVE, i.status)
        assertEquals(Severity.WARNING, i.severity)
        assertEquals("kurzfuehrung", i.effectRule)
        assertEquals("""{"alertCauseId":71,"alertCause":"vehicle on the line","reasonId":25,"reasonName":"Falschparker"}""", i.causeRaw.toString())
        assertEquals(listOf(2160, 2161, 2162, 2193, 2195, 2196, 2198), i.stops)
        assertEquals(131, i.lines.single().id)
        assertEquals("ptTram", i.lines.single().type)
        assertEquals(at("2026-12-12T16:15:00"), i.activePeriod.start)
        assertNull(i.activePeriod.end)
        assertEquals(at("2026-12-12T17:09:00"), i.expectedEnd.at)
        assertEquals("field:time.end", i.expectedEnd.from)
        assertEquals("2026-12-12T17:09:00.000+0100", i.expectedEnd.raw)
        assertNull(i.displayUntil)
        assertEquals(1, i.followUp)
        assertEquals("I20261212-0029-F01", i.text.headRawId)
        assertEquals("Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.", i.text.body)
        assertEquals(4, i.parts.size)
        assertEquals(8, i.sources.size)
        // The root was never seen: sourceCreated is unknown; the follow-up's own creation time is in the timeline.
        assertNull(i.times.sourceCreated)
        assertEquals(FirstSeenKind.BASELINE, i.firstSeenDetail.kind)
        assertEquals(listOf("FIRST_SEEN", "FOLLOW_UP", "PART_JOINED", "PART_JOINED", "PART_JOINED"), i.timeline.map { it.type })
        assertEquals(at("2026-12-12T16:20:00"), i.timeline[1].sourceAt)
        // The display copy R2198-131 was stamped before the stated start of the message; each part keeps its own.
        val part = i.parts.single { it.key == "wl:kurz:131:a6cfad5728e1" }
        assertEquals(at("2026-12-12T16:09:17"), part.statedStart)
        assertEquals(4, part.copies)
        assertEquals("31", part.line)
        assertEquals(LinkRule.L1, part.link.rule)
        assertEquals("R2160-131", part.text?.headRawId)
        assertEquals("Fahrtbehinderung\nFalschparker", part.text?.body)
        assertEquals("fahrtbehinderung", part.effectRule)
    }

    @Test
    fun theSameNoticeOnThreeLinesIsThreeIncidents() {
        val run = single(Recorded.pcAt, Recorded.pcAll4())
        val saturday = run.incidents().filter { it.key.endsWith(":36fca34a0dc6") }
        assertEquals(listOf("1A: Einkaufssamstag", "2A: Einkaufssamstag", "3A: Einkaufssamstag"), saturday.map { it.title })
        assertEquals(listOf(6, 10, 22), saturday.map { it.parts.single().copies })
        assertTrue(saturday.all { it.category == Category.WORKS && it.severity == Severity.SEVERE && !it.longRunning })
        assertTrue(saturday.all { it.displayUntil == at("2026-12-12T19:30:00") })
        assertEquals(listOf("09:40:07", "09:40:37", "16:29:48").map { at("2026-12-12T$it") }, saturday.map { it.times.statedStart })
        // 13A has the same cause word in three other texts: one incident with three parts.
        val thirteen = run.incidents().single { it.lines.map { l -> l.name } == listOf("13A") }
        assertEquals(3, thirteen.parts.size)
        assertEquals(5, thirteen.sources.size)
        assertEquals(listOf(LinkRule.FOUNDER, LinkRule.L2, LinkRule.L2), thirteen.parts.map { it.link.rule })
        // Line 71: the message and five display texts.
        val line71 = run.incident("wl:lang:I20261212-0020")
        assertEquals(6, line71.parts.size)
        assertEquals(9, line71.sources.size)
        assertEquals(at("2026-12-12T23:30:00"), line71.displayUntil)
    }

    /** Raw items, parts, incidents, then NOW, PLANNED, LONG_RUNNING and devices. */
    private val phoneTable = listOf(
        listOf(64, 58, 54, 4, 3, 3, 44),
        listOf(63, 58, 54, 4, 3, 3, 44),
        listOf(62, 57, 53, 4, 3, 3, 43),
        listOf(62, 57, 53, 4, 3, 3, 43),
        listOf(63, 58, 54, 4, 3, 3, 44),
        listOf(64, 59, 55, 5, 3, 3, 44),
        listOf(63, 58, 54, 5, 3, 3, 43),
        listOf(64, 59, 55, 5, 3, 3, 44),
        listOf(63, 58, 54, 4, 3, 3, 44),
        listOf(63, 58, 54, 4, 3, 3, 44),
        listOf(62, 57, 53, 4, 3, 3, 43),
    )

    @Test
    fun everyPhoneAnswerAsASinglePoll() {
        val phone = Recorded.phone()
        assertEquals(11, phone.size)
        phone.forEachIndexed { index, file ->
            val run = single(file.at, file.body)
            val (raw, parts, incidents) = counts(run)
            assertEquals(file.name, phoneTable[index], listOf(raw, parts, incidents) + sections(run, file.at))
            assertTrue(file.name, run.engine.state().parts().none { it.part.effectRule == null })
        }
        // 21:23: the resolved root and its live follow-up are one part; four display texts joined a sibling.
        val first = single(phone[0].at, phone[0].body)
        val u2 = first.incident("wl:lang:I20261212-0041")
        assertEquals("U2: Schadhaftes Fahrzeug", u2.title)
        assertEquals(Status.ACTIVE, u2.status)
        assertEquals(Severity.INFO, u2.severity)
        assertEquals("nachwirkung", u2.effectRule)
        assertEquals(1, u2.followUp)
        assertEquals("I20261212-0041-F01", u2.text.headRawId)
        assertEquals(at("2026-12-12T21:15:00"), u2.times.statedStart)
        assertEquals(at("2026-12-12T21:16:00"), u2.times.sourceCreated)
        assertEquals(2, u2.sources.size)
        assertEquals(4, first.engine.state().parts().count { it.part.link.rule == LinkRule.L2 })
    }

    private fun describe(run: Run): List<String> = run.events.map { e ->
        val time = DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(e.at).atZone(VIENNA))
        "$time ${e.type} ${e.audience} ${e.kind ?: "-"} ${e.incidentId?.substringBefore('@') ?: "-"}"
    }

    private val runA = listOf(
        "21:23:18 BASELINE SYSTEM - -",
        "21:35:00 NEW QUIET ESCALATOR wl:esc:ftazS_610",
        "21:35:00 ENDED QUIET LIFT wl:lift:ftazS_1016592",
        "21:40:01 NEW QUIET ESCALATOR wl:esc:ftazS_126",
        "21:40:01 ENDED QUIET LIFT wl:lift:ftazS_1354573",
        "21:55:01 UPDATED MAIN LINE wl:lang:I20261212-0042",
        "21:55:01 NEW MAIN LINE wl:lang:I20261212-0043",
        "22:09:50 NEW QUIET ESCALATOR wl:esc:ftazS_245",
        "22:09:50 ENDED QUIET ESCALATOR wl:esc:ftazS_610",
        "22:13:49 ENDED MAIN LINE wl:lang:I20261212-0042",
    )

    @Test
    fun the11PhoneAnswersAs11ConsecutivePolls() {
        val phone = Recorded.phone()
        val run = Run()
        phone.forEach { run.wl(it.at, it.body) }
        assertEquals(runA, describe(run))
        assertEquals(mapOf(FeedType.BASELINE to 1, FeedType.NEW to 4, FeedType.UPDATED to 1, FeedType.ENDED to 4), run.events.groupingBy { it.type }.eachCount())
        assertEquals("""{"incidents":54,"rawItems":64}""", run.events.first().detail.toString())

        // Log: 68 appeared, 5 changed, 6 gone.
        val log = run.deltas.flatMap { it.rawChanges }.groupingBy { it.change }.eachCount()
        assertEquals(mapOf(ChangeKind.APPEARED to 68, ChangeKind.CHANGED to 5, ChangeKind.GONE to 6), log)

        // One event would notify: the new message on line 95A, seen 61.5 s after it was created.
        val notify = run.events.single { it.wouldNotify }
        assertEquals("wl:lang:I20261212-0043@20261212T205501Z", notify.incidentId)
        assertEquals("95A: Verspätungen", notify.title)
        assertEquals(listOf("95A"), notify.lines)
        assertEquals(Severity.INFO, notify.severity)
        assertTrue(notify.detail.toString().startsWith("""{"lagMs":61535,"""))
        assertFalse(notify.catchUp)

        // The update of line 60: the expected end went from unknown to 22:11.
        val updated = run.events.single { it.type == FeedType.UPDATED }
        assertEquals(
            """{"facets":["EXPECTED_END"],"from":{"EXPECTED_END":"UNKNOWN"},"to":{"EXPECTED_END":"AT:${at("2026-12-12T22:11:00") / MIN}"}}""",
            updated.detail.toString(),
        )
        // Its end: gone after its stated end, between 22:09:50 and 22:11:19.
        val ended = run.events.last()
        assertEquals(
            """{"evidence":"ABSENT_AFTER_STATED_END","endedBetween":["2026-12-12T22:09:50.012+01:00","2026-12-12T22:11:19.853+01:00"],"statedEnd":"2026-12-12T22:11:00.000+01:00"}""",
            ended.detail.toString(),
        )
        val line60 = run.incident("wl:lang:I20261212-0042")
        assertEquals(Status.RESOLVED, line60.status)
        assertEquals(EndEvidence.ABSENT_AFTER_STATED_END, line60.end!!.evidence)
        assertEquals(at("2026-12-12T21:20:00"), line60.times.statedStart)
        assertEquals(at("2026-12-12T21:21:00"), line60.times.sourceCreated)

        // The escalator that is absent only in the last answer stays open at streak 1.
        val waiting = run.engine.state().parts().single { it.part.key == "wl:esc:ftazS_259" }
        assertTrue(waiting.part.open)
        assertEquals(1, waiting.missStreak)
        // The four silent device changes are in the timelines, not in the feed.
        val silent = run.incidents().flatMap { i -> i.timeline.filter { it.type == "SILENT_CHANGE" }.map { it.rawId } }.sortedBy { it }
        assertEquals(listOf("ftazS_245", "ftazS_255", "ftazS_575", "ftazS_610"), silent)

        // Replay from the log gives the same parts, incidents and events.
        val replayed = Replay.run(run.logged().asSequence())
        assertEquals(run.engine.state().incidents(), replayed.state.incidents())
        assertEquals(run.engine.state().parts(), replayed.state.parts())
        assertEquals(run.events, replayed.deltas.flatMap { it.events })
    }

    @Test
    fun failedRefusedAndSkippedPollsBeforeEveryAnswerChangeNothing() {
        val phone = Recorded.phone()
        val plain = Run()
        phone.forEach { plain.wl(it.at, it.body) }
        val noisy = Run()
        for (file in phone) {
            noisy.noAnswer(SourceId.WL, file.at - 20_000)
            noisy.wl(file.at - 15_000, """{"message":{"value":"limit","messageCode":316}}""")
            noisy.skipped(SourceId.WL, file.at - 10_000)
            noisy.wl(file.at, file.body)
        }
        assertEquals(44, noisy.deltas.size)
        assertEquals(
            mapOf(PollOutcomeKind.NO_ANSWER to 11, PollOutcomeKind.REFUSED to 11, PollOutcomeKind.SKIPPED to 11, PollOutcomeKind.OK to 11),
            noisy.deltas.groupingBy { it.poll.outcome }.eachCount(),
        )
        assertEquals("mc_316", noisy.deltas[1].poll.why)
        // Two failures in a row never reach the third, so no source event is written either.
        assertEquals(describe(plain), describe(noisy))
        assertEquals(plain.deltas.flatMap { it.rawChanges }.map { it.rawId to it.change }, noisy.deltas.flatMap { it.rawChanges }.map { it.rawId to it.change })
        assertEquals(plain.incidents(), noisy.incidents())
        // No failed, refused or skipped poll wrote a log row or touched an incident.
        assertTrue(noisy.deltas.filter { it.poll.outcome != PollOutcomeKind.OK }.all { it.rawChanges.isEmpty() && it.parts.isEmpty() && it.incidents.isEmpty() && it.events.isEmpty() })
        val replayed = Replay.run(noisy.logged().asSequence())
        assertEquals(noisy.engine.state().incidents(), replayed.state.incidents())
        assertEquals(noisy.events, replayed.deltas.flatMap { it.events })
    }

    @Test
    fun aBlindGapBetweenTheAfternoonAndTheEvening() {
        val phone = Recorded.phone()
        val run = Run()
        run.wl(Recorded.pcAt, Recorded.pcAll4())
        phone.take(3).forEach { run.wl(it.at, it.body) }
        val events = run.events
        assertEquals(mapOf(FeedType.BASELINE to 1, FeedType.NEW to 14, FeedType.ENDED to 11), events.groupingBy { it.type }.eachCount())
        // 2 line messages, 4 lifts and 8 escalators are new; all of it is catch-up and nothing would notify.
        assertEquals(mapOf(Kind.LINE to 2, Kind.LIFT to 4, Kind.ESCALATOR to 8), events.filter { it.type == FeedType.NEW }.groupingBy { it.kind }.eachCount())
        assertTrue(events.filter { it.incidentId != null }.all { it.catchUp && !it.wouldNotify })
        val ended = events.filter { it.type == FeedType.ENDED }
        assertTrue(ended.all { it.detail.toString().contains(""""endedBetween":["2026-12-12T16:57:38.000+01:00","2026-12-12T21:23:18.484+01:00"]""") })
        assertEquals(6, ended.count { it.detail.toString().contains("ABSENT_AFTER_STATED_END") })
        assertEquals(
            setOf("12: Verkehrsunfall", "31: Falschparker", "1A: Einkaufssamstag", "2A: Einkaufssamstag", "3A: Einkaufssamstag", "13A: Einkaufssamstag"),
            ended.filter { it.detail.toString().contains("ABSENT_AFTER_STATED_END") }.map { it.title }.toSet(),
        )
        // Line 71 stays one incident although its message is gone: 6 parts, 5 still open, no event.
        val line71 = run.incidents().filter { i -> i.lines.any { it.name == "71" } }.single()
        assertEquals("wl:lang:I20261212-0020@20261212T155738Z", line71.id)
        assertEquals(Status.ACTIVE, line71.status)
        assertEquals(6, line71.parts.size)
        assertEquals(5, line71.parts.count { it.open })
        assertEquals(Severity.WARNING, line71.severity)
        assertEquals("71: Demonstration", line71.title)
        assertTrue(events.none { it.incidentId == line71.id })
        // The afternoon "60: Rettungseinsatz" (display texts) ended; the evening one (a message) is new: two incidents.
        val line60 = run.incidents().filter { it.title == "60: Rettungseinsatz" }
        assertEquals(listOf(Status.RESOLVED, Status.ACTIVE), line60.sortedBy { it.times.firstSeen }.map { it.status })
        // 40 incidents continue across the gap.
        assertEquals(40, run.open().count { it.times.firstSeen == Recorded.pcAt })
    }

    @Test
    fun theDefaultCallWithoutEscalatorsIsHeldForFivePolls() {
        val run = Run()
        var t = Recorded.pcAt
        run.wl(t, Recorded.pcAll4())
        val outcomes = ArrayList<String>()
        repeat(7) {
            t += 30_000
            val delta = run.wl(t, Recorded.pcDefault())
            outcomes += "${delta.poll.outcome} ${delta.poll.why} ${delta.events.size}"
        }
        assertEquals(
            List(5) { "PARTIAL held:fahrtreppeninfo 0" } + listOf("OK  0", "OK  26"),
            outcomes,
        )
        assertTrue(run.events.takeLast(26).all { it.type == FeedType.ENDED && it.kind == Kind.ESCALATOR })
        assertEquals(26, run.deltas[6].rawChanges.count { it.change == ChangeKind.GONE })
        assertEquals(87, run.deltas[1].poll.itemCount)
        val replayed = Replay.run(run.logged().asSequence())
        assertEquals(run.engine.state().incidents(), replayed.state.incidents())
        assertEquals(run.deltas.map { it.poll.outcome to it.poll.why }, replayed.deltas.map { it.poll.outcome to it.poll.why })
    }

    @Test
    fun allRecordedTextsMatchARowOfTheEffectTable() {
        val bodies = listOf(Recorded.pcAll4(), Recorded.pcDefault())
        val texts = bodies.flatMap { Wl.items(it) }.mapNotNull { item ->
            when ((item["refTrafficInfoCategoryId"] as? JsonPrimitive)?.content) {
                "2" -> (item["description"] as? JsonPrimitive)?.content
                "3" -> (item["title"] as? JsonPrimitive)?.content
                else -> null
            }
        }.map { Normalize.n1(it) }.toSet()
        assertEquals(26, texts.size)
        assertTrue(texts.all { EffectTable.of(it, Category.DISRUPTION).rule != null })
    }
}
