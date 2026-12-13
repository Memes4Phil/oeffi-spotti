package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.HOUR
import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.wlInput
import io.github.memes4phil.oeffispotti.core.with
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incident rules, section 3 on small inline sequences. Polls are 30 seconds apart unless a test says otherwise. */
class LifecycleTest {
    private val t0 = at("2026-12-12T16:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L

    /** A run whose baseline is an empty answer, so that everything after it is news. */
    private fun run(): Run = Run().also { it.wlItems(t(0)) }

    private fun message(
        name: String = "I20261212-0042",
        status: String = "active",
        end: Long? = null,
        description: String = "Linie 60: Unregelmäßige Intervalle in beiden Richtungen. Grund: Rettungseinsatz.",
        parent: String = name,
    ) = Wl.message(name, "60", "Rettungseinsatz", description, t0 - 10 * MIN, parent = parent, status = status, end = end, lineId = 160, alertCause = "emergency medical services")

    private fun display(stop: Int = 1606, start: Long = t0 - 5 * MIN, end: Long? = null) =
        Wl.display(stop, 160, "Fahrtbehinderung\nwegen Rettungseinsatz", start, end, line = "60")

    private val lift = Wl.device("ftazS_1016592", "Volkstheater", "Störung bekannt, erforderliche Maßnahmen wurden eingeleitet.")

    // --- baseline ---------------------------------------------------------------------------------

    @Test
    fun theFirstSuccessfulPollIsABaselineWithoutNewEvents() {
        val run = Run()
        run.wlItems(t(0), message(), display(), lift)
        val event = run.events.single()
        assertEquals(FeedType.BASELINE, event.type)
        assertEquals("""{"incidents":2,"rawItems":3}""", event.detail.toString())
        assertNull(event.incidentId)
        assertTrue(run.incidents().all { it.firstSeenDetail.kind == FirstSeenKind.BASELINE && it.firstSeenDetail.previousOkPoll == null })
        assertTrue(run.engine.state().sourceState(SourceId.WL).seeded)
        // Ends of baseline incidents are written normally.
        run.wlItems(t(1), message(), display())
        run.wlItems(t(2), message(), display())
        assertEquals(listOf("ENDED wl:lift:ftazS_1016592"), run.eventLines())
    }

    @Test
    fun aMessageAlreadyResolvedInTheBaselineCreatesNothingAndIsNotMissedLater() {
        val run = Run()
        val resolved = message(status = "resolved", end = t0 - MIN)
        run.wlItems(t(0), resolved)
        run.wlItems(t(1), resolved)
        run.wlItems(t(2))
        assertTrue(run.incidents().isEmpty())
        assertEquals(listOf(FeedType.BASELINE), run.events.map { it.type })
    }

    @Test
    fun eachSourceHasItsOwnBaseline() {
        val run = run()
        run.him(t(1), Him.body(Him.Msg(9000001, "Bauarbeiten Probestrecke", "Zwischen Mitte und Nord fahren keine Züge.", from = Him.INSIDE_A)))
        assertEquals(listOf(FeedType.BASELINE, FeedType.BASELINE), run.events.map { it.type })
        assertEquals(listOf(SourceId.WL, SourceId.OEBB), run.events.map { it.source })
    }

    // --- absence ----------------------------------------------------------------------------------

    @Test
    fun aPartIsHeldOverOneAbsenceAndComingBackWritesNothing() {
        val run = run()
        run.wlItems(t(1), lift)
        val absent = run.wlItems(t(2))
        assertTrue(absent.events.isEmpty())
        val held = run.incident("wl:lift:")
        assertEquals(Status.ACTIVE, held.status)
        assertTrue(held.parts[0].open)
        assertEquals(t(2), held.parts[0].firstAbsent)
        assertEquals(t(1), held.parts[0].lastSeen)
        assertEquals(1, absent.parts.single().missStreak)
        assertFalse(held.sources[0].present)

        val back = run.wlItems(t(3), lift)
        assertTrue(back.events.isEmpty())
        val again = run.incident("wl:lift:")
        assertNull(again.parts[0].firstAbsent)
        assertEquals(t(3), again.parts[0].lastSeen)
        assertEquals(0, back.parts.single().missStreak)
        assertEquals(listOf("NEW wl:lift:ftazS_1016592"), run.eventLines())
    }

    @Test
    fun twoConsecutiveAbsencesEndThePartAndTheIncident() {
        val run = run()
        run.wlItems(t(1), lift)
        run.wlItems(t(2))
        val delta = run.wlItems(t(3))
        val event = delta.events.single()
        assertEquals(FeedType.ENDED, event.type)
        assertEquals(
            """{"evidence":"ABSENT_2","endedBetween":["2026-12-12T16:00:30.000+01:00","2026-12-12T16:01:00.000+01:00"],"statedEnd":null}""",
            event.detail.toString(),
        )
        val incident = run.incident("wl:lift:")
        assertEquals(Status.RESOLVED, incident.status)
        val end = incident.end!!
        assertEquals(t(3), end.confirmedAt)
        assertEquals(EndEvidence.ABSENT_2, end.evidence)
        assertEquals(t(1), end.lastSeen)
        assertEquals(t(2), end.firstAbsent)
        assertFalse(incident.parts[0].open)
        assertEquals(EndEvidence.ABSENT_2, incident.parts[0].end!!.evidence)
        // Its other fields keep their last live values.
        assertEquals("Volkstheater", incident.title)
        assertEquals(listOf("FIRST_SEEN", "EVENT:NEW", "PART_ENDED", "EVENT:ENDED"), incident.timeline.map { it.type })
    }

    @Test
    fun failedRefusedAndSkippedPollsAreNotCountedAndDoNotBreakTheStreak() {
        val run = run()
        run.wlItems(t(1), lift)
        run.wlItems(t(2))
        val before = run.incidents()
        val state = run.engine.state().parts()
        for (delta in listOf(run.noAnswer(SourceId.WL, t(3)), run.refused(SourceId.WL, t(4)), run.skipped(SourceId.WL, t(5)))) {
            assertTrue(delta.rawChanges.isEmpty() && delta.parts.isEmpty() && delta.incidents.isEmpty() && delta.events.isEmpty())
        }
        assertEquals(before, run.incidents())
        assertEquals(state, run.engine.state().parts())
        run.wlItems(t(6))
        assertEquals(listOf("NEW wl:lift:ftazS_1016592", "ENDED wl:lift:ftazS_1016592"), run.eventLines())
        assertEquals(t(2), run.incident("wl:lift:").end!!.firstAbsent)
    }

    @Test
    fun absenceAfterAStatedEndIsStrongerEvidence() {
        val run = run()
        // The message states its end at 16:01; it is gone from 16:01:00 on.
        run.wlItems(t(1), message(end = t0 + MIN))
        run.wlItems(t(2))
        val delta = run.wlItems(t(3))
        val end = run.incident("wl:lang:").end!!
        assertEquals(EndEvidence.ABSENT_AFTER_STATED_END, end.evidence)
        assertEquals(t0 + MIN, end.statedEnd)
        assertTrue(delta.events.single().wouldNotify)
    }

    @Test
    fun absenceBeforeTheStatedEndIsPlainAbsence() {
        val run = run()
        run.wlItems(t(1), message(end = t0 + HOUR))
        run.wlItems(t(2))
        run.wlItems(t(3))
        val end = run.incident("wl:lang:").end!!
        assertEquals(EndEvidence.ABSENT_2, end.evidence)
        assertEquals(t0 + HOUR, end.statedEnd)
    }

    @Test
    fun aDisplayTextEndsAfterItsDisplayEndButADefaultLifetimeIsNoStatedEnd() {
        val run = run()
        // 6 hours on the display: the end is a statement. 59 minutes: the default lifetime, no statement.
        run.wlItems(t(1), display(1606, start = t0 - 6 * HOUR, end = t0 + 15_000), Wl.display(9, 105, "Fahrtbehinderung\nFalschparker", t0 - 59 * MIN, t0, line = "5"))
        assertEquals(t0 + 15_000, run.incident("wl:kurz:160:").displayUntil)
        assertNull(run.incident("wl:kurz:105:").displayUntil)
        run.wlItems(t(2))
        run.wlItems(t(3))
        assertEquals(EndEvidence.ABSENT_AFTER_STATED_END, run.incident("wl:kurz:160:").end!!.evidence)
        assertEquals(EndEvidence.ABSENT_2, run.incident("wl:kurz:105:").end!!.evidence)
    }

    @Test
    fun theIncidentStaysOpenWhileOneOfItsPartsIsLive() {
        val run = run()
        run.wlItems(t(1), message(), display())
        // The message leaves, the display text stays: no event, one incident, the title of the message is kept.
        run.wlItems(t(2), display())
        run.wlItems(t(3), display())
        val incident = run.incidents().single()
        assertEquals(Status.ACTIVE, incident.status)
        assertEquals("60: Rettungseinsatz", incident.title)
        assertEquals(listOf(true, false), incident.parts.map { it.open })
        assertEquals(listOf("NEW wl:lang:I20261212-0042"), run.eventLines())
        assertEquals(Severity.WARNING, incident.severity)
    }

    // --- explicit end -----------------------------------------------------------------------------

    @Test
    fun aResolvedMessageEndsAtOnceAndLingeringWritesNothingMore() {
        val run = run()
        run.wlItems(t(1), message())
        val resolved = message(status = "resolved", end = t0 + 20_000)
        val delta = run.wlItems(t(2), resolved)
        val event = delta.events.single()
        assertEquals(FeedType.ENDED, event.type)
        assertEquals(
            """{"evidence":"SOURCE_STATUS","endedBetween":["2026-12-12T16:01:00.000+01:00","2026-12-12T16:01:00.000+01:00"],"statedEnd":"2026-12-12T16:00:20.000+01:00"}""",
            event.detail.toString(),
        )
        var incident = run.incident("wl:lang:")
        assertEquals(Status.RESOLVED, incident.status)
        assertEquals(EndEvidence.SOURCE_STATUS, incident.end?.evidence)
        assertNull(incident.end?.firstAbsent)
        assertEquals(t0 + 20_000, incident.activePeriod.end)
        assertTrue(incident.sources[0].present)

        // It stays listed: only the member row is refreshed.
        assertTrue(run.wlItems(t(3), resolved).events.isEmpty())
        incident = run.incident("wl:lang:")
        assertEquals(t(3), incident.sources[0].lastSeen)
        assertEquals(t(2), incident.parts[0].lastSeen)
        // Then it leaves the list.
        assertTrue(run.wlItems(t(4)).events.isEmpty())
        assertTrue(run.wlItems(t(5)).events.isEmpty())
        assertFalse(run.incident("wl:lang:").sources[0].present)
        assertEquals(2, run.eventLines().size)
    }

    @Test
    fun aResolvedRootWithALiveFollowUpIsLive() {
        val run = run()
        val estimate = "Linie 60: Unregelmäßige Intervalle. Voraussichtliche Dauer: 17:00 Uhr."
        val root = message(description = estimate)
        val resolvedRoot = message(status = "resolved", end = t0 + MIN, description = estimate)
        val followUp = message(
            name = "I20261212-0042-F01", parent = "I20261212-0042",
            description = "Linie 60: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.",
        )
        run.wlItems(t(1), root)
        assertEquals(at("2026-12-12T17:00:00"), run.incident("wl:lang:").expectedEnd.at)
        run.wlItems(t(2), resolvedRoot, followUp)
        var incident = run.incident("wl:lang:")
        assertEquals(Status.ACTIVE, incident.status)
        assertEquals(1, incident.followUp)
        assertEquals("I20261212-0042-F01", incident.text.headRawId)
        assertEquals("nachwirkung", incident.effectRule)
        // The estimate of the resolved root is not the expected end of the incident.
        assertEquals(ExpectedEndKind.UNKNOWN, incident.expectedEnd.kind)
        assertEquals("""["TEXT","FOLLOW_UP"]""", run.events.last().detail["facets"].toString())
        val textFacet = run.deltas.last().incidentStates.single().facets.getValue("TEXT")
        assertEquals("""{"TEXT":"$textFacet","FOLLOW_UP":1}""", run.events.last().detail["to"].toString())
        // The root leaves: nothing. Then the follow-up leaves twice: ended.
        assertTrue(run.wlItems(t(3), followUp).events.isEmpty())
        run.wlItems(t(4))
        run.noAnswer(SourceId.WL, t(5))
        run.wlItems(t(6))
        incident = run.incident("wl:lang:")
        assertEquals(listOf("NEW wl:lang:I20261212-0042", "UPDATED wl:lang:I20261212-0042", "ENDED wl:lang:I20261212-0042"), run.eventLines())
        assertEquals(
            listOf("FIRST_SEEN", "ROOT", "EVENT:NEW", "FOLLOW_UP", "EVENT:UPDATED", "PART_ENDED", "EVENT:ENDED"),
            incident.timeline.map { it.type },
        )
        val entry = incident.timeline.single { it.type == "FOLLOW_UP" }
        assertEquals("I20261212-0042-F01", entry.rawId)
        assertEquals(1, entry.n)
        assertEquals(t0 - 9 * MIN, entry.sourceAt)
        assertEquals("Linie 60: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.", entry.text!!.body)
        // sourceCreated is the creation time of the root, also after the root has left.
        assertEquals(t0 - 9 * MIN, incident.times.sourceCreated)
        assertEquals(t0 - 10 * MIN, incident.times.statedStart)
    }

    @Test
    fun aFollowUpWithoutItsRootFormsThePartAloneAndHasNoSourceCreated() {
        val run = run()
        run.wlItems(t(1), message(name = "I20261212-0042-F01", parent = "I20261212-0042"))
        val incident = run.incidents().single()
        assertEquals("wl:lang:I20261212-0042", incident.key)
        assertEquals(1, incident.followUp)
        assertNull(incident.times.sourceCreated)
        assertEquals("null", run.events.last().detail.getValue("lagMs").toString())
        // The parent shows up later: it joins the same part.
        run.wlItems(t(2), message(name = "I20261212-0042-F01", parent = "I20261212-0042"), message(status = "resolved", end = t0))
        val joined = run.incidents().single()
        assertEquals(2, joined.sources.size)
        assertEquals(t0 - 9 * MIN, joined.times.sourceCreated)
    }

    // --- coming back ------------------------------------------------------------------------------

    @Test
    fun aMessageIdThatComesBackReopensTheSameIncident() {
        val run = run()
        run.wlItems(t(1), message())
        run.wlItems(t(2))
        run.wlItems(t(3))
        // Two hours later, far inside the 24 hours of a message id.
        val delta = run.wlItems(t(3) + 2 * HOUR, message())
        val event = delta.events.single()
        assertEquals(FeedType.REOPENED, event.type)
        assertTrue(event.catchUp)
        val incident = run.incidents().single()
        assertEquals(Status.ACTIVE, incident.status)
        assertNull(incident.end)
        assertTrue(incident.parts.single().open)
        assertEquals(incident.id.substringAfter('@'), incident.parts.single().id.substringAfter('@'))
        assertEquals(listOf("FIRST_SEEN", "ROOT", "EVENT:NEW", "PART_ENDED", "EVENT:ENDED", "PART_BACK", "EVENT:REOPENED"), incident.timeline.map { it.type })
    }

    @Test
    fun aMessageIdOlderThanADayIsANewEpisode() {
        val run = run()
        run.wlItems(t(1), message())
        run.wlItems(t(2))
        run.wlItems(t(3))
        run.wlItems(t(2) + 24 * HOUR + 1, message())
        assertEquals(2, run.incidents().size)
        assertEquals(listOf("NEW", "ENDED", "NEW"), run.eventLines().map { it.substringBefore(' ') })
        assertEquals(1, run.open().size)
    }

    @Test
    fun aReturningMessageWhoseMembersAreAllResolvedReopensNothing() {
        val run = run()
        run.wlItems(t(1), message())
        run.wlItems(t(2))
        run.wlItems(t(3))
        val delta = run.wlItems(t(4), message(status = "resolved", end = t0 + 45_000))
        assertTrue(delta.events.isEmpty())
        val incident = run.incidents().single()
        assertEquals(Status.RESOLVED, incident.status)
        assertEquals(EndEvidence.ABSENT_2, incident.end?.evidence)
        assertTrue(incident.sources.single().present)
    }

    @Test
    fun aDeviceBackWithin30MinutesReopensLaterItIsANewEpisode() {
        val run = run()
        run.wlItems(t(1), lift)
        run.wlItems(t(2))
        run.wlItems(t(3))
        // Back one minute after the end was confirmed.
        assertEquals(FeedType.REOPENED, run.wlItems(t(5), lift).events.single().type)
        assertEquals(1, run.incidents().size)
        run.wlItems(t(6))
        run.wlItems(t(7))
        // Back 40 minutes after the first absence: a second episode of the same key.
        val delta = run.wlItems(t(6) + 40 * MIN, lift)
        assertEquals(FeedType.NEW, delta.events.single().type)
        assertTrue(delta.events.single().catchUp)
        val incidents = run.incidents()
        assertEquals(2, incidents.size)
        assertEquals(setOf("wl:lift:ftazS_1016592"), incidents.map { it.key }.toSet())
        assertEquals(2, incidents.map { it.id }.toSet().size)
        assertEquals(listOf("NEW", "ENDED", "REOPENED", "ENDED", "NEW"), run.eventLines().map { it.substringBefore(' ') })
        assertEquals(FirstSeenKind.CATCH_UP, incidents.single { it.status == Status.ACTIVE }.firstSeenDetail.kind)
    }

    @Test
    fun aDisplayTextBackWithin30MinutesReopensTheSamePart() {
        val run = run()
        run.wlItems(t(1), display())
        run.wlItems(t(2))
        run.wlItems(t(3))
        val delta = run.wlItems(t(2) + 30 * MIN, display())
        assertEquals(FeedType.REOPENED, delta.events.single().type)
        assertEquals(1, run.incidents().single().parts.size)
    }

    // --- gap split --------------------------------------------------------------------------------

    @Test
    fun aDisruptionTextPresentOnBothSidesOfAGapWithANewStartIsSplit() {
        val run = Run()
        run.wlItems(t(0), display(1606, start = t0 - 5 * MIN), display(1623, start = t0 - 5 * MIN))
        // Four hours later every copy carries a start that lies after the last sight plus 30 minutes.
        val later = t0 + 4 * HOUR
        val delta = run.wlItems(later, display(1606, start = later - 20 * MIN), display(1623, start = later - 19 * MIN))
        assertEquals(listOf(FeedType.NEW, FeedType.ENDED), delta.events.map { it.type })
        val incidents = run.incidents()
        assertEquals(2, incidents.size)
        val old = incidents.single { it.status == Status.RESOLVED }
        assertEquals(EndEvidence.GAP_SUPERSEDED, old.end?.evidence)
        assertEquals(t0, old.end?.lastSeen)
        // The source says when the new text was put up: that is the first absence of the old one.
        assertEquals(later - 20 * MIN, old.end?.firstAbsent)
        assertTrue(delta.events.all { it.catchUp })
        assertFalse(delta.events.first().wouldNotify)
        val new = incidents.single { it.status == Status.ACTIVE }
        assertEquals(later - 20 * MIN, new.times.statedStart)
        assertEquals(old.key, new.key)
        // A part ended by the gap never reopens, even inside the 30 minutes.
        assertEquals(2, run.incidents().single { it.status == Status.ACTIVE }.parts.single().copies)
    }

    @Test
    fun noSplitWhenOneCopyKeepsItsStartOrTheTextIsPlannedWorks() {
        val run = Run()
        val works = Wl.display(1974, 466, "Bauarbeiten\nBusse halten Salvatorianerplatz", t0 - 10 * HOUR, t0 + 8 * HOUR, line = "66A")
        run.wlItems(t(0), display(1606, start = t0 - 5 * MIN), display(1623, start = t0 - 5 * MIN), works)
        val later = t0 + 4 * HOUR
        // One copy still has the old start; the works notice is re-stamped but is never split.
        val restamped = Wl.display(1974, 466, "Bauarbeiten\nBusse halten Salvatorianerplatz", later - MIN, later + 8 * HOUR, line = "66A")
        val delta = run.wlItems(later, display(1606, start = t0 - 5 * MIN), display(1623, start = later - 19 * MIN), restamped)
        assertTrue(delta.events.isEmpty())
        assertEquals(2, run.open().size)
        // The stated start of a part is the smallest start ever seen on a copy.
        assertEquals(t0 - 10 * HOUR, run.incident("wl:kurz:466:").times.statedStart)
    }

    // --- missed -----------------------------------------------------------------------------------

    @Test
    fun aMessageFirstSeenAlreadyResolvedIsMissed() {
        val run = run()
        val resolved = message(status = "resolved", end = t0 + 10_000)
        val delta = run.wlItems(t(1), resolved)
        val event = delta.events.single()
        assertEquals(FeedType.MISSED, event.type)
        assertFalse(event.wouldNotify)
        assertEquals("""{"statedEnd":"2026-12-12T16:00:10.000+01:00"}""", event.detail.toString())
        val incident = run.incidents().single()
        assertEquals(Status.RESOLVED, incident.status)
        assertEquals("60: Rettungseinsatz", incident.title)
        assertEquals(EndEvidence.SOURCE_STATUS, incident.end?.evidence)
        assertEquals(t0 + 10_000, incident.end?.statedEnd)
        // Staying listed and leaving write nothing.
        assertTrue(run.wlItems(t(2), resolved).events.isEmpty())
        assertTrue(run.wlItems(t(3)).events.isEmpty())
        assertTrue(run.wlItems(t(4)).events.isEmpty())
        assertEquals(1, run.incidents().size)
    }

    // --- catch-up ---------------------------------------------------------------------------------

    @Test
    fun aPollMoreThan20MinutesAfterThePreviousOneMarksItsEventsAsCatchUp() {
        val run = run()
        run.wlItems(t(1), lift)
        val later = t(1) + 21 * MIN
        val delta = run.wlItems(later, message())
        val new = delta.events.single()
        assertEquals(FeedType.NEW, new.type)
        assertTrue(new.catchUp)
        // A disruption that is not severe does not notify when it is catch-up.
        assertFalse(new.wouldNotify)
        assertEquals("""{"lagMs":${later - (t0 - 9 * MIN)},"pollGapMs":${21 * MIN}}""", new.detail.toString())
        val incident = run.incident("wl:lang:")
        assertEquals(FirstSeenKind.CATCH_UP, incident.firstSeenDetail.kind)
        assertEquals(t(1), incident.firstSeenDetail.previousOkPoll)
        assertEquals(21 * MIN, incident.firstSeenDetail.pollGapMs)
        // The lift went somewhere in the gap: its end is catch-up too, with both bounds.
        val ended = run.wlItems(later + 30_000, message()).events.single()
        assertEquals(FeedType.ENDED, ended.type)
        assertTrue(ended.catchUp)
        // Exactly 20 minutes is not a gap.
        val exact = run()
        exact.wlItems(t(1), lift)
        assertFalse(exact.wlItems(t(1) + 20 * MIN, lift, message()).events.single().catchUp)
    }

    // --- guard G1 ---------------------------------------------------------------------------------

    private fun escalators(n: Int) = (1..n).map { Wl.device("ftazS_$it", "Station $it", "Störung bekannt.", escalator = true) }

    @Test
    fun aCategoryThatSuddenlyDeliversNothingIsHeldForFivePolls() {
        val run = Run()
        val five = escalators(5)
        run.wl(t(0), Wl.body(five + lift))
        for (step in 1..5) {
            val delta = run.wlItems(t(step), lift)
            assertEquals(PollOutcomeKind.PARTIAL, delta.poll.outcome)
            assertEquals("held:fahrtreppeninfo", delta.poll.why)
            assertEquals("partial", delta.hourCounter)
            assertTrue(delta.rawChanges.isEmpty() && delta.events.isEmpty())
            assertEquals(1, delta.poll.itemCount)
        }
        assertEquals(6, run.open().size)
        // From the sixth empty poll on the emptiness is believed: first absence, then the end.
        val sixth = run.wlItems(t(6), lift)
        assertEquals(PollOutcomeKind.OK, sixth.poll.outcome)
        assertEquals(5, sixth.rawChanges.count { it.change == ChangeKind.GONE })
        assertTrue(sixth.events.isEmpty())
        val seventh = run.wlItems(t(7), lift)
        assertEquals(5, seventh.events.count { it.type == FeedType.ENDED })
        assertEquals(1, run.open().size)
    }

    @Test
    fun theHoldEndsWhenTheCategoryDeliversAgainAndFourItemsAreNotGuarded() {
        val run = Run()
        val five = escalators(5)
        run.wl(t(0), Wl.body(five + lift))
        run.wlItems(t(1), lift)
        run.wlItems(t(2), lift)
        val back = run.wl(t(3), Wl.body(five.take(4) + lift))
        assertEquals(PollOutcomeKind.OK, back.poll.outcome)
        // The fifth escalator is now really absent; four items are below the guard, so they go without a hold.
        assertEquals(listOf("ftazS_5"), back.rawChanges.filter { it.change == ChangeKind.GONE }.map { it.rawId })
        run.wlItems(t(4), lift)
        val end = run.wlItems(t(5), lift)
        assertEquals(PollOutcomeKind.OK, end.poll.outcome)
        assertEquals(5, run.events.count { it.type == FeedType.ENDED })
    }

    @Test
    fun anAnswerWithNoItemsAtAllHoldsEveryGuardedCategory() {
        val run = Run()
        run.wl(t(0), Wl.body(escalators(5) + (1..5).map { display(1600 + it) }))
        val delta = run.wlItems(t(1))
        assertEquals("held:fahrtreppeninfo,stoerungkurz", delta.poll.why)
        assertEquals(6, run.open().size)
    }

    // --- capped -----------------------------------------------------------------------------------

    private fun works(n: Int) = Him.Msg(9000000 + n, "Bauarbeiten Abschnitt $n", "Zwischen Mitte und Nord fahren keine Züge.", from = Him.INSIDE_A, to = Him.INSIDE_B)

    @Test
    fun aCappedAnswerProvesPresenceNeverAbsence() {
        val run = Run()
        run.him(t(0), Him.body(works(1), works(2), works(3)))
        // Two of three messages with maxNum 2: the list may be cut off.
        for (step in 1..3) {
            val delta = run.him(t(step), Him.body(works(1), works(2)), maxNum = 2)
            assertEquals(PollOutcomeKind.PARTIAL, delta.poll.outcome)
            assertEquals("cap", delta.poll.why)
            assertEquals(listOf(ChangeKind.SEEN, ChangeKind.SEEN), delta.rawChanges.map { it.change })
            assertFalse(delta.poll.changed)
            assertTrue(delta.events.isEmpty())
        }
        assertEquals(3, run.open().size)
        val third = run.engine.state().parts().single { it.part.key == "oebb:him:9000003" }
        assertEquals(0, third.missStreak)
        assertEquals(t(0), third.part.lastSeen)
        assertEquals(t(3), run.engine.state().parts().single { it.part.key == "oebb:him:9000001" }.part.lastSeen)
        // A full answer without it counts again.
        run.him(t(4), Him.body(works(1), works(2)))
        assertEquals(listOf("ENDED oebb:him:9000003"), run.also { it.him(t(5), Him.body(works(1), works(2))) }.eventLines())
    }

    // --- source health ----------------------------------------------------------------------------

    @Test
    fun theThirdFailureInARowIsSourceDownAndTheNextGoodPollSourceBack() {
        val run = run()
        run.wlItems(t(1), lift)
        assertTrue(run.noAnswer(SourceId.WL, t(2), "UnknownHostException").events.isEmpty())
        assertTrue(run.refused(SourceId.WL, t(3), "http_403").events.isEmpty())
        val third = run.noAnswer(SourceId.WL, t(4), "UnknownHostException")
        val down = third.events.single()
        assertEquals(FeedType.SOURCE_DOWN, down.type)
        assertEquals("""{"why":"UnknownHostException","fails":3}""", down.detail.toString())
        assertTrue(third.sourceState.down)
        assertEquals(PollOutcomeKind.NO_ANSWER, third.sourceState.outcome)
        assertEquals(t(1), third.sourceState.lastOkAt)
        assertEquals(t(4), third.sourceState.lastAttemptAt)
        assertEquals("noAnswer", third.hourCounter)
        // Further failures write nothing; a skipped poll changes nothing at all.
        assertTrue(run.noAnswer(SourceId.WL, t(5)).events.isEmpty())
        val skipped = run.skipped(SourceId.WL, t(6))
        assertFalse(skipped.poll.sent)
        assertEquals("skipped", skipped.hourCounter)
        assertEquals(4, skipped.sourceState.consecutiveFails)
        val good = run.wlItems(t(7), lift)
        assertEquals(listOf(FeedType.SOURCE_BACK), good.events.map { it.type })
        assertFalse(good.sourceState.down)
        assertEquals(0, good.sourceState.consecutiveFails)
        // The failures did not count as absences of the lift.
        assertEquals(1, run.open().size)
    }

    @Test
    fun everyPollGetsAnIdAlsoOneThatIsNotStored() {
        val run = run()
        val refused = run.refused(SourceId.WL, t(1))
        val skipped = run.skipped(SourceId.WL, t(2))
        val ok = run.wlItems(t(3), lift)
        assertEquals(listOf(2L, 3L, 4L), listOf(refused.poll.id, skipped.poll.id, ok.poll.id))
        assertEquals(listOf(true, false, true), listOf(refused.poll.sent, skipped.poll.sent, ok.poll.sent))
        assertEquals(4L, ok.events.single().pollId)
        assertEquals(listOf(4L), ok.rawChanges.map { it.pollId })
        assertEquals(listOf(1L, 2L), run.events.map { it.id })
        assertEquals("refused", refused.hourCounter)
        assertEquals("ok", ok.hourCounter)
        assertEquals(60_000L + 30_000L, ok.okGapMs)
    }

    // --- material updates and silent changes ------------------------------------------------------

    @Test
    fun anExpectedEndAppearingIsMaterialAndGoingToUnknownIsSilent() {
        val run = run()
        run.wlItems(t(1), message())
        val delta = run.wlItems(t(2), message(end = t0 + HOUR))
        val event = delta.events.single()
        assertEquals(FeedType.UPDATED, event.type)
        assertEquals(
            """{"facets":["EXPECTED_END"],"from":{"EXPECTED_END":"UNKNOWN"},"to":{"EXPECTED_END":"AT:${(t0 + HOUR) / MIN}"}}""",
            event.detail.toString(),
        )
        // The value carries whole minutes since the epoch.
        assertEquals(t0 + HOUR, Facets.expectedEndInstant("AT:${(t0 + HOUR) / MIN}"))
        assertNull(Facets.expectedEndInstant("UNKNOWN"))
        assertFalse(event.wouldNotify)
        assertEquals(listOf(ChangeKind.CHANGED), delta.rawChanges.map { it.change })
        // The end is taken away again: a CHANGED row and a timeline entry, no event.
        val silent = run.wlItems(t(3), message())
        assertTrue(silent.events.isEmpty())
        assertEquals(ExpectedEndKind.UNKNOWN, run.incident("wl:lang:").expectedEnd.kind)
        val entry = run.incident("wl:lang:").timeline.last()
        assertEquals("SILENT_CHANGE", entry.type)
        assertEquals(listOf("time.end"), entry.facets)
        assertEquals(listOf(entry), silent.incidentStates.single().newTimeline)
        // A move by less than a minute is not material either.
        run.wlItems(t(4), message(end = t0 + HOUR))
        assertTrue(run.wlItems(t(5), message(end = t0 + HOUR + 20_000)).events.isEmpty())
        assertEquals(FeedType.UPDATED, run.wlItems(t(6), message(end = t0 + HOUR + 60_000)).events.single().type)
    }

    @Test
    fun aChangedTextOfAKnownMessageIsATextUpdateWithATimelineEntry() {
        val run = run()
        run.wlItems(t(1), message())
        val changed = message(description = "Linie 60: Fahrtbehinderung in Richtung Westbahnhof. Grund: Rettungseinsatz.")
        val delta = run.wlItems(t(2), changed)
        assertEquals("""["TEXT","SEVERITY"]""", delta.events.single().detail["facets"].toString())
        // An announced incident whose severity rose would notify again.
        assertTrue(delta.events.single().wouldNotify)
        val incident = run.incident("wl:lang:")
        assertEquals(listOf("FIRST_SEEN", "ROOT", "EVENT:NEW", "TEXT_CHANGED", "EVENT:UPDATED"), incident.timeline.map { it.type })
        assertEquals("Linie 60: Fahrtbehinderung in Richtung Westbahnhof. Grund: Rettungseinsatz.", incident.timeline[3].text!!.body)
        assertEquals(listOf("TEXT", "SEVERITY"), incident.timeline.last().facets)
    }

    @Test
    fun aChangedReasonOfADeviceIsSilentUnlessTheEndDateChanges() {
        val run = run()
        run.wlItems(t(1), lift)
        val reworded = lift.with("attributes" to JsonObject((lift.getValue("attributes") as JsonObject) + ("reason" to JsonPrimitive("An der Instandsetzung wird bereits gearbeitet."))))
        val silent = run.wlItems(t(2), reworded)
        assertTrue(silent.events.isEmpty())
        assertEquals(listOf(ChangeKind.CHANGED), silent.rawChanges.map { it.change })
        assertEquals(listOf("attributes.reason"), run.incident("wl:lift:").timeline.last().facets)
        val dated = lift.with("attributes" to JsonObject((lift.getValue("attributes") as JsonObject) + ("reason" to JsonPrimitive("Voraussichtlich bis 18.12.2026 außer Betrieb!"))))
        val update = run.wlItems(t(3), dated)
        assertEquals("""["EXPECTED_END"]""", update.events.single().detail["facets"].toString())
        assertEquals("""{"EXPECTED_END":"AT:${at("2026-12-18T23:59:00") / MIN}"}""", update.events.single().detail.getValue("to").toString())
    }

    @Test
    fun displayTextsComingAndGoingAreSilentUnlessAFacetChangesWithThem() {
        val run = run()
        run.wlItems(t(1), message(), display(1606))
        // A second copy of the same text, and a text with the same effect: copies and parts change, no event.
        val more = run.wlItems(t(2), message(), display(1606), display(1623))
        assertTrue(more.events.isEmpty())
        assertEquals(2, run.incident("wl:lang:").parts.first().copies)
        assertEquals(listOf(1606, 1623), run.incident("wl:lang:").stops)
        // A text with a stronger effect is a material update of the incident.
        val detour = Wl.display(1650, 160, "Rettungseinsatz\nUmleitung über Linie 52", t0, line = "60")
        assertEquals("""["EFFECT"]""", run.wlItems(t(3), message(), display(1606), detour).events.single().detail["facets"].toString())
    }

    // --- planned ----------------------------------------------------------------------------------

    @Test
    fun anIncidentIsPlannedUntilAMinuteBeforeItsStatedStartAndThenStarted() {
        val run = Run()
        val start = t0 + 10 * MIN
        val night = Him.Msg(
            9000001, "Bauarbeiten Probestrecke", "Der Halt Mitte entfällt: Züge halten nicht.", from = Him.INSIDE_A,
            sDate = "20261212", sTime = "161000", eDate = "20261212", eTime = "171000",
        )
        run.him(t(0), Him.body(night))
        assertEquals(Status.PLANNED, run.incidents().single().status)
        assertEquals(start, run.incidents().single().times.statedStart)
        // 61 seconds before the start it is still planned, 60 seconds before it is active.
        assertTrue(run.him(start - 61_000, Him.body(night)).events.isEmpty())
        val delta = run.him(start - 60_000, Him.body(night))
        val event = delta.events.single()
        assertEquals(FeedType.STARTED, event.type)
        assertFalse(event.wouldNotify)
        assertEquals(Status.ACTIVE, run.incidents().single().status)
    }

    // --- replay and state round trip --------------------------------------------------------------

    /** The calls a story makes, so that it can be told to something else than a plain run. */
    private interface RunLike {
        fun wlItems(at: Long, vararg items: JsonObject)
        fun noAnswer(at: Long)
        fun skipped(at: Long)
    }

    private fun story(run: Run) = story(
        object : RunLike {
            override fun wlItems(at: Long, vararg items: JsonObject) {
                run.wlItems(at, *items)
            }

            override fun noAnswer(at: Long) {
                run.noAnswer(SourceId.WL, at)
            }

            override fun skipped(at: Long) {
                run.skipped(SourceId.WL, at)
            }
        },
    )

    /** A little of everything: joins, an update, an explicit end, lingering, a reopen, a gap, new episodes. */
    private fun story(run: RunLike) {
        val resolved = message(status = "resolved", end = t0 + 5 * MIN)
        run.wlItems(t(0), lift)
        run.wlItems(t(1), lift, display(1606))
        run.noAnswer(t(2))
        run.wlItems(t(3), lift, display(1606), display(1623), message())
        run.wlItems(t(4), display(1606), display(1623), message(end = t0 + 5 * MIN))
        run.skipped(t(5))
        run.wlItems(t(6), display(1606), resolved)
        run.wlItems(t(7), lift, resolved)
        run.wlItems(t(8), lift)
        run.wlItems(t(9) + 45 * MIN, lift, display(1606, start = t(9) + 40 * MIN))
        run.wlItems(t(10) + 45 * MIN, message())
        run.wlItems(t(11) + 45 * MIN, message())
        run.wlItems(t(12) + 26 * HOUR, lift, message())
        run.wlItems(t(13) + 26 * HOUR, lift, message())
        // The message leaves, and comes back resolved long after its window: a new episode, seen too late.
        run.wlItems(t(14) + 26 * HOUR, lift)
        run.wlItems(t(15) + 26 * HOUR, lift)
        run.wlItems(t(16) + 60 * HOUR, lift, resolved)
        run.wlItems(t(17) + 60 * HOUR, lift, resolved)
    }

    @Test
    fun replayFromTheLogEqualsTheLiveResult() {
        val live = Run().also { story(it) }
        assertTrue(live.events.size >= 8)
        val replayed = Replay.run(live.logged().asSequence())
        assertEquals(live.engine.state().incidents(), replayed.state.incidents())
        assertEquals(live.engine.state().parts(), replayed.state.parts())
        assertEquals(live.events, replayed.deltas.flatMap { it.events })
        assertEquals(live.deltas.filter { it.poll.sent }.map { it.rawChanges }, replayed.deltas.map { it.rawChanges })
        assertEquals(live.engine.state().sourceStates(), replayed.state.sourceStates())
        assertEquals(live.engine.state().incidents(), Replay.fold(live.logged().asSequence()).incidents())
        assertEquals(listOf(FeedType.MISSED), live.events.takeLast(1).map { it.type })
        assertEquals(1, live.incidents().count { it.key == "wl:lang:I20261212-0042" })
    }

    @Test
    fun aStateThatWentThroughItsStoredFormBetweenEveryTwoPollsGivesTheSameResult() {
        val plain = Run().also { story(it) }
        val reloaded = Run().also {
            it.reloadBetweenPolls = true
            story(it)
        }
        assertEquals(plain.deltas, reloaded.deltas)
        assertEquals(plain.engine.state().incidents(), reloaded.engine.state().incidents())
        assertEquals(plain.engine.state().parts(), reloaded.engine.state().parts())
    }

    @Test
    fun pruningTheStateAfterEveryPollChangesNothingThatFollows() {
        val plain = Run().also { story(it) }
        val pruned = Run()
        var dropped = 0
        // The same story, but the state forgets what cannot come back before every poll.
        val polls = Run().also { story(it) }.deltas.size
        val inputs = ArrayList<() -> Unit>()
        story(
            object : RunLike {
                override fun wlItems(at: Long, vararg items: JsonObject) {
                    inputs += {
                        dropped += pruned.engine.state().prune(at)
                        pruned.wlItems(at, *items)
                    }
                }

                override fun noAnswer(at: Long) {
                    inputs += { pruned.noAnswer(SourceId.WL, at) }
                }

                override fun skipped(at: Long) {
                    inputs += { pruned.skipped(SourceId.WL, at) }
                }
            },
        )
        inputs.forEach { it() }
        assertEquals(polls, pruned.deltas.size)
        assertEquals(plain.events, pruned.events)
        assertEquals(plain.deltas.map { it.rawChanges }, pruned.deltas.map { it.rawChanges })
        assertEquals(plain.deltas.map { it.parts }, pruned.deltas.map { it.parts })
        assertTrue(dropped > 0)
        // What is left is what a store has to load: the open incidents and those that can still reopen.
        val kept = pruned.engine.state().incidents().map { it.incident.id }.toSet()
        assertTrue(plain.open().all { it.id in kept })
        assertTrue(kept.size < plain.incidents().size)
    }

    @Test
    fun applyingAPollToACopyLeavesTheOriginalStateAlone() {
        val run = run()
        run.wlItems(t(1), lift, message())
        val before = run.engine.state().incidents()
        val copy = run.engine.state().copy()
        IncidentEngine(copy).apply(wlInput(t(2), Wl.body()))
        IncidentEngine(copy).apply(wlInput(t(3), Wl.body()))
        assertEquals(before, run.engine.state().incidents())
        assertTrue(copy.incidents().all { it.incident.status == Status.RESOLVED })
    }
}
