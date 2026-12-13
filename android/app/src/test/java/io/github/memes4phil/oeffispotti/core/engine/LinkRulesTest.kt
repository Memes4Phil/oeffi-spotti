package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.with
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incident rules, section 2.3: link rules L1, L1G, L2 and L3, with the cases where more than one incident qualifies. */
class LinkRulesTest {
    private val t0 = at("2026-12-12T16:00:00")
    private fun t(step: Int): Long = t0 + step * 30_000L

    /** A run whose baseline is an empty answer, so that everything after it is news. */
    private fun run(): Run = Run().also { it.wlItems(t(0)) }

    private fun message31(name: String = "I20261212-0029") =
        Wl.message(name, "31", "Falschparker", "Linie 31: Fahrtbehinderung in beiden Richtungen.", t0, lineId = 131)

    private fun display31(stop: Int, text: String) = Wl.display(stop, 131, text, t0 + 60_000, t0 + 3_600_000, line = "31")

    private fun rules(run: Run, keyPrefix: String): List<LinkRule> = run.incident(keyPrefix).parts.map { it.link.rule }

    @Test
    fun l1DisplayTextsJoinTheMessageOfTheirLineInTheSamePoll() {
        val run = run()
        run.wlItems(
            t(1), message31(),
            display31(2160, "Fahrtbehinderung\nFalschparker"), display31(2161, "Fahrtbehinderung\nFalschparker"),
            display31(2195, "Falschparker\nBetrieb ab Gaußplatz"),
        )
        val incident = run.incidents().single()
        assertEquals("wl:lang:I20261212-0029", incident.key)
        assertEquals(3, incident.parts.size)
        assertEquals(listOf(LinkRule.L1, LinkRule.L1, LinkRule.FOUNDER), incident.parts.map { it.link.rule })
        assertEquals("""{"line":"31","by":"reason"}""", incident.parts[0].link.evidence.toString())
        assertNull(incident.parts[2].link.evidence)
        assertEquals(listOf("NEW wl:lang:I20261212-0029"), run.eventLines())
        // The two copies with the same text on the same line are one part.
        assertEquals(2, incident.parts.single { it.key == "wl:kurz:131:a6cfad5728e1" }.copies)
        assertEquals(4, incident.sources.size)
        assertEquals("31: Falschparker", incident.title)
        assertEquals(Kind.LINE, incident.kind)
    }

    @Test
    fun l1AlsoWorksWhenTheDisplayTextArrivesLaterAndWritesNoEvent() {
        val run = run()
        run.wlItems(t(1), message31())
        run.wlItems(t(2), message31(), display31(2160, "Fahrtbehinderung\nFalschparker"))
        assertEquals(listOf(LinkRule.L1, LinkRule.FOUNDER), rules(run, "wl:lang:I20261212-0029"))
        assertEquals(listOf("NEW wl:lang:I20261212-0029"), run.eventLines())
        // The link names the poll that made it and never changes.
        run.wlItems(t(3), message31(), display31(2160, "Fahrtbehinderung\nFalschparker"))
        assertEquals(t(2), run.incident("wl:lang:").parts[0].link.pollAt)
    }

    @Test
    fun l1MatchesTheTitleTailWhenTheReasonIsNotInTheText() {
        val run = run()
        val message = Wl.message("I20261212-0043", "95A", "Schadhaftes Fahrzeug", "Linie 95A: Unregelmäßige Intervalle.", t0, lineId = 495)
            .with("title" to JsonPrimitive("95A: Verspätungen"))
        run.wlItems(t(1), message, Wl.display(5, 495, "Verspätungen\nBetrieb ab Endstelle", t0, line = "95A"))
        val incident = run.incidents().single()
        assertEquals("""{"line":"95A","by":"title"}""", incident.parts.single { it.link.rule == LinkRule.L1 }.link.evidence.toString())
    }

    @Test
    fun l1WithTwoMessagesOfTheSameReasonOnTheLineJoinsNeither() {
        val run = run()
        run.wlItems(t(1), message31("I20261212-0029"), message31("I20261212-0030"), display31(2160, "Fahrtbehinderung\nFalschparker"))
        assertEquals(3, run.incidents().size)
        assertEquals(listOf(LinkRule.FOUNDER), rules(run, "wl:kurz:131:"))
        assertEquals(1, run.incident("wl:lang:I20261212-0029").parts.size)
    }

    @Test
    fun aDisplayTextOfAnotherLineOrReasonDoesNotJoin() {
        val run = run()
        run.wlItems(
            t(1), message31(),
            Wl.display(7, 105, "Fahrtbehinderung\nFalschparker", t0, line = "5"),
            display31(2160, "Fahrtbehinderung\nVerkehrsunfall"),
        )
        assertEquals(3, run.incidents().size)
    }

    private fun u2Message(name: String = "I20261212-0099", reason: String = "Schadhaftes Fahrzeug") = Wl.message(
        name, "U2", reason, "Linie U2: Unregelmäßige Intervalle in beiden Richtungen.", t0, lineId = 302, alertCause = "defective vehicle",
    )

    /** The copy from the research notes: the line is named only in the headline, the name carries line id 0. */
    private fun u2Copy(stop: Int) = Wl.display(stop, 0, "U2 Störung\nKein Betrieb zwischen Rathaus und Schottenring", t0 + 60_000, t0 + 3_600_000)

    @Test
    fun l1gAGenericTextJoinsTheOnlyMessageOfItsLine() {
        val run = run()
        run.wlItems(t(1), u2Message())
        run.wlItems(t(2), u2Message(), u2Copy(8647), u2Copy(8648), u2Copy(8649), u2Copy(8650))
        val incident = run.incidents().single()
        val display = incident.parts.single { it.link.rule == LinkRule.L1G }
        assertEquals("U2", display.line)
        assertEquals(4, display.copies)
        assertEquals("""{"line":"U2","by":"only_message_on_line"}""", display.link.evidence.toString())
        assertEquals(Severity.SEVERE, incident.severity)
        assertEquals(Effect.NO_SERVICE, incident.effect)
        assertEquals("kein_betrieb", incident.effectRule)
        assertEquals(listOf("NEW wl:lang:I20261212-0099", "UPDATED wl:lang:I20261212-0099"), run.eventLines())
        assertEquals("""["SEVERITY","EFFECT"]""", run.events.last().detail["facets"].toString())
        assertTrue(run.events.last().wouldNotify)
    }

    @Test
    fun l1gAlsoJoinsWhenMessageAndTextArriveInTheSamePoll() {
        val run = run()
        run.wlItems(t(1), u2Message(), u2Copy(8647))
        assertEquals(listOf(LinkRule.L1G, LinkRule.FOUNDER), rules(run, "wl:lang:I20261212-0099"))
        assertEquals(1, run.incidents().size)
    }

    @Test
    fun l1gWithTwoMessagesOnTheLineFoundsItsOwnIncident() {
        val run = run()
        run.wlItems(t(1), u2Message("I20261212-0098", "Rettungseinsatz"), u2Message("I20261212-0099"), u2Copy(8647))
        assertEquals(3, run.incidents().size)
        val own = run.incident("wl:kurz:0:")
        assertEquals("U2: Störung", own.title)
        assertEquals(Kind.LINE, own.kind)
        assertEquals(listOf("U2"), own.lines.map { it.name })
    }

    @Test
    fun withoutAMessageTheGenericTextIsItsOwnIncidentWithTheHeadlineLine() {
        val run = run()
        run.wlItems(t(1), u2Copy(8647), u2Copy(8648), u2Copy(8649), u2Copy(8650))
        val incident = run.incidents().single()
        assertEquals("U2: Störung", incident.title)
        assertEquals(Severity.SEVERE, incident.severity)
        assertEquals(1, incident.parts.size)
        assertEquals(4, incident.parts[0].copies)
        assertEquals(listOf(8647, 8648, 8649, 8650), incident.stops)
        assertNull(incident.lines.single().id)
    }

    private fun display60(stop: Int, text: String) = Wl.display(stop, 160, text, t0, t0 + 3_600_000, line = "60")

    @Test
    fun l2DisplayTextsOfOneLineAndCauseAreOneIncident() {
        val run = run()
        run.wlItems(
            t(1),
            display60(1606, "Fahrtbehinderung\nwegen Rettungseinsatz"), display60(1623, "Rettungseinsatz\nBetrieb ab Westbahnhof"),
            Wl.display(9, 110, "Fahrtbehinderung\nwegen Rettungseinsatz", t0, line = "10"),
            display60(1700, "Fahrtbehinderung\nVerkehrsunfall"),
        )
        // Same line and cause: one incident. Another line or another cause: their own.
        assertEquals(3, run.incidents().size)
        val joined = run.incidents().single { it.parts.size == 2 }
        assertEquals(listOf("60"), joined.lines.map { it.name })
        assertEquals("60: Rettungseinsatz", joined.title)
        val link = joined.parts.single { it.link.rule == LinkRule.L2 }.link
        assertEquals("""{"line":"60","cause":"rettungseinsatz"}""", link.evidence.toString())
        // The founder is the part with the smaller key.
        assertEquals(joined.parts.minOf { it.key }, joined.key)
    }

    @Test
    fun aTextThatBecameAbsentInThisPollAttractsL2() {
        val run = run()
        val first = display60(1606, "Fahrtbehinderung\nwegen Rettungseinsatz")
        val second = display60(1623, "Rettungseinsatz\nBetrieb ab Westbahnhof")
        run.wlItems(t(1), first)
        // The first text became absent in this poll (held over, not ended) while the second appears: the source
        // replaced its text, so the second continues the incident (decision of 2026-12-13).
        run.wlItems(t(2), second)
        val incident = run.open().single()
        val link = incident.parts.single { it.key != incident.key }.link
        assertEquals(LinkRule.L2, link.rule)
        // The link row says why: the only matching text is the one that became absent in this poll.
        assertEquals("""{"line":"60","cause":"rettungseinsatz","via":"absent"}""", link.evidence.toString())
        assertEquals(1, run.events.count { it.type == FeedType.NEW })
    }

    @Test
    fun aTextAbsentTwiceAttractsNothingAndTwoCandidatesJoinNeither() {
        val run = run()
        val first = display60(1606, "Fahrtbehinderung\nwegen Rettungseinsatz")
        val second = display60(1623, "Rettungseinsatz\nBetrieb ab Westbahnhof")
        val third = display60(1640, "Rettungseinsatz\nZüge halten bei Linie 2")
        run.wlItems(t(1), first)
        run.wlItems(t(2))
        // The first text is absent for the second time and ends: the second founds its own incident.
        run.wlItems(t(3), second)
        // The first comes back inside 30 minutes and reopens its own incident.
        run.wlItems(t(4), first, second)
        assertEquals(2, run.open().size)
        // Both are present: two incidents qualify for the third text, so it founds its own.
        run.wlItems(t(5), first, second, third)
        assertEquals(3, run.open().size)
        assertTrue(run.incidents().all { it.parts.size == 1 })
        assertEquals(3, run.events.count { it.type == FeedType.NEW })
    }

    @Test
    fun l3TheMessageArrivesAfterItsDisplayTexts() {
        val run = run()
        run.wlItems(t(1), display31(2160, "Fahrtbehinderung\nFalschparker"))
        run.wlItems(t(2), display31(2160, "Fahrtbehinderung\nFalschparker"), display31(2195, "Falschparker\nBetrieb ab Gaußplatz"))
        run.wlItems(t(3), display31(2160, "Fahrtbehinderung\nFalschparker"), display31(2195, "Falschparker\nBetrieb ab Gaußplatz"), message31())
        val incident = run.incidents().single()
        // The incident keeps the id of the first display text.
        assertEquals("wl:kurz:131:a6cfad5728e1", incident.key)
        assertEquals(
            mapOf("wl:kurz:131:a6cfad5728e1" to LinkRule.FOUNDER, "wl:kurz:131:b557d56d641a" to LinkRule.L2, "wl:lang:I20261212-0029" to LinkRule.L3),
            incident.parts.associate { it.key to it.link.rule },
        )
        assertEquals("""{"lines":["31"],"reason":"Falschparker"}""", incident.parts.single { it.link.rule == LinkRule.L3 }.link.evidence.toString())
        assertEquals("31: Falschparker", incident.title)
        assertEquals("I20261212-0029", incident.text.headRawId)
        assertEquals(131, incident.lines.single().id)
        // A message that joins is not a text change: NEW, then the short run (EFFECT), nothing for the message.
        assertEquals(listOf("NEW wl:kurz:131:a6cfad5728e1", "UPDATED wl:kurz:131:a6cfad5728e1"), run.eventLines())
        assertEquals("""["EFFECT"]""", run.events.last().detail["facets"].toString())
    }

    @Test
    fun l3JoinsAGenericTextOfTheLine() {
        val run = run()
        run.wlItems(t(1), u2Copy(8647))
        run.wlItems(t(2), u2Copy(8647), u2Message())
        assertEquals(listOf(LinkRule.FOUNDER, LinkRule.L3), rules(run, "wl:kurz:0:"))
        assertEquals("U2: Schadhaftes Fahrzeug", run.incidents().single().title)
    }

    @Test
    fun l3WithTwoCandidatesFoundsItsOwnIncident() {
        val run = run()
        val five = Wl.display(51, 105, "Fahrtbehinderung\nVerkehrsunfall", t0, line = "5")
        val six = Wl.display(61, 106, "Fahrtbehinderung\nVerkehrsunfall", t0, line = "6")
        run.wlItems(t(1), five, six)
        assertEquals(2, run.incidents().size)
        val both = Wl.message("I20261212-0050", "5", "Verkehrsunfall", "Linien 5 und 6: Fahrtbehinderung.", t0).with(
            "relatedLines" to JsonArray(listOf(JsonPrimitive("5"), JsonPrimitive("6"))),
            "relatedLinesDetails" to JsonArray(listOf(line(105, "5"), line(106, "6"))),
        )
        run.wlItems(t(2), five, six, both)
        assertEquals(3, run.incidents().size)
        assertEquals(listOf(LinkRule.FOUNDER), rules(run, "wl:lang:I20261212-0050"))
        assertEquals(listOf("5", "6"), run.incident("wl:lang:").lines.map { it.name })
    }

    @Test
    fun l3DoesNotApplyToAnIncidentThatAlreadyHasALiveMessage() {
        val run = run()
        run.wlItems(t(1), message31("I20261212-0029"), display31(2160, "Fahrtbehinderung\nFalschparker"))
        run.wlItems(t(2), message31("I20261212-0029"), display31(2160, "Fahrtbehinderung\nFalschparker"), message31("I20261212-0030"))
        assertEquals(2, run.incidents().size)
        assertEquals(listOf(LinkRule.FOUNDER), rules(run, "wl:lang:I20261212-0030"))
    }

    @Test
    fun stopNoticesAndDevicesNeverLink() {
        val run = run()
        run.wlItems(
            t(1),
            Wl.display(16, null, "Sperre Bahnsteig Richtung Floridsdorf", t0), Wl.display(48, null, "Sperre Bahnsteig Richtung Floridsdorf", t0),
            Wl.display(17, 0, "Kein Halt\nbis 22:30 Uhr", t0), Wl.display(47, 0, "Kein Halt\nbis 22:30 Uhr", t0),
            Wl.device("ftazS_1", "Karlsplatz", "Störung bekannt."), Wl.device("ftazS_2", "Karlsplatz", "Störung bekannt."),
        )
        // Copies of one notice collapse; the notice named S and the one named R<stop>-0 are parts of their own; one incident per device.
        assertEquals(4, run.incidents().size)
        assertTrue(run.incidents().all { it.parts.size == 1 })
        assertEquals(Kind.STOP, run.incident("wl:kurz:S:").kind)
        assertEquals("Kein Halt", run.incident("wl:kurz:0:").title)
        assertEquals(listOf(17, 47), run.incident("wl:kurz:0:").stops)
    }

    private fun line(id: Int, name: String): JsonObject = buildJsonObject {
        put("lineId", id)
        put("lineName", name)
        put("vehicleType", "ptTram")
    }
}
