package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.model.Cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CauseWordsTest {
    private class Case(val text: String, val slug: String, val generic: Boolean, val planned: Boolean)

    /** The 22 display texts of the answer of 16:57. */
    private val recorded = listOf(
        Case("Kein Halt\nbis 22:30 Uhr\nNo Stop\nuntil 10:30 PM", "kein-halt", generic = true, planned = false),
        Case("Fahrtbehinderung\nVerkehrsunfall", "verkehrsunfall", generic = false, planned = false),
        Case("Verkehrsunfall\nUmleitung über Linie 31", "verkehrsunfall", generic = false, planned = false),
        Case("Falschparker\nZüge halten bei Linie 12", "falschparker", generic = false, planned = false),
        Case("Fahrtbehinderung\nFalschparker", "falschparker", generic = false, planned = false),
        Case("Falschparker\nBetrieb ab Gaußplatz", "falschparker", generic = false, planned = false),
        Case("Fahrtbehinderung\nwegen Rettungseinsatz", "rettungseinsatz", generic = false, planned = false),
        Case("Demonstration\nUmleitung über O+1+2", "demonstration", generic = false, planned = false),
        Case("Demonstration\nBetrieb ab Rennweg", "demonstration", generic = false, planned = false),
        Case("Demonstration\nZüge halten bei Linie 2", "demonstration", generic = false, planned = false),
        Case("Demonstration\nBetrieb ab Schwarzenbergplatz", "demonstration", generic = false, planned = false),
        Case("Demonstration\nZüge halten bei Linie O", "demonstration", generic = false, planned = false),
        Case("Einkaufssamstag\nKein Betrieb", "einkaufssamstag", generic = false, planned = true),
        Case("Einkaufssamstag\nBetrieb ab Neubaugasse ", "einkaufssamstag", generic = false, planned = true),
        Case("Einkaufssamstag\nBetrieb ab Neubaugasse, Burggasse", "einkaufssamstag", generic = false, planned = true),
        Case("Einkaufssamstag\nBusse halten Neubaugasse 69", "einkaufssamstag", generic = false, planned = true),
        Case("Bauarbeiten\nBusse halten Salvatorianerplatz", "bauarbeiten", generic = false, planned = true),
        Case("Bauarbeiten\nEinstieg Leberstraße vor S-Bahn-Gebäude", "bauarbeiten", generic = false, planned = true),
        Case("Bauarbeiten\nBetrieb ab Vivariumstraße 2", "bauarbeiten", generic = false, planned = true),
        Case(
            "Haltestelle Stadionbrücke im Rahmen des Straßenbahn-Neubaus der Linie 18 aufgelassen. Bitte auf nahegelegene Haltestellen ausweichen.",
            "haltestelle-stadionbruecke-im-rahmen-des-strassenbahn-neubaus-der-linie-18-aufgelassen-bitte-auf-nahegelegene-haltestellen-ausweichen",
            generic = false, planned = true,
        ),
        Case("Sperre Bahnsteig Richtung Floridsdorf", "sperre-bahnsteig-richtung-floridsdorf", generic = false, planned = true),
        Case(
            "Haltestelle Parlament zur Beschleunigung der Straßenbahnlinien dauerhaft aufgelassen. Bitte auf nahegelegene Haltestellen ausweichen.",
            "haltestelle-parlament-zur-beschleunigung-der-strassenbahnlinien-dauerhaft-aufgelassen-bitte-auf-nahegelegene-haltestellen-ausweichen",
            generic = false, planned = true,
        ),
    )

    private fun planned(text: String): Boolean {
        val norm = Normalize.n1(text)
        return CauseWords.isPlannedCause(CauseWords.ofDisplay(norm).cause) || CauseWords.isPlannedNotice(norm)
    }

    @Test
    fun causeWordOfThe22RecordedDisplayTexts() {
        assertEquals(22, recorded.size)
        for (case in recorded) {
            val cause = CauseWords.ofDisplay(Normalize.n1(case.text))
            assertEquals(case.text, case.slug, Normalize.slug(cause.cause))
            assertEquals(case.text, case.generic, cause.generic)
            assertNull(case.text, cause.headlineLine)
            assertEquals(case.text, case.planned, planned(case.text))
        }
        // 12 planned by word, 12 unplanned parts at 16:57 (one text sits on three lines); by text it is 10 and 12.
        assertEquals(10, recorded.count { it.planned })
    }

    @Test
    fun effectWordFirstTakesTheSecondLineWithoutWegen() {
        assertEquals("Falschparker", CauseWords.ofDisplay("Fahrtbehinderung\nFalschparker").cause)
        assertEquals("Rettungseinsatz", CauseWords.ofDisplay("Fahrtbehinderung\nwegen Rettungseinsatz").cause)
        assertEquals("Polizeieinsatz", CauseWords.ofDisplay("Verspätungen\nWegen  Polizeieinsatz").cause)
    }

    @Test
    fun effectWordFollowedByAnInstructionOrNothingIsGeneric() {
        val kein = CauseWords.ofDisplay("Kein Halt\nbis 22:30 Uhr\nNo Stop\nuntil 10:30 PM")
        assertEquals("Kein Halt", kein.cause)
        assertTrue(kein.generic)
        assertTrue(CauseWords.ofDisplay("Störung").generic)
        assertTrue(CauseWords.ofDisplay("Fahrtbehinderung\nBetrieb ab Marathonweg").generic)
        assertEquals("Fahrtbehinderung", CauseWords.ofDisplay("Fahrtbehinderung\nBetrieb ab Marathonweg").cause)
    }

    @Test
    fun theU2SampleNamesItsLineInTheHeadline() {
        val cause = CauseWords.ofDisplay("U2 Störung\nKein Betrieb zwischen Rathaus und Schottenring")
        assertEquals("U2", cause.headlineLine)
        assertEquals("Störung", cause.cause)
        assertTrue(cause.generic)
        assertEquals("stoerung", Normalize.slug(cause.cause))
        // The headline rule gives one cause word for both headline words.
        assertEquals("Störung", CauseWords.ofDisplay("13A Betriebsstörung").cause)
        assertEquals("13A", CauseWords.ofDisplay("13A Betriebsstörung").headlineLine)
        // Not a line label: an ordinary first line.
        assertNull(CauseWords.ofDisplay("Linie Störung").headlineLine)
        assertNull(CauseWords.ofDisplay("U7 Störung").headlineLine)
    }

    @Test
    fun aStopNameInAnInstructionLineDoesNotMakeATextPlanned() {
        assertFalse(planned("Verkehrsunfall\nBetrieb ab Marathonweg"))
        assertFalse(planned("Fahrtbehinderung\nBetrieb ab Marathonweg"))
        assertFalse(planned("Falschparker\nBusse halten Naschmarkt"))
        // Not followed by a letter: "Marathon" is planned, "Marathonweg" as a cause line is not.
        assertTrue(planned("Marathon\nUmleitung über Ring"))
        assertFalse(planned("Marathonweg gesperrt"))
        assertTrue(planned("Bauarbeiten, Umleitung"))
        assertTrue(planned("Fahrtbehinderung\nwegen Veranstaltung"))
        assertFalse(planned("Demonstration\nBetrieb ab Rennweg"))
    }

    @Test
    fun standingNoticesArePlannedByTheirWords() {
        assertTrue(CauseWords.isPlannedNotice("Haltestelle X dauerhaft aufgelassen."))
        assertTrue(CauseWords.isPlannedNotice("Sperre Bahnsteig Richtung Floridsdorf"))
        // "Sperre" only at the start of the text.
        assertFalse(CauseWords.isPlannedNotice("Polizeieinsatz\nSperre der Station"))
    }

    @Test
    fun causeEnumOfMessagesComesFromAlertCause() {
        assertEquals(Cause.ACCIDENT, CauseWords.ofAlertCause("accident"))
        assertEquals(Cause.DEMONSTRATION, CauseWords.ofAlertCause("demonstration"))
        assertEquals(Cause.TECHNICAL_PROBLEM, CauseWords.ofAlertCause("defective vehicle"))
        assertEquals(Cause.MEDICAL_EMERGENCY, CauseWords.ofAlertCause("emergency medical services"))
        assertEquals(Cause.UNKNOWN_CAUSE, CauseWords.ofAlertCause("undefined alert cause"))
        assertEquals(Cause.OTHER_CAUSE, CauseWords.ofAlertCause("heavy traffic"))
        assertEquals(Cause.OTHER_CAUSE, CauseWords.ofAlertCause("vehicle on the line"))
        assertEquals(Cause.OTHER_CAUSE, CauseWords.ofAlertCause(null))
    }

    @Test
    fun causeEnumOfDisplayTextsComesFromAWord() {
        assertEquals(Cause.CONSTRUCTION, CauseWords.ofDisplayText("Bauarbeiten\nBetrieb ab Vivariumstraße 2"))
        assertEquals(Cause.DEMONSTRATION, CauseWords.ofDisplayText("Demonstration\nBetrieb ab Rennweg"))
        assertEquals(Cause.ACCIDENT, CauseWords.ofDisplayText("Fahrtbehinderung\nVerkehrsunfall"))
        assertEquals(Cause.MEDICAL_EMERGENCY, CauseWords.ofDisplayText("Fahrtbehinderung\nwegen Rettungseinsatz"))
        assertEquals(Cause.POLICE_ACTIVITY, CauseWords.ofDisplayText("Fahrtbehinderung\nPolizeieinsatz"))
        assertEquals(Cause.UNKNOWN_CAUSE, CauseWords.ofDisplayText("Fahrtbehinderung\nFalschparker"))
        assertEquals(Cause.UNKNOWN_CAUSE, CauseWords.ofDisplayText("Einkaufssamstag\nKein Betrieb"))
    }

    @Test
    fun causeEnumOfDevicesComesFromTheReason() {
        assertEquals(Cause.CONSTRUCTION, CauseWords.ofDeviceReason("Aufzug ist wegen Bauarbeiten bis 31.12.2026 außer Betrieb!"))
        assertEquals(Cause.MAINTENANCE, CauseWords.ofDeviceReason("AUFZUGSERNEUERUNG Voraussichtlich bis 18.12.2026 außer Betrieb!"))
        assertEquals(Cause.MAINTENANCE, CauseWords.ofDeviceReason("An der Instandsetzung wird bereits gearbeitet."))
        assertEquals(Cause.UNKNOWN_CAUSE, CauseWords.ofDeviceReason("Störung bekannt, erforderliche Maßnahmen wurden eingeleitet."))
    }

    @Test
    fun openEndWords() {
        assertEquals("bis auf weiteres", CauseWords.openEnd("Die Linie fährt bis auf weiteres nicht."))
        assertEquals("Nicht absehbar", CauseWords.openEnd("Dauer: Nicht absehbar"))
        assertNull(CauseWords.openEnd("Voraussichtliche Dauer: 17:15 Uhr."))
    }

    @Test
    fun lineLabels() {
        for (label in listOf("U1", "U6", "5", "13A", "62", "D", "O", "N25", "WLB", "71")) assertTrue(label, CauseWords.LINE_LABEL.matches(label))
        for (label in listOf("U7", "S45", "1234", "Aufzug", "", "u1")) assertFalse(label, CauseWords.LINE_LABEL.matches(label))
    }
}
