package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.ui.art.ArtSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineStyleTest {
    private fun line(name: String, type: String? = null) = LineRef(null, name, type)

    @Test
    fun linesAreClassifiedByTypeThenName() {
        assertEquals(LineKind.METRO, LineStyle.kind(line("U2")))
        assertEquals(LineKind.METRO, LineStyle.kind(line("U6", "ptMetro")))
        assertEquals(LineKind.TRAM, LineStyle.kind(line("31", "ptTram")))
        assertEquals(LineKind.TRAM, LineStyle.kind(line("71")))
        assertEquals(LineKind.TRAM, LineStyle.kind(line("O")))
        assertEquals(LineKind.BUS, LineStyle.kind(line("13A")))
        assertEquals(LineKind.BUS, LineStyle.kind(line("95A", "ptBusCity")))
        assertEquals(LineKind.NIGHT, LineStyle.kind(line("N25")))
        assertEquals(LineKind.SBAHN, LineStyle.kind(line("S45")))
        assertEquals(LineKind.BADNER, LineStyle.kind(line("WLB")))
        assertEquals(LineKind.OTHER, LineStyle.kind(line("VAL")))
    }

    @Test
    fun everyBadgeLabelKeepsAContrastOfAtLeastFourAndAHalf() {
        val lines = listOf("U1", "U2", "U3", "U4", "U5", "U6", "U9", "1", "O", "13A", "N25", "S45", "WLB", "VAL").map { line(it) }
        for (l in lines) {
            val c = LineStyle.colors(l)
            assertTrue("${l.name}: ${LineStyle.contrast(c.background, c.label)}", LineStyle.contrast(c.background, c.label) >= LineStyle.MIN_CONTRAST)
        }
        for (op in Operator.entries) {
            val c = LineStyle.operatorColors(op)
            assertTrue(op.name, LineStyle.contrast(c.background, c.label) >= LineStyle.MIN_CONTRAST)
        }
        // The real line colours stay where they allow a readable label.
        assertEquals(0xE3000F, LineStyle.colors(line("U1")).background)
        assertEquals(0xFFFFFF, LineStyle.colors(line("U1")).label)
        assertEquals(0xEF7C00, LineStyle.colors(line("U3")).background)
        assertEquals(0x9C6A38, LineStyle.colors(line("U6")).background)
        // Trams: red on white.
        assertEquals(0xFFFFFF, LineStyle.colors(line("31")).background)
        assertEquals(0xE3000F, LineStyle.colors(line("31")).label)
        // U2's purple takes white only after a slight darkening.
        val u2 = LineStyle.colors(line("U2"))
        assertEquals(0xFFFFFF, u2.label)
        assertTrue(LineStyle.luminance(u2.background) < LineStyle.luminance(0xA05EB5))
    }

    @Test
    fun contrastFollowsWcag() {
        assertEquals(21.0, LineStyle.contrast(0x000000, 0xFFFFFF), 1e-9)
        assertEquals(1.0, LineStyle.contrast(0x777777, 0x777777), 1e-9)
    }

    @Test
    fun theVehicleThatFitsAnIncident() {
        assertEquals(ArtSubject.BIM, LineStyle.vehicle(Operator.WL, Kind.LINE, listOf(line("31", "ptTram"))))
        assertEquals(ArtSubject.UBAHN, LineStyle.vehicle(Operator.WL, Kind.LINE, listOf(line("U2"))))
        assertEquals(ArtSubject.UBAHN, LineStyle.vehicle(Operator.WL, Kind.LIFT, listOf(line("U3"))))
        assertEquals(ArtSubject.SBAHN, LineStyle.vehicle(Operator.OEBB, Kind.RAIL, emptyList()))
        assertEquals(ArtSubject.SBAHN, LineStyle.vehicle(Operator.WL, Kind.LINE, listOf(line("S45"))))
        assertEquals(ArtSubject.BADNER, LineStyle.vehicle(Operator.WL, Kind.LINE, listOf(line("WLB"))))
        assertEquals(ArtSubject.LOGO, LineStyle.vehicle(Operator.WL, Kind.LINE, listOf(line("13A"))))
        assertEquals(ArtSubject.LOGO, LineStyle.vehicle(Operator.WL, Kind.STOP, emptyList()))
        assertEquals(ArtSubject.LOGO, LineStyle.vehicle(Operator.OEBB, Kind.LIFT, emptyList()))
    }
}
