package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every row of the effect table on the recorded Wiener Linien texts. */
class EffectTableTest {
    private fun rule(text: String, category: Category = Category.DISRUPTION): String? = EffectTable.of(text, category).rule

    /** The 22 display texts of the answer of 16:57 and the 8 message texts of all recorded answers. */
    private val recorded = listOf(
        "Linie 71: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen." to "nachwirkung",
        "Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen." to "nachwirkung",
        "Linie U2: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen." to "nachwirkung",
        "Einkaufssamstag\nKein Betrieb" to "kein_betrieb",
        "Verkehrsunfall\nUmleitung über Linie 31" to "umleitung",
        "Demonstration\nUmleitung über O+1+2" to "umleitung",
        "Falschparker\nBetrieb ab Gaußplatz" to "kurzfuehrung",
        "Demonstration\nBetrieb ab Rennweg" to "kurzfuehrung",
        "Demonstration\nBetrieb ab Schwarzenbergplatz" to "kurzfuehrung",
        "Einkaufssamstag\nBetrieb ab Neubaugasse " to "kurzfuehrung",
        "Einkaufssamstag\nBetrieb ab Neubaugasse, Burggasse" to "kurzfuehrung",
        "Bauarbeiten\nBetrieb ab Vivariumstraße 2" to "kurzfuehrung",
        "Kein Halt\nbis 22:30 Uhr\nNo Stop\nuntil 10:30 PM" to "kein_halt",
        "Haltestelle Parlament zur Beschleunigung der Straßenbahnlinien dauerhaft aufgelassen. Bitte auf nahegelegene Haltestellen ausweichen." to "kein_halt",
        "Haltestelle Stadionbrücke im Rahmen des Straßenbahn-Neubaus der Linie 18 aufgelassen. Bitte auf nahegelegene Haltestellen ausweichen." to "kein_halt",
        "Sperre Bahnsteig Richtung Floridsdorf" to "kein_halt",
        "Linie 1: Fahrtbehinderung in Richtung Stefan-Fadinger-Platz. Voraussichtliche Dauer: 17:15 Uhr. Grund: Verkehrsunfall im Bereich Schwedenplatz." to "fahrtbehinderung",
        "Fahrtbehinderung\nFalschparker" to "fahrtbehinderung",
        "Fahrtbehinderung\nwegen Rettungseinsatz" to "fahrtbehinderung",
        "Fahrtbehinderung\nVerkehrsunfall" to "fahrtbehinderung",
        "Linie O: Unregelmäßige Intervalle in beiden Richtungen. Grund: Verkehrsüberlastung." to "unregelmaessig",
        "Linie 60: Unregelmäßige Intervalle in beiden Richtungen. Grund: Rettungseinsatz." to "unregelmaessig",
        "Linie 95A: Unregelmäßige Intervalle in beiden Richtungen. Grund: Schadhaftes Fahrzeug." to "unregelmaessig",
        "Die Linie U2 fährt derzeit zwischen den Stationen Schottenring und Taborstraße in beiden Richtungen über Gleis 2 und fährt daher " +
            "unregelmäßig. Voraussichtliche Dauer: 21:40 Uhr. Grund: Schadhaftes Fahrzeug." to "unregelmaessig",
        "Demonstration\nZüge halten bei Linie 2" to "halt_verlegt",
        "Demonstration\nZüge halten bei Linie O" to "halt_verlegt",
        "Falschparker\nZüge halten bei Linie 12" to "halt_verlegt",
        "Einkaufssamstag\nBusse halten Neubaugasse 69" to "halt_verlegt",
        "Bauarbeiten\nBusse halten Salvatorianerplatz" to "halt_verlegt",
        "Bauarbeiten\nEinstieg Leberstraße vor S-Bahn-Gebäude" to "halt_verlegt",
    )

    @Test
    fun all30RecordedTextsMatchTheirRow() {
        assertEquals(30, recorded.size)
        for ((text, expected) in recorded) assertEquals(text, expected, rule(text))
        // Rows seen in the recordings: all but the last one, which only the railway uses.
        assertEquals(EffectTable.rows.map { it.id }.dropLast(1).toSet(), recorded.map { it.second }.toSet())
    }

    @Test
    fun rowsCarryEffectAndSeverity() {
        fun check(text: String, effect: Effect, severity: Severity) {
            val match = EffectTable.of(text, Category.DISRUPTION)
            assertEquals(text, effect, match.effect)
            assertEquals(text, severity, match.severity)
        }
        check("Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.", Effect.SIGNIFICANT_DELAYS, Severity.INFO)
        check("Einkaufssamstag\nKein Betrieb", Effect.NO_SERVICE, Severity.SEVERE)
        check("Verkehrsunfall\nUmleitung über Linie 31", Effect.DETOUR, Severity.WARNING)
        check("Falschparker\nBetrieb ab Gaußplatz", Effect.REDUCED_SERVICE, Severity.WARNING)
        check("Sperre Bahnsteig Richtung Floridsdorf", Effect.MODIFIED_SERVICE, Severity.WARNING)
        check("Fahrtbehinderung\nFalschparker", Effect.SIGNIFICANT_DELAYS, Severity.WARNING)
        check("Linie O: Unregelmäßige Intervalle in beiden Richtungen. Grund: Verkehrsüberlastung.", Effect.SIGNIFICANT_DELAYS, Severity.INFO)
        check("Demonstration\nZüge halten bei Linie 2", Effect.STOP_MOVED, Severity.INFO)
        check("Zwischen A-Dorf und B-Stadt gelten geänderte Fahrzeiten.", Effect.MODIFIED_SERVICE, Severity.INFO)
    }

    @Test
    fun theAftermathRowStandsBeforeTheObstructionRow() {
        assertEquals("nachwirkung", rule("Linie 5: Nach einer Fahrtbehinderung kommt es zu Verspätungen."))
        assertEquals("nachwirkung", rule("Nach einer Betriebsstörung fährt die Linie wieder."))
        assertEquals("fahrtbehinderung", rule("Linie 5: Fahrtbehinderung in beiden Richtungen."))
    }

    @Test
    fun patternsNoRecordingContained() {
        assertEquals("kein_betrieb", rule("Die Linie 5 fährt derzeit nicht."))
        assertEquals("kein_betrieb", rule("Linie 5 verkehrt nicht."))
        assertEquals("kein_betrieb", rule("Der Betrieb ist eingestellt."))
        assertEquals("kein_betrieb", rule("Zwischen A und B fahren keine durchgehenden Züge."))
        assertEquals("umleitung", rule("Die Linie 5 wird umgeleitet."))
        assertEquals("kurzfuehrung", rule("Störung\nBetrieb nur zwischen A und B"))
        assertEquals("kurzfuehrung", rule("Die Linie wird kurzgeführt."))
        assertEquals("kurzfuehrung", rule("Zwischen A und B Schienenersatzverkehr."))
        assertEquals("kein_halt", rule("Die Züge halten nicht in A."))
        assertEquals("halt_verlegt", rule("Bitte die Ersatzhaltestelle benützen."))
        assertEquals("fahrplan", rule("Die Abfahrt wird um 10 Minuten vorverlegt."))
    }

    @Test
    fun theTextIsNormalizedJoinedAndLowerCasedBeforeMatching() {
        assertEquals("kein_betrieb", rule("KEIN  BETRIEB"))
        assertEquals("kein_halt", rule("Kein\nHalt"))
        // A word boundary is needed around "kein betrieb" and "sperre".
        assertNull(rule("Die Aussperre endet."))
        assertEquals("kein_halt", rule("Sperre des Bahnsteigs"))
    }

    @Test
    fun nothingMatchedIsUnknownAndItsSeverityFollowsTheCategory() {
        val disruption = EffectTable.of("Hinweis für Fahrgäste", Category.DISRUPTION)
        assertNull(disruption.rule)
        assertEquals(Effect.UNKNOWN_EFFECT, disruption.effect)
        assertEquals(Severity.WARNING, disruption.severity)
        assertEquals(Severity.INFO, EffectTable.of("Hinweis für Fahrgäste", Category.WORKS).severity)
        assertEquals(EffectTable.NO_ROW, disruption.row)
    }

    @Test
    fun facilitiesNeverUseTheTable() {
        assertEquals("facility", EffectTable.FACILITY.rule)
        assertEquals(Effect.ACCESSIBILITY_ISSUE, EffectTable.FACILITY.effect)
        assertEquals(Severity.INFO, EffectTable.FACILITY.severity)
    }
}
