package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.StationRef
import io.github.memes4phil.oeffispotti.core.model.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules O1 to O4 and the lifecycle of railway messages, on hand-written input only. */
class HimRulesTest {
    private val t0 = at("2026-12-12T16:00:00")
    private fun t(step: Int): Long = t0 + step * 60_000L

    private fun works(
        number: Int = 9000001,
        text: String = "Zwischen Mitte und Nord fahren keine Züge.",
        eDate: String = "20261231",
        sDate: String = "20261201",
        prod: Int = 0,
        from: Him.Loc = Him.INSIDE_A,
        to: Him.Loc = Him.INSIDE_B,
        comp: String = "KI HIM BAU",
        head: String = "Bauarbeiten Probestrecke",
        act: Boolean = true,
        published: Pair<String, String>? = "20261120" to "080000",
    ) = Him.Msg(number, head, text, comp = comp, from = from, to = to, sDate = sDate, eDate = eDate, prod = prod, act = act, published = published)

    private fun single(message: Him.Msg, at: Long = t(0)) = Run().also { it.him(at, Him.body(message)) }

    @Test
    fun oneMessageOnePartOneIncident() {
        val run = single(works())
        val incident = run.incidents().single()
        assertEquals("oebb:him:9000001@20261212T150000Z", incident.id)
        assertEquals(Operator.OEBB, incident.operator)
        assertEquals(Kind.RAIL, incident.kind)
        assertEquals(Category.WORKS, incident.category)
        assertEquals(Cause.CONSTRUCTION, incident.cause)
        assertEquals("""{"comp":"KI HIM BAU","cat":[1],"prio":100}""", incident.causeRaw.toString())
        assertEquals(Scope.LOCAL, incident.scope)
        assertEquals(Severity.SEVERE, incident.severity)
        assertEquals("kein_betrieb", incident.effectRule)
        assertEquals("Bauarbeiten Probestrecke", incident.title)
        assertEquals("Zwischen Mitte und Nord fahren keine Züge.", incident.text.body)
        assertEquals("HIM_FREETEXT_9000001", incident.text.headRawId)
        assertTrue(incident.lines.isEmpty() && incident.stops.isEmpty())
        assertEquals(listOf(StationRef("9900001", true), StationRef("9900002", true)), incident.stations)
        assertEquals(at("2026-12-01T00:00:00"), incident.activePeriod.start)
        assertEquals(at("2026-12-31T23:59:00"), incident.activePeriod.end)
        assertEquals(ExpectedEndKind.AT, incident.expectedEnd.kind)
        assertEquals("field:eDate+eTime", incident.expectedEnd.from)
        assertEquals("20261231 235900", incident.expectedEnd.raw)
        // Earliest publication time observed.
        assertEquals(at("2026-11-20T08:00:00"), incident.times.sourceCreated)
        assertEquals(Status.ACTIVE, incident.status)
        // 30 days: long-running.
        assertTrue(incident.longRunning)
        val part = incident.parts.single()
        assertEquals(PartType.HIM, part.type)
        assertEquals("oebb:him:9000001", part.key)
        assertNull(part.line)
        val source = incident.sources.single()
        assertEquals(listOf("oebb.HimSearch", "him", "MESSAGE"), listOf(source.feed, source.category, source.role))
        assertEquals(mapOf("9900001" to "Probebahnhof Mitte", "9900002" to "Probebahnhof Nord"), run.incidentStates().single().stationNames)
        assertEquals("{}", incident.extra.toString())
    }

    @Test
    fun longRunningStartsAtFourteenDays() {
        assertFalse(single(works(sDate = "20261201", eDate = "20261214")).incidents().single().longRunning)
        assertTrue(single(works(sDate = "20261201", eDate = "20261215")).incidents().single().longRunning)
    }

    @Test
    fun constructionAgainstUnplannedAndFacilities() {
        fun incident(message: Him.Msg) = single(message).incidents().single()
        // "BAU" in comp: works, whatever the head says.
        assertEquals(Category.WORKS, incident(works(head = "Aufzug wird erneuert")).category)
        val unplanned = incident(works(comp = "VL KI HIM ADHOC", head = "Signalstörung", text = "Es kommt zu Verspätungen."))
        assertEquals(Category.DISRUPTION, unplanned.category)
        assertEquals(Kind.RAIL, unplanned.kind)
        assertEquals(Cause.UNKNOWN_CAUSE, unplanned.cause)
        assertEquals(Severity.INFO, unplanned.severity)
        assertFalse(unplanned.longRunning)
        val lift = incident(works(comp = "VL KI HIM ADHOC", head = "Personenlift gestört", text = "Bahnsteig 2 ist nur über die Stiege erreichbar."))
        assertEquals(listOf(Category.FACILITY, Kind.LIFT, Cause.TECHNICAL_PROBLEM), listOf(lift.category, lift.kind, lift.cause))
        assertEquals(listOf(Effect.ACCESSIBILITY_ISSUE, Severity.INFO, "facility"), listOf(lift.effect, lift.severity, lift.effectRule))
        assertEquals(Kind.LIFT, incident(works(comp = "VL KI HIM ADHOC", head = "Lift außer Betrieb")).kind)
        assertEquals(Kind.ESCALATOR, incident(works(comp = "VL KI HIM ADHOC", head = "Fahrtreppe außer Betrieb")).kind)
        // "Lift" only as a word of its own.
        assertEquals(Kind.RAIL, incident(works(comp = "VL KI HIM ADHOC", head = "Skiliftbus fährt nicht")).kind)
    }

    @Test
    fun anUnknownKindOfMessageIsShownAsADisruptionAndLogged() {
        val run = single(works(comp = "XYZ", head = "Neue Art von Meldung", text = "Hinweis."))
        val incident = run.incidents().single()
        assertEquals(Category.DISRUPTION, incident.category)
        // Nothing matched in the effect table either: unknown effect, warning because it is a disruption.
        assertEquals(Effect.UNKNOWN_EFFECT, incident.effect)
        assertNull(incident.effectRule)
        assertEquals(Severity.WARNING, incident.severity)
        assertEquals(setOf("comp_unknown", "effect_unmatched"), run.deltas.single().anomalies.map { it.code }.toSet())
        assertTrue(run.deltas.single().anomalies.all { it.rawId == "HIM_FREETEXT_9000001" && it.pollId == 1L })
        // The same unchanged message is not logged again with every poll.
        assertTrue(run.him(t(1), Him.body(works(comp = "XYZ", head = "Neue Art von Meldung", text = "Hinweis."))).anomalies.isEmpty())
    }

    @Test
    fun actFalseIsLoggedAndOtherwiseIgnored() {
        val run = single(works(act = false))
        assertEquals(listOf("act_false"), run.deltas.single().anomalies.map { it.code })
        assertEquals(Status.ACTIVE, run.incidents().single().status)
    }

    @Test
    fun openEndWordsWinOverTheStatedPeriod() {
        val incident = single(works(text = "Die Strecke ist bis auf weiteres gesperrt.")).incidents().single()
        assertEquals(ExpectedEndKind.NOT_FORESEEABLE, incident.expectedEnd.kind)
        assertNull(incident.expectedEnd.at)
        assertNull(incident.expectedEnd.raw)
        // The stated period is still there.
        assertEquals(at("2026-12-31T23:59:00"), incident.activePeriod.end)
    }

    @Test
    fun tagsAreRemovedBeforeTheTextIsMatched() {
        val incident = single(works(text = "Die Züge werden <b>um</b><br/>geleitet. Bitte beachten: <a href=\"x\">Umleitung</a>")).incidents().single()
        assertEquals("umleitung", incident.effectRule)
        // The stored text is the original.
        assertTrue(incident.text.body!!.contains("<br/>"))
    }

    @Test
    fun withoutAPublicationTimeTheFirstModificationTimeIsKept() {
        val run = single(works(published = null))
        assertEquals(at("2026-11-25T10:15:00"), run.incidents().single().times.sourceCreated)
        // A publication time that shows up later and lies earlier replaces it.
        run.him(t(1), Him.body(works(published = "20261118" to "070000")))
        assertEquals(at("2026-11-18T07:00:00"), run.incidents().single().times.sourceCreated)
    }

    @Test
    fun aChangedPeriodIsMaterialAChangedProductMaskIsSilent() {
        val run = Run()
        run.him(t(0), Him.body(works(), works(9000002)))
        val silent = run.him(t(1), Him.body(works(prod = 2), works(9000002)))
        assertTrue(silent.events.isEmpty())
        assertEquals(listOf("HIM_FREETEXT_9000001" to ChangeKind.CHANGED), silent.rawChanges.map { it.rawId to it.change })
        val entry = run.incident("oebb:him:9000001").timeline.last()
        assertEquals("SILENT_CHANGE", entry.type)
        assertEquals(listOf("prod"), entry.facets)

        val moved = run.him(t(2), Him.body(works(prod = 2, eDate = "20270131"), works(9000002)))
        val event = moved.events.single()
        assertEquals(FeedType.UPDATED, event.type)
        assertEquals("""["EXPECTED_END","PERIOD"]""", event.detail["facets"].toString())
        // Long-running local works are shown to the main audience only when they start, end or return.
        assertEquals("QUIET", event.audience.name)
        assertEquals(at("2027-01-31T23:59:00"), run.incident("oebb:him:9000001").expectedEnd.at)
    }

    @Test
    fun aChangedTextScopeOrCategoryIsMaterial() {
        val run = Run()
        run.him(t(0), Him.body(works()))
        val text = run.him(t(1), Him.body(works(text = "Die Züge zwischen Mitte und Nord werden umgeleitet.")))
        assertEquals("""["TEXT","SEVERITY","EFFECT"]""", text.events.single().detail["facets"].toString())
        assertEquals(listOf("FIRST_SEEN", "TEXT_CHANGED", "EVENT:UPDATED"), run.incidents().single().timeline.map { it.type })
        val scope = run.him(t(2), Him.body(works(text = "Die Züge zwischen Mitte und Nord werden umgeleitet.", to = Him.OUTSIDE_A)))
        assertEquals("""["SCOPE"]""", scope.events.single().detail["facets"].toString())
        assertEquals(Scope.TOUCHES, run.incidents().single().scope)
        assertEquals(listOf(StationRef("9900001", true), StationRef("9900003", false)), run.incidents().single().stations)
        val category = run.him(
            t(3),
            Him.body(works(text = "Die Züge zwischen Mitte und Nord werden umgeleitet.", to = Him.OUTSIDE_A, comp = "VL KI HIM ADHOC")),
        )
        assertEquals("""["CATEGORY"]""", category.events.single().detail["facets"].toString())
        assertEquals(Category.DISRUPTION, run.incidents().single().category)
        assertEquals("""{"CATEGORY":"WORKS"}""", category.events.single().detail["from"].toString())
    }

    @Test
    fun vanishAndReturn() {
        val run = Run()
        run.him(t(0), Him.body(works(), works(9000002)))
        assertTrue(run.him(t(1), Him.body(works())).events.isEmpty())
        // A refused poll in between is not counted.
        run.refused(SourceId.OEBB, t(2), "err_FAIL")
        val ended = run.him(t(3), Him.body(works())).events.single()
        assertEquals(FeedType.ENDED, ended.type)
        // Its stated end lies in the future: plain absence.
        assertTrue(ended.detail.toString().startsWith("""{"evidence":"ABSENT_2","""))
        // Back five hours later: the same incident again, by its id.
        val back = run.him(t(3) + 5 * 3_600_000L, Him.body(works(), works(9000002))).events.single()
        assertEquals(FeedType.REOPENED, back.type)
        assertEquals(2, run.incidents().size)
        assertEquals(2, run.open().size)
    }

    @Test
    fun anEmptyAnswerAfterFiveOrMoreMessagesIsHeld() {
        val run = Run()
        val five = (1..5).map { works(9000000 + it) }
        run.him(t(0), Him.body(five))
        for (step in 1..2) {
            val delta = run.him(t(step), Him.body())
            assertEquals(PollOutcomeKind.PARTIAL, delta.poll.outcome)
            assertEquals("held:him", delta.poll.why)
            assertTrue(delta.events.isEmpty() && delta.rawChanges.isEmpty())
        }
        assertEquals(5, run.open().size)
        assertTrue(run.him(t(3), Him.body(five)).events.isEmpty())
        assertEquals(PollOutcomeKind.OK, run.deltas.last().poll.outcome)
    }
}
