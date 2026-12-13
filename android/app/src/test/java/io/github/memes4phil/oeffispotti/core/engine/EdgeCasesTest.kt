package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import io.github.memes4phil.oeffispotti.core.source.WlAdapter
import io.github.memes4phil.oeffispotti.core.text.Normalize
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cases outside the recordings: a part that reopens and a new part of the same event in one poll, the times of an
 * end, the stated start when parts leave, a held-over message, stated ends in fields, a learned line name and a
 * renamed category.
 */
class EdgeCasesTest {
    private val t0 = at("2026-12-13T10:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L

    private val lift = Wl.device("ftazS_1", "Musterplatz", "Defekt")

    /** A run whose baseline holds only a lift, so that everything after it is news. */
    private fun run(): Run = Run().also { it.wlItems(t(0), lift) }

    private fun message(name: String, line: String, lineId: Int, reason: String, start: Long, status: String = "active", end: Long? = null, description: String = "Linie $line: Verspätungen.") =
        Wl.message(name, line, reason, description, start, lineId = lineId, status = status, end = end)

    private fun display(stop: Int, lineId: Int, line: String, text: String, start: Long) = Wl.display(stop, lineId, text, start, line = line)

    @Test
    fun aMessageThatReopensTakesTheNewDisplayTextOfItsEventInTheSamePoll() {
        val run = run()
        val m = message("I20261213-0001", "60", 160, "Rettungseinsatz", t0 - MIN)
        run.wlItems(t(1), lift, m)
        run.wlItems(t(2), lift)
        run.wlItems(t(3), lift)
        // Back inside 24 hours, together with a display text naming its reason.
        run.wlItems(t(10), lift, m, display(9001, 160, "60", "Fahrtbehinderung\nRettungseinsatz", t(9)))
        assertEquals(listOf("NEW wl:lang:I20261213-0001", "ENDED wl:lang:I20261213-0001", "REOPENED wl:lang:I20261213-0001"), run.eventLines())
        val incident = run.incident("wl:lang:I20261213-0001")
        assertEquals(Status.ACTIVE, incident.status)
        assertEquals(LinkRule.L1, incident.parts.single { it.key.startsWith("wl:kurz:") }.link.rule)
    }

    @Test
    fun aDisplayTextThatReopensTakesASecondTextOfTheSameCause() {
        val run = run()
        val first = display(9101, 161, "61", "Fahrtbehinderung\nRettungseinsatz", t0)
        run.wlItems(t(1), lift, first)
        run.wlItems(t(2), lift)
        run.wlItems(t(3), lift)
        run.wlItems(t(10), lift, first, display(9102, 161, "61", "Rettungseinsatz\nBetrieb ab Musterplatz", t(9)))
        assertEquals(1, run.eventLines().count { it.startsWith("NEW") })
        assertEquals("REOPENED", run.events.last().type.name)
        assertEquals(LinkRule.L2, run.incidents().single { it.key.startsWith("wl:kurz:161") }.parts.single { it.link.rule != LinkRule.FOUNDER }.link.rule)
    }

    @Test
    fun endedBetweenNeverPutsTheFirstAbsenceBeforeTheLastSight() {
        val run = run()
        val m = message("I20261213-0003", "63", 163, "Rettungseinsatz", t0 - MIN)
        val text = display(9301, 163, "63", "Fahrtbehinderung\nRettungseinsatz", t0)
        run.wlItems(t(1), lift, m, text)
        run.wlItems(t(2), lift, m) // the text is absent once
        run.wlItems(t(3), lift, message("I20261213-0003", "63", 163, "Rettungseinsatz", t0 - MIN, status = "resolved", end = t(3) - 10_000))
        val ended = run.events.single { it.type == FeedType.ENDED }
        assertEquals("SOURCE_STATUS", ended.detail["evidence"]!!.let { (it as JsonPrimitive).content })
        val between = (ended.detail["endedBetween"] as JsonArray).map { SourceTime.parseIso((it as JsonPrimitive).content)!! }
        assertTrue("ended between $between", between[0] <= between[1])
        assertEquals(listOf(t(3), t(3)), between)
        val end = run.incident("wl:lang:I20261213-0003").end!!
        assertEquals(t(3) - 10_000, end.statedEnd)
    }

    @Test
    fun theStatedStartOfADisplayOnlyIncidentNeverMovesLater() {
        val run = run()
        val early = display(9401, 164, "64", "Fahrtbehinderung\nFalschparker", at("2026-12-13T09:00:00"))
        val late = display(9402, 164, "64", "Falschparker\nBetrieb ab Musterplatz", at("2026-12-13T09:40:00"))
        run.wlItems(t(1), lift, early, late)
        run.wlItems(t(2), lift, late)
        run.wlItems(t(3), lift, late) // the 09:00 text has ended
        val incident = run.incident("wl:kurz:164")
        assertEquals(EndEvidence.ABSENT_2, incident.parts.single { it.text?.body?.startsWith("Fahrtbehinderung") == true }.end?.evidence)
        assertEquals(at("2026-12-13T09:00:00"), incident.times.statedStart)
        assertEquals(at("2026-12-13T09:00:00"), incident.activePeriod.start)
    }

    @Test
    fun theStartOfTheMessageStaysWhenTheMessageLeaves() {
        val run = run()
        val m = message("I20261213-0005", "65", 165, "Verkehrsunfall", at("2026-12-13T10:00:00"))
        val text = display(9501, 165, "65", "Fahrtbehinderung\nVerkehrsunfall", at("2026-12-13T09:58:00"))
        run.wlItems(t(1), lift, m, text)
        run.wlItems(t(2), lift, text)
        run.wlItems(t(3), lift, text) // the message part has ended, the text stays
        val incident = run.incident("wl:lang:I20261213-0005")
        assertEquals(Status.ACTIVE, incident.status)
        assertFalse(incident.parts.single { it.key.startsWith("wl:lang:") }.open)
        assertEquals(at("2026-12-13T10:00:00"), incident.times.statedStart)
    }

    @Test
    fun aHeldOverMessageIsLiveSoASecondMessageDoesNotJoinByL3() {
        val run = run()
        val first = message("I20261213-0007", "66", 166, "Weichenstörung", t0 - MIN)
        val text = display(9601, 166, "66", "Fahrtbehinderung\nWeichenstörung", t0)
        run.wlItems(t(1), lift, first, text)
        // The first message is absent once (held over) when a second one of the same line and reason appears.
        run.wlItems(t(2), lift, text, message("I20261213-0008", "66", 166, "Weichenstörung", t(2) - 10_000))
        assertEquals(listOf("NEW wl:lang:I20261213-0007", "NEW wl:lang:I20261213-0008"), run.eventLines())
        assertEquals(1, run.incident("wl:lang:I20261213-0008").parts.size)
    }

    @Test
    fun timeEndOfAnActiveMessageIsAStatedEndAlsoWhenTheTextStatesAnEstimate() {
        val run = run()
        val end = t(2)
        val m = message(
            "I20261213-0009", "67", 167, "Schadhaftes Fahrzeug", t0 - MIN, end = end,
            description = "Linie 67: Verspätungen. Voraussichtliche Dauer: 10:30 Uhr.",
        )
        run.wlItems(t(1), lift, m)
        assertEquals("text", run.incident("wl:lang:I20261213-0009").expectedEnd.from)
        run.wlItems(t(3), lift)
        run.wlItems(t(4), lift)
        val ended = run.incident("wl:lang:I20261213-0009").end!!
        assertEquals(EndEvidence.ABSENT_AFTER_STATED_END, ended.evidence)
        assertEquals(end, ended.statedEnd)
    }

    @Test
    fun theStatedPeriodEndOfAnOebbMessageCountsAlsoWithOpenEndWords() {
        val run = Run()
        val msg = Him.Msg(9000001, "Bauarbeiten", "Ende nicht absehbar.", from = Him.INSIDE_A, to = Him.INSIDE_B, eDate = "20261213", eTime = "100000")
        run.him(at("2026-12-13T09:00:00"), Him.body(Him.Msg(9000002, "Sonstiges", "Text.", from = Him.INSIDE_A)))
        run.him(at("2026-12-13T09:01:00"), Him.body(msg, Him.Msg(9000002, "Sonstiges", "Text.", from = Him.INSIDE_A)))
        run.him(at("2026-12-13T10:05:00"), Him.body(Him.Msg(9000002, "Sonstiges", "Text.", from = Him.INSIDE_A)))
        run.him(at("2026-12-13T10:06:00"), Him.body(Him.Msg(9000002, "Sonstiges", "Text.", from = Him.INSIDE_A)))
        val incident = run.incident("oebb:him:9000001")
        assertEquals("NOT_FORESEEABLE", incident.expectedEnd.kind.name)
        assertEquals(EndEvidence.ABSENT_AFTER_STATED_END, incident.end!!.evidence)
        assertEquals(at("2026-12-13T10:00:00"), incident.end!!.statedEnd)
    }

    @Test
    fun learningTheNameOfALineIsNotAnUpdate() {
        val run = run()
        val text = Wl.display(9901, 777, "Fahrtbehinderung\nFalschparker", t0) // no relatedLines: labelled "#777"
        run.wlItems(t(1), lift, text)
        assertEquals(listOf("#777"), run.incident("wl:kurz:777").lines.map { it.name })
        run.wlItems(t(2), lift, text, message("I20261213-0011", "77A", 777, "Schadhaftes Fahrzeug", t(2) - 10_000))
        assertEquals(listOf("77A"), run.incident("wl:kurz:777").lines.map { it.name })
        assertTrue(run.events.none { it.type == FeedType.UPDATED })
        // A real change of the lines still counts.
        assertTrue(Derive.onlyNamesLearned("#777", "77A"))
        assertTrue(Derive.onlyNamesLearned("#777,13A", "13A,77A"))
        assertFalse(Derive.onlyNamesLearned("13A", "14A"))
        assertFalse(Derive.onlyNamesLearned("#777", "77A,78A"))
        assertFalse(Derive.onlyNamesLearned("13A,#777", "13A"))
    }

    @Test
    fun aRenamedCategoryIsAChangedItemAndTheReplayEqualsTheLiveRun() {
        val run = run()
        val text = display(9951, 180, "80", "Fahrtbehinderung\nFalschparker", t0)
        run.wlItems(t(1), lift, text)
        val renamed = renameCategory(Wl.body(lift, text), 3, "stoerungkurz_neu")
        run.wl(t(2), renamed)
        run.wl(t(3), renamed)
        val changed = run.deltas[2].rawChanges.single { it.rawId == "R9951-180" }
        assertEquals("CHANGED", changed.change.name)
        // The usual categories keep the plain hash of section 2.
        val plain = (WlAdapter.read(200, Wl.body(lift, text)) as SourceAnswer.Ok).items.single { it.rawId == "R9951-180" }
        assertEquals(Normalize.contentHash(plain.json), plain.contentHash)
        val odd = (WlAdapter.read(200, renamed) as SourceAnswer.Ok).items.single { it.rawId == "R9951-180" }
        assertEquals("stoerungkurz_neu", odd.category)
        assertNotEquals(plain.contentHash, odd.contentHash)

        val replayed = Replay.run(run.logged().asSequence())
        assertEquals(run.engine.state().incidents(), replayed.state.incidents())
        assertEquals(run.engine.state().parts(), replayed.state.parts())
        assertEquals(run.events, replayed.deltas.flatMap { it.events })
    }

    private fun renameCategory(body: String, id: Int, name: String): String {
        val root = Json.parseToJsonElement(body).jsonObject
        val data = root.getValue("data").jsonObject
        val categories = JsonArray(
            listOf(1 to "aufzugsinfo", 2 to "stoerunglang", 3 to "stoerungkurz", 4 to "fahrtreppeninfo").map { (k, v) ->
                buildJsonObject {
                    put("id", k)
                    put("name", if (k == id) name else v)
                }
            },
        )
        val items = data.getValue("trafficInfos").jsonArray
        return JsonObject(root + ("data" to JsonObject(mapOf("trafficInfoCategories" to categories, "trafficInfos" to items)))).toString()
    }
}
