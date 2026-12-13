package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.with
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision 2026-12-13 (build 7), incident rules sections 1, 2.3 and 3.3: the lines of a control-centre message are the
 * union over its live members (root and follow-ups, present or held over one absence). A follow-up adds lines and
 * never narrows them; a line leaves only when no live member names it any more. Invented copy of a case seen on the
 * phone: one root on three lines, three single-line follow-ups 13 minutes later, display texts 6 minutes after that.
 */
class MultiLineMessageTest {
    private val lift = Wl.device("ftazS_1", "Musterplatz", "Defekt")
    private val root = "I20261213-1701"
    private val key = "wl:lang:$root"
    private val start = at("2026-12-13T19:35:00")

    private val p02 = at("2026-12-13T19:37:00")
    private val p03 = at("2026-12-13T19:50:00")
    private val p04 = at("2026-12-13T19:56:00")
    private fun later(step: Int): Long = p04 + step * 30_000L

    private val lineIds = mapOf("2" to 102, "5" to 105, "12" to 112)

    /** A run whose baseline holds only a lift, so that everything after it is news. */
    private fun run(reload: Boolean = false): Run = Run().also {
        it.reloadBetweenPolls = reload
        it.wlItems(at("2026-12-13T19:30:00"), lift)
    }

    private fun rootItem(status: String = "active"): JsonObject = Wl.message(
        root, "2", "Falschparker", "Linien 2, 5 und 12: Wegen eines Falschparkers kommt es zu Verspätungen.", start,
        status = status, end = if (status == "resolved") at("2026-12-13T19:55:00") else null,
        created = at("2026-12-13T19:36:00"), lineId = 102, alertCause = "vehicle on the line",
    ).with(
        "title" to JsonPrimitive("2, 5, 12: Falschparker"),
        "relatedLines" to JsonArray(lineIds.keys.map { JsonPrimitive(it) }),
        "relatedLinesDetails" to JsonArray(
            lineIds.map { (name, id) ->
                buildJsonObject {
                    put("lineId", id)
                    put("lineName", name)
                    put("vehicleType", "ptTram")
                }
            },
        ),
    )

    private fun followUp(n: Int, line: String): JsonObject = Wl.message(
        "$root-F0$n", line, "Falschparker",
        "Linie $line: Nach einer Fahrtbehinderung durch einen Falschparker kommt es zu unterschiedlichen Intervallen.", start,
        parent = root, created = at("2026-12-13T19:49:00"), lineId = lineIds.getValue(line), alertCause = "vehicle on the line",
    )

    private val followUps = listOf(followUp(1, "2"), followUp(2, "5"), followUp(3, "12"))

    private fun display(stop: Int, line: String, text: String = "Fahrtbehinderung\nFalschparker"): JsonObject =
        Wl.display(stop, lineIds.getValue(line), text, at("2026-12-13T19:55:00"), at("2026-12-13T20:54:00"), line = line)

    private val displays = listOf(display(9611, "2"), display(9612, "2"), display(9621, "5"), display(9631, "12"))

    private fun Run.message(): Incident = incident(key)

    private fun Run.messageLines(): List<String> =
        engine.state().parts().single { it.part.key == key && it.part.open }.facts.lines.map { it.name }

    private fun Run.updatedFacets(): List<String> =
        events.filter { it.type == FeedType.UPDATED && it.incidentId!!.startsWith(key) }.map { it.detail["facets"].toString() }

    @Test
    fun singleLineFollowUpsDoNotNarrowTheLinesOfTheRoot() {
        val run = run()
        run.wlItems(p02, lift, rootItem())
        assertEquals(listOf("12", "2", "5"), run.message().lines.map { it.name })
        run.wlItems(p03, *(listOf(lift, rootItem()) + followUps).toTypedArray())
        val incident = run.message()
        // One incident with all three lines; the title comes from the newest head as before.
        assertEquals(listOf("12", "2", "5"), incident.lines.map { it.name })
        assertEquals("12: Falschparker", incident.title)
        assertEquals("$root-F03", incident.text.headRawId)
        assertEquals(3, incident.followUp)
        assertEquals(listOf("2", "5", "12"), run.messageLines().sortedBy { it.toInt() })
        // The follow-ups write an update for the new head, but not LINES.
        assertEquals(listOf("""["TEXT","FOLLOW_UP"]"""), run.updatedFacets())
        assertEquals(listOf("NEW $key", "UPDATED $key"), run.eventLines())
    }

    @Test
    fun displayTextsOfEveryLineOfTheRootJoinTheMessageByL1() {
        val run = run()
        run.wlItems(p02, lift, rootItem())
        run.wlItems(p03, *(listOf(lift, rootItem()) + followUps).toTypedArray())
        run.wlItems(p04, *(listOf(lift, rootItem()) + followUps + displays).toTypedArray())
        // One incident besides the lift: the display texts of lines 2, 5 and 12 joined it.
        assertEquals(listOf(key, "wl:lift:ftazS_1"), run.incidents().map { it.key }.sorted())
        val incident = run.message()
        val joined = incident.parts.filter { it.key.startsWith("wl:kurz:") }
        assertEquals(listOf("2", "5", "12"), joined.map { it.line })
        assertTrue(joined.all { it.link.rule == LinkRule.L1 })
        assertEquals(listOf("""{"line":"2","by":"reason"}""", """{"line":"5","by":"reason"}""", """{"line":"12","by":"reason"}"""), joined.map { it.link.evidence.toString() })
        assertEquals(listOf("12", "2", "5"), incident.lines.map { it.name })
        // No NEW for the texts of lines 2 and 5, and never an UPDATED LINES.
        assertFalse(run.eventLines().any { it.startsWith("NEW wl:kurz:") })
        assertEquals(1, run.events.count { it.type == FeedType.NEW })
        assertFalse(run.updatedFacets().any { "LINES" in it })
    }

    @Test
    fun aGenericDisplayTextOnALineOfTheRootJoinsByL1G() {
        val run = run()
        run.wlItems(p03, *(listOf(lift, rootItem()) + followUps).toTypedArray())
        // Line 5 is named by the root and by the follow-up F02, not by the head F03.
        run.wlItems(p04, *(listOf(lift, rootItem()) + followUps + display(9621, "5", "Fahrtbehinderung")).toTypedArray())
        val part = run.message().parts.single { it.key.startsWith("wl:kurz:105:") }
        assertEquals(LinkRule.L1G, part.link.rule)
    }

    @Test
    fun theUnionHoldsWhenTheRootResolvesAndALineLeavesOnlyWhenNoLiveMemberNamesIt() = heldOver(reload = false)

    @Test
    fun aMissingFollowUpIsHeldOverAlsoWhenTheStateIsReloadedBetweenPolls() = heldOver(reload = true)

    private fun heldOver(reload: Boolean) {
        val run = run(reload)
        run.wlItems(p02, lift, rootItem())
        run.wlItems(p03, *(listOf(lift, rootItem()) + followUps).toTypedArray())
        val f2f3 = followUps.drop(1)
        // The root is listed resolved and F01 (line 2) is missing for the first time: held over, line 2 stays.
        run.wlItems(later(1), *(listOf(lift, rootItem("resolved")) + f2f3).toTypedArray())
        assertEquals(Status.ACTIVE, run.message().status)
        assertEquals(listOf("12", "2", "5"), run.message().lines.map { it.name })
        assertEquals(setOf("2", "5", "12"), run.messageLines().toSet())
        // F01 is back: the union of the follow-ups alone, nothing is written.
        run.wlItems(later(2), *(listOf(lift, rootItem("resolved")) + followUps).toTypedArray())
        assertEquals(setOf("2", "5", "12"), run.messageLines().toSet())
        assertEquals(listOf("""["TEXT","FOLLOW_UP"]"""), run.updatedFacets())
        // Missing again: a first absence again, held over.
        run.wlItems(later(3), *(listOf(lift, rootItem("resolved")) + f2f3).toTypedArray())
        assertEquals(listOf("12", "2", "5"), run.message().lines.map { it.name })
        assertEquals(listOf("""["TEXT","FOLLOW_UP"]"""), run.updatedFacets())
        // Missing a second time: no live member names line 2 any more.
        run.wlItems(later(4), *(listOf(lift, rootItem("resolved")) + f2f3).toTypedArray())
        assertEquals(listOf("12", "5"), run.message().lines.map { it.name })
        assertEquals(listOf("""["TEXT","FOLLOW_UP"]""", """["LINES"]"""), run.updatedFacets())
        val last = run.events.last()
        assertEquals("""{"LINES":"12,2,5"}""", last.detail["from"].toString())
        assertEquals("""{"LINES":"12,5"}""", last.detail["to"].toString())
    }
}
