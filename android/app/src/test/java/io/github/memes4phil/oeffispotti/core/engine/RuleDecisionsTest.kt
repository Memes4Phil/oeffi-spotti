package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules decided on 2026-12-13 (incident rules, sections 2.2, 2.3 and 3.2 step 4): a live follow-up that is
 * missing while its resolved root stays listed is an absence, an edited display text continues its incident, and
 * the duration branch of the display category measures one sighting.
 */
class RuleDecisionsTest {
    private val t0 = at("2026-12-13T10:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L

    private val lift = Wl.device("ftazS_1", "Musterplatz", "Defekt")

    /** A run whose baseline holds only a lift, so that everything after it is news. */
    private fun run(): Run = Run().also { it.wlItems(t(0), lift) }

    private val rootEnd = at("2026-12-13T09:21:00")

    private fun root(status: String = "resolved") = Wl.message(
        "I20261213-1301", "67", "Schadhaftes Fahrzeug", "Linie 67: Wegen eines schadhaften Fahrzeugs kommt es zu Verspätungen.",
        at("2026-12-13T09:15:00"), status = status, end = if (status == "resolved") rootEnd else null, lineId = 167,
    )

    private fun followUp(status: String = "active", end: Long? = null) = Wl.message(
        "I20261213-1301-F01", "67", "Schadhaftes Fahrzeug", "Linie 67: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.",
        at("2026-12-13T09:15:00"), parent = "I20261213-1301", status = status, end = end, created = rootEnd, lineId = 167,
    )

    /** Event type and key without the text hash, for display texts: "NEW wl:kurz:170". */
    private fun Run.displayEvents(): List<String> = eventLines().map { it.substringBeforeLast(':') }

    private fun Run.ended(): JsonObject = events.single { it.type == FeedType.ENDED }.detail

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.between(): List<Long> = (this["endedBetween"] as JsonArray).map { SourceTime.parseIso((it as JsonPrimitive).content)!! }

    // ---------- 3.2 step 4: an end by source status needs every member that was live ----------

    @Test
    fun aLiveFollowUpMissingOnceWhileTheResolvedRootStaysListedIsHeldOver() {
        val run = run()
        run.wlItems(t(1), lift, root(), followUp())
        run.wlItems(t(2), lift, root()) // the follow-up is missing once
        val held = run.incident("wl:lang:I20261213-1301")
        assertEquals(Status.ACTIVE, held.status)
        assertTrue(held.parts.single().open)
        assertEquals(t(2), held.parts.single().firstAbsent)
        assertEquals(1, run.engine.state().parts().single { it.part.key == "wl:lang:I20261213-1301" }.missStreak)
        // The listed root keeps its row; the missing follow-up is not present.
        assertTrue(held.sources.single { it.rawId == "I20261213-1301" }.present)
        assertEquals(t(2), held.sources.single { it.rawId == "I20261213-1301" }.lastSeen)
        assertFalse(held.sources.single { it.rawId == "I20261213-1301-F01" }.present)
        // The facts are those of the last sighting: the follow-up is still the head.
        assertEquals("I20261213-1301-F01", held.text.headRawId)

        run.wlItems(t(3), lift, root(), followUp()) // back
        assertEquals(listOf("NEW wl:lang:I20261213-1301"), run.eventLines())
        val back = run.incident("wl:lang:I20261213-1301")
        assertEquals(Status.ACTIVE, back.status)
        assertNull(back.parts.single().firstAbsent)
    }

    @Test
    fun aLiveFollowUpMissingTwiceEndsByAbsenceNotBySourceStatus() {
        val run = run()
        run.wlItems(t(1), lift, root(), followUp())
        run.wlItems(t(2), lift, root())
        run.wlItems(t(3), lift, root()) // missing a second time, the resolved root still listed
        assertEquals(listOf("NEW wl:lang:I20261213-1301", "ENDED wl:lang:I20261213-1301"), run.eventLines())
        val detail = run.ended()
        assertEquals("ABSENT_2", detail.text("evidence"))
        assertEquals(listOf(t(1), t(2)), detail.between())
        assertNull(detail.text("statedEnd"))
        val incident = run.incident("wl:lang:I20261213-1301")
        assertEquals(EndEvidence.ABSENT_2, incident.end!!.evidence)
        // The root is still listed in the poll that ends the part.
        assertTrue(incident.sources.single { it.rawId == "I20261213-1301" }.present)

        // The resolved root that stays listed only refreshes its row; when it leaves, nothing is written.
        run.wlItems(t(4), lift, root())
        run.wlItems(t(5), lift)
        assertEquals(2, run.eventLines().size)
        assertFalse(run.incident("wl:lang:I20261213-1301").sources.any { it.present })
    }

    @Test
    fun everyLiveMemberListedAndResolvedEndsBySourceStatusAtOnce() {
        val run = run()
        run.wlItems(t(1), lift, root(), followUp())
        val end = t(2) - 10_000
        run.wlItems(t(2), lift, root(), followUp("resolved", end))
        val detail = run.ended()
        assertEquals("SOURCE_STATUS", detail.text("evidence"))
        assertEquals(listOf(t(2), t(2)), detail.between())
        assertEquals(end, run.incident("wl:lang:I20261213-1301").end!!.statedEnd)
    }

    @Test
    fun anActiveRootListedResolvedStillEndsBySourceStatus() {
        val run = run()
        run.wlItems(t(1), lift, root("active"))
        run.wlItems(t(2), lift, root("resolved"))
        assertEquals("SOURCE_STATUS", run.ended().text("evidence"))
    }

    @Test
    fun partFactsStoredWithoutTheMemberListTakeTheHeadAsTheLiveMember() {
        val first = run()
        first.wlItems(t(1), lift, root(), followUp())
        val state = first.engine.state()
        assertEquals(listOf("I20261213-1301-F01"), state.parts().single { it.part.key == "wl:lang:I20261213-1301" }.facts.liveMembers)
        // A part stored before the member list existed.
        val old = EngineState.of(
            sources = state.sourceStates(),
            currentItems = SourceId.entries.flatMap { state.currentItems(it) },
            parts = state.parts().map { it.copy(facts = it.facts.copy(liveMembers = emptyList())) },
            incidents = state.incidents(),
            lineTable = state.lineTable(),
            nextPollId = state.nextPollId,
            nextEventId = state.nextEventId,
        )
        val run = Run(state = old)
        run.wlItems(t(2), lift, root())
        assertTrue(run.events.none { it.type == FeedType.ENDED })
        assertTrue(run.incident("wl:lang:I20261213-1301").parts.single().open)
    }

    @Test
    fun theHeldOverPollReplaysLikeTheLiveRun() {
        val run = run()
        run.wlItems(t(1), lift, root(), followUp())
        run.wlItems(t(2), lift, root())
        run.wlItems(t(3), lift, root(), followUp())
        run.wlItems(t(4), lift, root())
        run.wlItems(t(5), lift, root())
        val replayed = Replay.run(run.logged().asSequence())
        assertEquals(run.engine.state().incidents(), replayed.state.incidents())
        assertEquals(run.engine.state().parts(), replayed.state.parts())
        assertEquals(run.events, replayed.deltas.flatMap { it.events })
    }

    // ---------- 2.3 L2: an edited display text continues its incident ----------

    private fun copy(stop: Int, lineId: Int, line: String, text: String) = Wl.display(stop, lineId, text, t0 + 10_000, line = line)

    @Test
    fun anEditedDisplayTextJoinsItsIncidentByL2() {
        val run = run()
        val before = "Fahrtbehinderung\nRettungseinsatz"
        val after = "Fahrtbehinderung\nRettungseinsatz\nBetrieb ab Musterplatz"
        run.wlItems(t(1), lift, copy(9401, 170, "70", before), copy(9402, 170, "70", before))
        // The source edits the text of both copies: new text, new key, same line and cause.
        run.wlItems(t(2), lift, copy(9401, 170, "70", after), copy(9402, 170, "70", after))
        run.wlItems(t(3), lift, copy(9401, 170, "70", after), copy(9402, 170, "70", after))
        assertEquals(listOf("NEW wl:kurz:170", "UPDATED wl:kurz:170"), run.displayEvents())
        val updated = run.events.single { it.type == FeedType.UPDATED }
        assertEquals(t(2), updated.at)
        assertEquals("[\"EFFECT\"]", updated.detail["facets"].toString())
        val incident = run.incidents().single { it.key.startsWith("wl:kurz:170") }
        assertEquals(Status.ACTIVE, incident.status)
        assertEquals(2, incident.parts.size)
        val joined = incident.parts.single { it.link.rule == LinkRule.L2 }
        assertEquals(after, joined.text?.body)
        assertTrue(joined.open)
        assertEquals(EndEvidence.ABSENT_2, incident.parts.single { it.link.rule == LinkRule.FOUNDER }.end?.evidence)
    }

    @Test
    fun anEditThatChangesNothingMaterialIsSilent() {
        val run = run()
        run.wlItems(t(1), lift, copy(9421, 172, "72", "Fahrtbehinderung\nFalschparker"))
        run.wlItems(t(2), lift, copy(9421, 172, "72", "Fahrtbehinderung\nFalschparker\nUnregelmäßige Intervalle"))
        run.wlItems(t(3), lift, copy(9421, 172, "72", "Fahrtbehinderung\nFalschparker\nUnregelmäßige Intervalle"))
        assertEquals(listOf("NEW wl:kurz:172"), run.displayEvents())
        val timeline = run.incident("wl:kurz:172").timeline.map { it.type }
        assertTrue(timeline.toString(), "PART_JOINED" in timeline && "PART_ENDED" in timeline)
    }

    @Test
    fun anEditToAnotherCauseIsANewIncident() {
        val run = run()
        run.wlItems(t(1), lift, copy(9431, 173, "73", "Fahrtbehinderung\nFalschparker"))
        run.wlItems(t(2), lift, copy(9431, 173, "73", "Fahrtbehinderung\nVerkehrsunfall"))
        run.wlItems(t(3), lift, copy(9431, 173, "73", "Fahrtbehinderung\nVerkehrsunfall"))
        assertEquals(listOf("NEW wl:kurz:173", "NEW wl:kurz:173", "ENDED wl:kurz:173"), run.displayEvents())
    }

    @Test
    fun aTextAbsentForTheSecondTimeAttractsNothing() {
        val run = run()
        run.wlItems(t(1), lift, copy(9441, 174, "74", "Fahrtbehinderung\nFalschparker"))
        run.wlItems(t(2), lift)
        // A text of the same cause appears when the old one is absent for the second time: the old part has ended.
        run.wlItems(t(3), lift, copy(9442, 174, "74", "Falschparker\nBetrieb ab Musterplatz"))
        assertEquals(listOf("NEW wl:kurz:174", "NEW wl:kurz:174", "ENDED wl:kurz:174"), run.displayEvents())
    }

    @Test
    fun afterABlindGapANewTextOfTheSameCauseIsANewIncident() {
        val run = run()
        run.wlItems(t(1), lift, copy(9451, 175, "75", "Fahrtbehinderung\nFalschparker"))
        run.wlItems(t(2), lift, copy(9451, 175, "75", "Fahrtbehinderung\nFalschparker"))
        // No poll for nine hours: the old text left at some time during the gap, not in the next poll.
        val late = at("2026-12-13T19:01:00")
        val text = Wl.display(9452, 175, "Falschparker\nBetrieb ab Teststraße", late - 10 * MIN, line = "75")
        run.wlItems(late, lift, text)
        run.wlItems(late + 30_000, lift, text)
        assertEquals(listOf("NEW wl:kurz:175", "NEW wl:kurz:175", "ENDED wl:kurz:175"), run.displayEvents())
        assertTrue(run.events.filter { it.at >= late && it.incidentId != null }.all { it.catchUp })
        assertEquals(listOf(t(2), late), run.ended().between())
        val fresh = run.incidents().single { it.key.startsWith("wl:kurz:175") && it.status == Status.ACTIVE }
        assertEquals(LinkRule.FOUNDER, fresh.parts.single().link.rule)
    }

    @Test
    fun anEditJoinsOnlyWhenTheOldTextWasSeenWithinTheGapSplit() {
        fun edit(gap: Long): Run = run().also { run ->
            run.wlItems(t(1), lift, copy(9461, 176, "76", "Fahrtbehinderung\nFalschparker"))
            val edited = copy(9461, 176, "76", "Fahrtbehinderung\nFalschparker\nUnregelmäßige Intervalle")
            run.wlItems(t(1) + gap, lift, edited)
            run.wlItems(t(1) + gap + 30_000, lift, edited)
        }
        val gapSplit = Rules.V1.gapSplitMs
        // A catch-up poll (more than 20 minutes), but the old text was seen within the gap split: still an edit.
        val joined = edit(gapSplit)
        assertEquals(listOf("NEW wl:kurz:176"), joined.displayEvents())
        assertEquals(
            """{"line":"76","cause":"falschparker","via":"absent"}""",
            joined.incident("wl:kurz:176").parts.single { it.link.rule == LinkRule.L2 }.link.evidence.toString(),
        )
        // One second later the old text may have left at any time during the gap: a new incident.
        assertEquals(listOf("NEW wl:kurz:176", "NEW wl:kurz:176", "ENDED wl:kurz:176"), edit(gapSplit + 1_000).displayEvents())
    }

    @Test
    fun aTextSplitByTheGapRuleDoesNotJoinThroughATextThatLeftDuringTheGap() {
        val run = run()
        val a = "Fahrtbehinderung\nFalschparker"
        run.wlItems(t(1), lift, copy(9471, 177, "77", a), copy(9472, 177, "77", "Falschparker\nBetrieb ab Teststraße"))
        // Four hours later text a is listed with copies that start after the gap (a new part by 3.4); the other
        // text of the incident is gone, absent for the first time in this poll but last seen four hours ago.
        val late = t(1) + 4 * 60 * MIN
        val again = Wl.display(9471, 177, a, late - 10 * MIN, line = "77")
        run.wlItems(late, lift, again)
        run.wlItems(late + 30_000, lift, again)
        assertEquals(listOf("NEW wl:kurz:177", "NEW wl:kurz:177", "ENDED wl:kurz:177"), run.displayEvents())
        assertEquals(EndEvidence.GAP_SUPERSEDED, run.incidents().flatMap { it.parts }.single { it.end?.at == late }.end?.evidence)
    }

    // ---------- 2.2: the duration branch measures one sighting ----------

    @Test
    fun copiesReStampedEveryHourStayADisruption() {
        val run = run()
        val text = "Störung\nKein Betrieb zwischen Musterplatz und Beispielgasse"
        val last = at("2026-12-13T23:00:00")
        var now = t0 + 20 * MIN
        while (now <= last) {
            val hour = now - Math.floorMod(now - t0, 60 * MIN)
            run.wlItems(now, lift, Wl.display(9501, 175, text, hour + 5_000, hour + 59 * MIN + 5_000, line = "75"))
            now += 20 * MIN
        }
        assertEquals(listOf("NEW wl:kurz:175"), run.displayEvents())
        assertEquals(Category.DISRUPTION, run.incident("wl:kurz:175").category)
        // The stated start is still the earliest ever seen.
        assertEquals(t0 + 5_000, run.incident("wl:kurz:175").times.statedStart)
    }

    @Test
    fun aDemonstrationStaysADisruptionHoweverLongOneSightingRuns() {
        val run = run()
        run.wlItems(t(1), lift, Wl.display(9601, 176, "Demonstration\nUmleitung über Testgasse", t0, at("2026-12-13T23:30:00"), line = "76"))
        assertEquals(Category.DISRUPTION, run.incident("wl:kurz:176").category)
    }

    @Test
    fun aTextWhoseCopiesSpanTwelveHoursInOneSightingIsWorks() {
        val run = run()
        run.wlItems(t(1), lift, Wl.display(9701, 177, "Kein Halt\nHaltestelle Testgasse", t0, at("2026-12-13T23:59:00"), line = "77"))
        assertEquals(Category.WORKS, run.incident("wl:kurz:177").category)
        // Two copies: the earliest start and the latest end of the present copies count together.
        val two = run()
        two.wlItems(
            t(1), lift,
            Wl.display(9711, 178, "Kein Halt\nHaltestelle Beispielgasse", t0, t0 + 60 * MIN, line = "78"),
            Wl.display(9712, 178, "Kein Halt\nHaltestelle Beispielgasse", t0 + 6 * 60 * MIN, t0 + 12 * 60 * MIN, line = "78"),
        )
        assertEquals(Category.WORKS, two.incident("wl:kurz:178").category)
    }
}
