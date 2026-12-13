package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.HOUR
import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incident rules, section 4: audience and "would notify" per event type, and the order of the events of one poll. */
class EventsTest {
    private val t0 = at("2026-12-12T16:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L
    private fun run(): Run = Run().also {
        it.wlItems(t(0))
        it.him(t(0), Him.body())
    }

    @Test
    fun audienceTable() {
        val incidentTypes = listOf(FeedType.NEW, FeedType.UPDATED, FeedType.ENDED, FeedType.REOPENED, FeedType.STARTED, FeedType.MISSED)
        for (type in incidentTypes) {
            // Outside Vienna: hidden, whatever it is.
            for (category in Category.entries) assertEquals(Audience.HIDDEN, Events.audience(type, category, Scope.ELSEWHERE, longRunning = true))
            // Unplanned: main, except the two quiet types.
            val quiet = type == FeedType.MISSED || type == FeedType.STARTED
            for (scope in listOf(Scope.LOCAL, Scope.TOUCHES, Scope.UNKNOWN)) {
                assertEquals(if (quiet) Audience.QUIET else Audience.MAIN, Events.audience(type, Category.DISRUPTION, scope, longRunning = false))
            }
            // Lifts and escalators, and works that are not long-running: quiet.
            assertEquals(Audience.QUIET, Events.audience(type, Category.FACILITY, Scope.LOCAL, longRunning = true))
            assertEquals(Audience.QUIET, Events.audience(type, Category.WORKS, Scope.LOCAL, longRunning = false))
            // Long-running local works: start, end and return are news.
            val news = type == FeedType.NEW || type == FeedType.ENDED || type == FeedType.REOPENED
            assertEquals(if (news) Audience.MAIN else Audience.QUIET, Events.audience(type, Category.WORKS, Scope.LOCAL, longRunning = true))
            assertEquals(Audience.QUIET, Events.audience(type, Category.WORKS, Scope.TOUCHES, longRunning = true))
        }
        for (type in listOf(FeedType.BASELINE, FeedType.SOURCE_DOWN, FeedType.SOURCE_BACK)) {
            assertEquals(Audience.SYSTEM, Events.audience(type, Category.DISRUPTION, Scope.ELSEWHERE, longRunning = false))
        }
    }

    @Test
    fun wouldNotifyRules() {
        assertTrue(Events.wouldNotifyNew(Category.DISRUPTION, Audience.MAIN, catchUp = false, severity = Severity.INFO))
        assertFalse(Events.wouldNotifyNew(Category.DISRUPTION, Audience.MAIN, catchUp = true, severity = Severity.WARNING))
        assertTrue(Events.wouldNotifyNew(Category.DISRUPTION, Audience.MAIN, catchUp = true, severity = Severity.SEVERE))
        assertFalse(Events.wouldNotifyNew(Category.DISRUPTION, Audience.HIDDEN, catchUp = false, severity = Severity.SEVERE))
        // The start of long-running works is shown to the main audience but never rings.
        assertFalse(Events.wouldNotifyNew(Category.WORKS, Audience.MAIN, catchUp = false, severity = Severity.SEVERE))
        assertFalse(Events.wouldNotifyNew(Category.FACILITY, Audience.QUIET, catchUp = false, severity = Severity.INFO))

        val up = mapOf("SEVERITY" to "INFO") to mapOf("SEVERITY" to "WARNING")
        assertTrue(Events.wouldNotifyUpdate(true, listOf("SEVERITY"), up.first, up.second))
        assertFalse(Events.wouldNotifyUpdate(false, listOf("SEVERITY"), up.first, up.second))
        assertFalse(Events.wouldNotifyUpdate(true, listOf("SEVERITY"), up.second, up.first))
        assertTrue(Events.wouldNotifyUpdate(true, listOf("EFFECT"), mapOf("EFFECT" to "DETOUR"), mapOf("EFFECT" to "NO_SERVICE")))
        assertFalse(Events.wouldNotifyUpdate(true, listOf("EFFECT"), mapOf("EFFECT" to "NO_SERVICE"), mapOf("EFFECT" to "DETOUR")))
        assertFalse(Events.wouldNotifyUpdate(true, listOf("TEXT", "EXPECTED_END"), emptyMap(), emptyMap()))
    }

    private fun display31(stop: Int, text: String) = Wl.display(stop, 131, text, t0, t0 + HOUR, line = "31")
    private val message31 = Wl.message(
        "I20261212-0029-F01", "31", "Falschparker", "Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.",
        t0, parent = "I20261212-0029", end = t0 + HOUR, lineId = 131, alertCause = "vehicle on the line",
    )

    @Test
    fun oneIncidentOneNotification() {
        // Display texts, then more of them, then the message, then the message leaves, then all.
        val run = run()
        val a = display31(2160, "Fahrtbehinderung\nFalschparker")
        val b = display31(2195, "Falschparker\nBetrieb ab Gaußplatz")
        run.wlItems(t(1), a)
        run.wlItems(t(2), a, b)
        run.wlItems(t(3), a, b, message31)
        run.wlItems(t(4), a, b)
        run.wlItems(t(5), a, b)
        run.wlItems(t(6))
        run.wlItems(t(7))
        val events = run.events.filter { it.incidentId != null }
        assertEquals(listOf(FeedType.NEW, FeedType.UPDATED, FeedType.UPDATED, FeedType.ENDED), events.map { it.type })
        assertEquals(listOf("""["EFFECT"]""", """["EXPECTED_END","FOLLOW_UP"]"""), events.filter { it.type == FeedType.UPDATED }.map { it.detail["facets"].toString() })
        // Would notify on exactly the NEW and the ENDED.
        assertEquals(listOf(true, false, false, true), events.map { it.wouldNotify })
        assertTrue(events.all { it.audience == Audience.MAIN && it.kind == Kind.LINE && it.category == Category.DISRUPTION })
        assertEquals(1, run.incidents().size)
        assertTrue(events.all { it.title == "31: Falschparker" && it.lines == listOf("31") })
        // "Announced" is set by the NEW and cleared by the ENDED.
        assertEquals(listOf(true, true, true, true, true, true, false), run.deltas.drop(2).map { d -> d.incidentStates.single().announced })
    }

    @Test
    fun liftsAndEscalatorsAreQuiet() {
        val run = run()
        run.wlItems(t(1), Wl.device("ftazS_1", "Karlsplatz", "Störung bekannt."), Wl.device("ftazS_2", "Karlsplatz", "Störung bekannt.", escalator = true))
        run.wlItems(t(2))
        run.wlItems(t(3))
        assertEquals(4, run.events.count { it.incidentId != null })
        assertTrue(run.events.filter { it.incidentId != null }.all { it.audience == Audience.QUIET && !it.wouldNotify && it.category == Category.FACILITY })
        assertEquals(listOf(Kind.LIFT, Kind.ESCALATOR, Kind.LIFT, Kind.ESCALATOR), run.events.filter { it.incidentId != null }.map { it.kind })
    }

    @Test
    fun plannedDisplayTextsAreQuietAndLongRunningStopNoticesAreMain() {
        val run = run()
        val saturday = Wl.display(2904, 401, "Einkaufssamstag\nKein Betrieb", t0 - 6 * HOUR, t0 + 3 * HOUR, line = "1A")
        val closure = Wl.display(4644, null, "Sperre Bahnsteig Richtung Floridsdorf", t0 - 90 * 24 * HOUR, t0 + 19 * 24 * HOUR)
        run.wlItems(t(1), saturday, closure)
        val events = run.events.filter { it.incidentId != null }.associateBy { it.incidentId!!.substringBefore('@') }
        val quiet = events.getValue("wl:kurz:401:36fca34a0dc6")
        assertEquals(Audience.QUIET, quiet.audience)
        assertEquals(Severity.SEVERE, quiet.severity)
        assertFalse(quiet.wouldNotify)
        val main = events.getValue("wl:kurz:S:a95db6fbcaec")
        assertEquals(Audience.MAIN, main.audience)
        assertEquals(Category.WORKS, main.category)
        assertFalse(main.wouldNotify)
        assertTrue(run.incident("wl:kurz:S:").longRunning)
        assertFalse(run.incident("wl:kurz:401:").longRunning)
    }

    private val unplannedInVienna = Him.Msg(
        9000001, "Stellwerksstörung", "Zwischen Mitte und Nord fahren derzeit keine Züge.", comp = "VL KI HIM ADHOC",
        from = Him.INSIDE_A, to = Him.INSIDE_B, sDate = "20261212", sTime = "150000", eDate = "20261212", eTime = "235900",
    )
    private val worksElsewhere = Him.Msg(9000002, "Bauarbeiten im Westen", "Die Züge werden umgeleitet.", from = Him.OUTSIDE_A, to = Him.OUTSIDE_B)
    private val longWorks = Him.Msg(
        9000003, "Bauarbeiten Probestrecke", "Zwischen Mitte und Nord fahren keine Züge.", from = Him.INSIDE_A, to = Him.INSIDE_B,
        sDate = "20261101", eDate = "20270630",
    )
    private val liftElsewhere = Him.Msg(9000004, "Aufzug außer Betrieb", "Der Aufzug zu Bahnsteig 2 ist gestört.", comp = "VL KI HIM ADHOC", from = Him.OUTSIDE_A)

    @Test
    fun railwayMessagesByScopeAndKind() {
        val run = run()
        run.him(t(1), Him.body(unplannedInVienna, worksElsewhere, longWorks, liftElsewhere))
        val events = run.events.filter { it.incidentId != null }.associateBy { it.incidentId!!.substringBefore('@') }
        val unplanned = events.getValue("oebb:him:9000001")
        assertEquals(Audience.MAIN, unplanned.audience)
        assertEquals(Kind.RAIL, unplanned.kind)
        assertEquals(Severity.SEVERE, unplanned.severity)
        assertTrue(unplanned.wouldNotify)
        assertEquals(SourceId.OEBB, unplanned.source)
        assertEquals(Audience.HIDDEN, events.getValue("oebb:him:9000002").audience)
        assertEquals(Audience.MAIN, events.getValue("oebb:him:9000003").audience)
        assertFalse(events.getValue("oebb:him:9000003").wouldNotify)
        val lift = events.getValue("oebb:him:9000004")
        assertEquals(Audience.HIDDEN, lift.audience)
        assertEquals(Kind.LIFT, lift.kind)
        assertEquals(Category.FACILITY, lift.category)
        // Order inside one poll: type, then kind (RAIL before LIFT), then id.
        assertEquals(listOf("oebb:him:9000001", "oebb:him:9000002", "oebb:him:9000003", "oebb:him:9000004"), run.events.filter { it.incidentId != null }.map { it.incidentId!!.substringBefore('@') })
    }

    @Test
    fun eventsOfOnePollAreSortedByTypeThenKindThenId() {
        val run = Run()
        val lift = Wl.device("ftazS_1", "Karlsplatz", "Störung bekannt.")
        val escalator = Wl.device("ftazS_2", "Karlsplatz", "Störung bekannt.", escalator = true)
        val stop = Wl.display(17, 0, "Kein Halt\nbis 22:30 Uhr", t0)
        val line5 = Wl.message("I20261212-0005", "5", "Verkehrsunfall", "Linie 5: Unregelmäßige Intervalle.", t0, lineId = 105)
        val line6 = Wl.message("I20261212-0006", "6", "Verkehrsunfall", "Linie 6: Unregelmäßige Intervalle.", t0, lineId = 106)
        run.wlItems(t(0), lift, line6)
        run.wlItems(t(1), line6)
        for (n in 2..4) run.noAnswer(SourceId.WL, t(n))
        // One poll: source back, an update, three new incidents of three kinds, and an end.
        val changed = Wl.message("I20261212-0006", "6", "Verkehrsunfall", "Linie 6: Fahrtbehinderung.", t0, lineId = 106)
        val delta = run.wlItems(t(5), escalator, stop, line5, changed)
        assertEquals(
            listOf("SOURCE_BACK -", "UPDATED LINE", "NEW LINE", "NEW STOP", "NEW ESCALATOR", "ENDED LIFT"),
            delta.events.map { e: FeedEvent -> "${e.type} ${e.kind ?: "-"}" },
        )
        assertNull(delta.events.first().incidentId)
        assertEquals(delta.events.map { it.id }.sorted(), delta.events.map { it.id })
        // Among equals the incident id decides.
        val two = Run()
        two.wlItems(t(0))
        val both = two.wlItems(t(1), line6, line5)
        assertEquals(listOf("wl:lang:I20261212-0005", "wl:lang:I20261212-0006"), both.events.map { it.incidentId!!.substringBefore('@') })
    }

    @Test
    fun aMissedMessageIsQuietAndAReopenedDisruptionNotifiesLikeANewOne() {
        val run = run()
        val active = Wl.message("I20261212-0042", "60", "Rettungseinsatz", "Linie 60: Unregelmäßige Intervalle.", t0, lineId = 160)
        run.wlItems(t(1), Wl.message("I20261212-0041", "U2", "Schadhaftes Fahrzeug", "Linie U2: Störung.", t0, status = "resolved", end = t0 + MIN), active)
        run.wlItems(t(2))
        run.wlItems(t(3))
        run.wlItems(t(4), active)
        val byType = run.events.filter { it.incidentId != null }.groupBy { it.type }
        val missed = byType.getValue(FeedType.MISSED).single()
        assertEquals(Audience.QUIET, missed.audience)
        assertFalse(missed.wouldNotify)
        assertEquals(listOf(true), byType.getValue(FeedType.NEW).map { it.wouldNotify })
        assertEquals(listOf(true), byType.getValue(FeedType.ENDED).map { it.wouldNotify })
        val reopened = byType.getValue(FeedType.REOPENED).single()
        assertEquals(Audience.MAIN, reopened.audience)
        assertTrue(reopened.wouldNotify)
        assertEquals("{}", reopened.detail.toString())
    }
}
