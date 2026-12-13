package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.rawItem
import io.github.memes4phil.oeffispotti.core.source.RawCategory
import io.github.memes4phil.oeffispotti.core.with
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Part keys for every name shape (rules W1 to W3, O1). */
class PartKeysTest {
    private val t = at("2026-12-12T16:15:00")

    private fun message(name: String, parent: String) =
        PartKeys.of(rawItem(Wl.message(name, "31", "Falschparker", "Linie 31: Fahrtbehinderung.", t, parent = parent), RawCategory.MESSAGE))

    private fun display(name: String, text: String = "Fahrtbehinderung\nFalschparker") =
        PartKeys.of(rawItem(Wl.display(1, 1, text, t).with("name" to JsonPrimitive(name)), RawCategory.DISPLAY))

    @Test
    fun rootAndFollowUpShareOneKey() {
        val root = message("I20261212-0029", "I20261212-0029")
        assertEquals(PartRef("wl:lang:I20261212-0029", PartType.MESSAGE, "ROOT", 0), root)
        val followUp = message("I20261212-0029-F01", "I20261212-0029")
        assertEquals(PartRef("wl:lang:I20261212-0029", PartType.MESSAGE, "FOLLOW_UP", 1), followUp)
        assertEquals(12, message("I20261212-0029-F12", "I20261212-0029").n)
    }

    @Test
    fun emptyParentNameMakesTheItemItsOwnRoot() {
        assertEquals(PartRef("wl:lang:I20261212-0029", PartType.MESSAGE, "ROOT", 0), message("I20261212-0029", ""))
    }

    @Test
    fun anyOtherShapeIsItsOwnRootAndIsLogged() {
        val odd = message("I20261212-0029-X1", "I20261212-0029")
        assertEquals("wl:lang:I20261212-0029-X1", odd.key)
        assertEquals("ROOT", odd.role)
        assertEquals("parent_mismatch", odd.anomaly)
        assertEquals("parent_mismatch", message("I20261212-0031", "I20261212-0029").anomaly)
        assertEquals("parent_mismatch", message("I20261212-0029-F", "I20261212-0029").anomaly)
    }

    @Test
    fun displayCopyWithStopAndLine() {
        val ref = display("R2160-131")
        assertEquals("wl:kurz:131:a6cfad5728e1", ref.key)
        assertEquals(PartType.DISPLAY, ref.type)
        assertEquals("COPY", ref.role)
        assertEquals(131, ref.lineId)
        assertEquals(2160, ref.stopId)
        assertNull(ref.anomaly)
        // Another stop, the same line and text: the same part. Another line: another part.
        assertEquals(ref.key, display("R2198-131").key)
        assertEquals("wl:kurz:401:36fca34a0dc6", display("R2904-401", "Einkaufssamstag\nKein Betrieb").key)
        assertEquals("wl:kurz:403:36fca34a0dc6", display("R2904-403", "Einkaufssamstag\nKein Betrieb").key)
    }

    @Test
    fun displayCopyWithLineIdZeroKeepsTheZero() {
        val ref = display("R17-0", "Kein Halt\nbis 22:30 Uhr\nNo Stop\nuntil 10:30 PM")
        assertEquals("wl:kurz:0:92258d4d7bc1", ref.key)
        assertEquals(0, ref.lineId)
        assertEquals(17, ref.stopId)
    }

    @Test
    fun stopNoticeHasNoLine() {
        val ref = display("S4644", "Sperre Bahnsteig Richtung Floridsdorf")
        assertEquals("wl:kurz:S:a95db6fbcaec", ref.key)
        assertNull(ref.lineId)
        assertEquals(4644, ref.stopId)
    }

    @Test
    fun theTextHashIgnoresBlanksAtLineEnds() {
        assertEquals(display("R664-413", "Einkaufssamstag\nBetrieb ab Neubaugasse ").key, display("R665-413", "Einkaufssamstag\nBetrieb ab Neubaugasse").key)
    }

    @Test
    fun unknownDisplayNameShapeIsKeptWholeAndLogged() {
        val ref = display("X-17")
        assertEquals("wl:kurz:raw:X-17", ref.key)
        assertEquals("kurz_name_shape", ref.anomaly)
        assertEquals("kurz_name_shape", display("R17").anomaly)
        assertEquals("kurz_name_shape", display("S17-2").anomaly)
    }

    @Test
    fun liftsAndEscalatorsAreOnePartPerDevice() {
        val lift = PartKeys.of(rawItem(Wl.device("ftazS_1016592", "Volkstheater", "Störung bekannt."), RawCategory.LIFT))
        assertEquals(PartRef("wl:lift:ftazS_1016592", PartType.DEVICE, "DEVICE", kind = Kind.LIFT), lift)
        val escalator = PartKeys.of(rawItem(Wl.device("ftazS_610", "Hütteldorfer Straße", "Störung bekannt.", escalator = true), RawCategory.ESCALATOR))
        assertEquals(PartRef("wl:esc:ftazS_610", PartType.DEVICE, "DEVICE", kind = Kind.ESCALATOR), escalator)
    }

    @Test
    fun unknownCategoryIsShownRatherThanDropped() {
        val ref = PartKeys.of(rawItem(Wl.device("neu_1", "Irgendwo", ""), RawCategory.UNKNOWN))
        assertEquals("wl:other:neu_1", ref.key)
        assertEquals("unknown_category", ref.anomaly)
    }

    @Test
    fun railwayMessagesAreKeyedByTheirNumber() {
        fun him(hid: String) = PartKeys.of(rawItem(buildJsonObject { put("hid", hid) }, RawCategory.HIM, SourceId.OEBB, idField = "hid"))
        assertEquals(PartRef("oebb:him:9000001", PartType.HIM, "MESSAGE"), him("HIM_FREETEXT_9000001"))
        assertEquals("oebb:him:ANDERS_17", him("ANDERS_17").key)
    }
}
