package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.HOUR
import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Precision
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.with
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules of Wiener Linien parts that the recordings do not exercise, on inline input. */
class WlRulesTest {
    private val t0 = at("2026-12-12T16:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L
    private fun run(): Run = Run().also { it.wlItems(t(0)) }

    private fun message(reason: String, description: String, start: Long = t0, end: Long? = null) =
        Wl.message("I20261212-0007", "5", reason, description, start, end = end, lineId = 105)

    @Test
    fun aMessageIsPlannedWorksByItsReasonOrByAPeriodOfADay() {
        fun category(item: JsonObject): Category = Run().also { it.wlItems(t(0), item) }.incidents().single().category
        assertEquals(Category.WORKS, category(message("Bauarbeiten", "Linie 5: Kurzführung wegen Bauarbeiten.")))
        assertEquals(Category.WORKS, category(message("Veranstaltung", "Linie 5: Umleitung.")))
        assertEquals(Category.DISRUPTION, category(message("Verkehrsunfall", "Linie 5: Umleitung wegen Bauarbeiten am Unfallort.")))
        // The part of the title after ": " counts like the reason.
        assertEquals(Category.WORKS, category(message("undefined", "Linie 5: Umleitung.").with("title" to JsonPrimitive("5: Gleisbauarbeiten"))))
        assertEquals(Category.DISRUPTION, category(message("Verkehrsunfall", "Linie 5: Umleitung.", end = t0 + 23 * HOUR)))
        assertEquals(Category.WORKS, category(message("Verkehrsunfall", "Linie 5: Umleitung.", end = t0 + 24 * HOUR)))
    }

    @Test
    fun aPlannedMessageIsQuietAndLongRunningFromFourteenDays() {
        val run = run()
        run.wlItems(t(1), message("Bauarbeiten", "Linie 5: Kurzführung.", start = t0 - HOUR, end = t0 + 13 * 24 * HOUR))
        val incident = run.incidents().single()
        assertFalse(incident.longRunning)
        assertEquals("QUIET", run.events.last().audience.name)
        assertEquals(SectionId.PLANNED, Board.section(incident, t(1)))
        val long = Run().also { it.wlItems(t(0), message("Bauarbeiten", "Linie 5: Kurzführung.", start = t0 - HOUR, end = t0 + 14 * 24 * HOUR)) }
        assertTrue(long.incidents().single().longRunning)
        assertEquals(SectionId.LONG_RUNNING, Board.section(long.incidents().single(), t(1)))
    }

    @Test
    fun aMessageWhoseStartLiesAheadIsPlannedUntilAMinuteBefore() {
        val run = run()
        val ahead = message("Demonstration", "Linie 5: Umleitung ab 17 Uhr.", start = t0 + 10 * MIN)
        run.wlItems(t(1), ahead)
        assertEquals(Status.PLANNED, run.incidents().single().status)
        run.wlItems(t0 + 9 * MIN, ahead)
        assertEquals(listOf("NEW", "STARTED"), run.eventLines().map { it.substringBefore(' ') })
        assertEquals(Status.ACTIVE, run.incidents().single().status)
    }

    @Test
    fun aDisplayTextIsPlannedWorksByDurationAlone() {
        fun category(hours: Int) = Run().also {
            it.wlItems(t(0), Wl.display(5, 105, "Verkehrsunfall\nBetrieb ab Oper", t0 - HOUR, t0 + (hours - 1) * HOUR, line = "5"))
        }.incidents().single().category
        assertEquals(Category.DISRUPTION, category(11))
        assertEquals(Category.WORKS, category(12))
    }

    @Test
    fun withoutAnEstimateOfTheMessageTheClockTimeOfADisplayTextIsTheExpectedEnd() {
        val run = run()
        val text = Wl.display(5, 105, "Verkehrsunfall\nKein Halt bis 18:30 Uhr", t0, line = "5")
        run.wlItems(t(1), message("Verkehrsunfall", "Linie 5: Fahrtbehinderung."), text)
        val incident = run.incidents().single()
        assertEquals(ExpectedEndKind.AT, incident.expectedEnd.kind)
        assertEquals(at("2026-12-12T18:30:00"), incident.expectedEnd.at)
        assertEquals("text", incident.expectedEnd.from)
        assertEquals("bis 18:30 Uhr", incident.expectedEnd.raw)
        // An estimate of the message comes first.
        run.wlItems(t(2), message("Verkehrsunfall", "Linie 5: Fahrtbehinderung. Voraussichtliche Dauer: 17:15 Uhr."), text)
        assertEquals(at("2026-12-12T17:15:00"), run.incidents().single().expectedEnd.at)
    }

    @Test
    fun theLineOfADisplayCopyWithoutRelatedLinesComesFromTheLineTableOrItsId() {
        val run = run()
        // Nobody has named line id 777 yet.
        val unknown = Wl.display(5, 777, "Verkehrsunfall\nUmleitung", t0)
        val first = run.wlItems(t(1), unknown)
        assertEquals(listOf("#777"), run.incidents().single().lines.map { it.name })
        assertEquals(Kind.LINE, run.incidents().single().kind)
        assertTrue(first.lineRefs.isEmpty())

        // A message teaches the table; a display text that appears afterwards gets the label.
        val teacher = Wl.message("I20261212-0008", "77A", "Rettungseinsatz", "Linie 77A: Unregelmäßige Intervalle.", t0, lineId = 777)
        val learned = run.wlItems(t(2), unknown, teacher)
        assertEquals(listOf(LineRef(777, "77A", "ptTram")), learned.lineRefs)
        assertEquals(listOf(LineRef(777, "77A", "ptTram")), run.engine.state().lineTable())
        val later = run.wlItems(t(3), unknown, teacher, Wl.display(6, 777, "Rettungseinsatz\nBetrieb ab Oper", t0))
        assertTrue(later.lineRefs.isEmpty())
        val joined = run.incident("wl:lang:I20261212-0008")
        assertEquals(2, joined.parts.size)
        assertEquals("77A", joined.parts.first().line)
        // A copy that carries both the id and a name teaches the table too.
        val other = Run().also { it.wlItems(t(0), Wl.display(5, 778, "Verkehrsunfall\nUmleitung", t0, line = "78A")) }
        assertEquals(listOf(LineRef(778, "78A", null)), other.engine.state().lineTable())
    }

    @Test
    fun oddNamesAreKeptLoggedOnceAndFlaggedWhenTheyAreMany() {
        val run = run()
        val odd = Wl.display(1, 5, "Verkehrsunfall\nUmleitung", t0, line = "5").with("name" to JsonPrimitive("X-1"))
        val normal = (1..5).map { Wl.display(it, 105, "Fahrtbehinderung\nFalschparker", t0, line = "5") }
        val few = run.wl(t(1), Wl.body(normal + odd))
        // One of six: logged for the item, the source is not flagged.
        assertEquals(listOf("kurz_name_shape"), few.anomalies.map { it.code })
        assertEquals("X-1", few.anomalies.single().rawId)
        assertEquals("wl:kurz:raw:X-1", run.incident("wl:kurz:raw:").key)
        assertTrue(run.wl(t(2), Wl.body(normal + odd)).anomalies.isEmpty())
        // Two of six, more than a fifth: the shape of the source changed.
        val odd2 = odd.with("name" to JsonPrimitive("X-2"))
        val many = run.wl(t(3), Wl.body(normal.take(4) + odd + odd2))
        assertEquals(listOf("kurz_name_shape", "shape_changed"), many.anomalies.map { it.code })
        assertNull(many.anomalies.last().rawId)
    }

    @Test
    fun aParentNameThatDoesNotFitIsLoggedAndTheItemIsItsOwnRoot() {
        val run = run()
        val delta = run.wlItems(t(1), message("Verkehrsunfall", "Linie 5: Fahrtbehinderung.").with("parentName" to JsonPrimitive("I20261212-0001")))
        assertEquals(listOf("parent_mismatch"), delta.anomalies.map { it.code })
        assertEquals("wl:lang:I20261212-0007", run.incidents().single().key)
    }

    @Test
    fun aTextThatMatchesNoRowIsUnknownAndCounted() {
        val run = run()
        val delta = run.wlItems(t(1), message("Verkehrsunfall", "Linie 5: Bitte beachten Sie die Durchsagen."))
        val incident = run.incidents().single()
        assertEquals(Effect.UNKNOWN_EFFECT, incident.effect)
        assertNull(incident.effectRule)
        assertEquals(Severity.WARNING, incident.severity)
        assertEquals(listOf("effect_unmatched"), delta.anomalies.map { it.code })
        assertEquals(Cause.ACCIDENT, incident.cause)
    }

    @Test
    fun aDeviceKeepsItsWindowAsWrittenAndUsesItForNothing() {
        val lift = Wl.device("ftazS_1017626", "Kliebergasse", "Aufzug ist wegen Bauarbeiten bis 31.12.2026 außer Betrieb!", line = "18").let { base ->
            val attributes = JsonObject((base.getValue("attributes") as JsonObject) + mapOf("ausVon" to JsonPrimitive("13.12.2026 20:45"), "ausBis" to JsonPrimitive("14.12.2026 00:45")))
            base.with(
                "attributes" to attributes,
                "time" to buildJsonObject {
                    put("start", "2026-12-13T20:45:00.000+0100")
                    put("end", "2026-12-14T00:45:00.000+0100")
                },
            )
        }
        val run = Run().also { it.wlItems(t(0), lift) }
        val incident = run.incidents().single()
        assertEquals(Kind.LIFT, incident.kind)
        assertEquals(Category.FACILITY, incident.category)
        // The window lies in the future while the device is already out of order: it is no start and no end.
        assertEquals(Status.ACTIVE, incident.status)
        assertNull(incident.times.statedStart)
        assertNull(incident.activePeriod.end)
        assertEquals(
            """{"window":{"ausVon":"13.12.2026 20:45","ausBis":"14.12.2026 00:45"},"deviceId":"XX 01","station":"Kliebergasse"}""",
            incident.extra.toString(),
        )
        assertEquals("""{"reason":"Aufzug ist wegen Bauarbeiten bis 31.12.2026 außer Betrieb!"}""", incident.causeRaw.toString())
        assertEquals(Cause.CONSTRUCTION, incident.cause)
        assertEquals(Precision.DAY, incident.expectedEnd.precision)
        assertEquals(at("2026-12-31T23:59:00"), incident.expectedEnd.at)
        assertTrue(incident.longRunning)
        assertEquals("Kliebergasse", incident.title)
        assertEquals(listOf("18"), incident.lines.map { it.name })
        assertEquals(listOf(4100), incident.stops)
        val part = incident.parts.single()
        assertEquals("Kliebergasse", part.text?.title)
        assertEquals("Bahnsteig - Ausgang", part.text?.body)
        assertEquals(listOf(Effect.ACCESSIBILITY_ISSUE, Severity.INFO, "facility"), listOf(part.effect, part.severity, part.effectRule))
        // Entries of relatedLines that are not line labels are dropped; a device without a window says so.
        val odd = Run().also { it.wlItems(t(0), Wl.device("ftazS_9", "Karlsplatz", "Störung bekannt.", line = "Passage")) }
        assertTrue(odd.incidents().single().lines.isEmpty())
        assertEquals("""{"window":null,"deviceId":"XX 01","station":"Karlsplatz"}""", odd.incidents().single().extra.toString())
    }

    @Test
    fun aDeviceWithoutADatedOrConstructionReasonIsNotLongRunning() {
        fun long(reason: String) = Run().also { it.wlItems(t(0), Wl.device("ftazS_1", "Karlsplatz", reason)) }.incidents().single().longRunning
        assertFalse(long("Störung bekannt, erforderliche Maßnahmen wurden eingeleitet."))
        assertFalse(long("Voraussichtlich bis 20.12.2026 außer Betrieb!"))
        assertTrue(long("Voraussichtlich bis 26.12.2026 außer Betrieb!"))
        assertTrue(long("AUFZUGSERNEUERUNG Voraussichtlich bis 18.12.2026 außer Betrieb!"))
        assertTrue(long("Aufzugsanlage ist wegen Bauarbeiten bis 2030 außer Betrieb!"))
    }
}
