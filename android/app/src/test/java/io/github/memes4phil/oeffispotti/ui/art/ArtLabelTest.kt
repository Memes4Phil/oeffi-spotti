package io.github.memes4phil.oeffispotti.ui.art

import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.ui.model.LineStyle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtLabelTest {
    private val artDir: File =
        listOf(File("src/main/assets/art"), File("app/src/main/assets/art")).first { it.isDirectory }

    private fun piece(name: String): ArtPiece = ArtPiece.parse(File(artDir, "$name.json").readText(Charsets.UTF_8))

    private fun allPieces(): List<ArtPiece> =
        artDir.listFiles()!!.filter { it.name.endsWith(".json") && it.name != "index.json" }.sortedBy { it.name }
            .map { ArtPiece.parse(it.readText(Charsets.UTF_8)) }

    private fun line(name: String, type: String? = null) = LineRef(null, name, type)

    private fun lines(vararg names: String) = ArtLabel.Lines(names.toList())

    private fun slotCells(p: ArtPiece, slot: LabelSlot = p.slot!!) = String(p.cells[slot.row], slot.col, slot.width)

    private fun slotKeys(p: ArtPiece, slot: LabelSlot = p.slot!!) = String(p.keyCells[slot.row], slot.col, slot.width)

    private fun inSlot(slot: LabelSlot, r: Int, c: Int) = r == slot.row && c in slot.col until slot.col + slot.width

    /** Outside the slot every cell and every drawn cell's key is as before. */
    private fun assertOnlySlotChanged(before: ArtPiece, after: ArtPiece) {
        val slot = before.slot!!
        assertEquals(before.rows, after.rows)
        assertEquals(before.cols, after.cols)
        for (r in 0 until before.rows) for (c in 0 until before.cols) {
            if (inSlot(slot, r, c)) continue
            assertEquals("cell $r,$c", before.cells[r][c], after.cells[r][c])
            if (before.cells[r][c] != ArtPiece.SPACE) assertEquals("key $r,$c", before.keyCells[r][c], after.keyCells[r][c])
        }
    }

    // ---------- substitution ----------

    @Test
    fun aFittingLineNameReplacesTheDrawnOne() {
        val bim = piece("blocks-bim")
        assertEquals(" 49 ", slotCells(bim))
        val on18 = ArtLabels.apply(bim, lines("18"))
        assertEquals(" 18 ", slotCells(on18))
        assertEquals(" nn ", slotKeys(on18))
        assertOnlySlotChanged(bim, on18)
        assertEquals("18", ArtLabels.text(bim, lines("18")))

        val linesBim = piece("lines-bim")
        assertEquals("71", slotCells(linesBim))
        val lines18 = ArtLabels.apply(linesBim, lines("18"))
        assertEquals("18", slotCells(lines18))
        assertOnlySlotChanged(linesBim, lines18)

        assertEquals(" U6 ", slotCells(ArtLabels.apply(piece("blocks-ubahn"), lines("U6"))))
        assertEquals("U6", slotCells(ArtLabels.apply(piece("lines-ubahn"), lines("U6"))))
        // Shorter names are centred with the left margin rounded down; a name as wide as the slot fills it.
        assertEquals("S45 ", slotCells(ArtLabels.apply(piece("blocks-sbahn"), lines("S45"))))
        assertEquals(" S7 ", slotCells(ArtLabels.apply(piece("blocks-sbahn"), lines("S7"))))
        assertEquals(" 5  ", slotCells(ArtLabels.apply(bim, lines("5"))))
        assertEquals("5 ", slotCells(ArtLabels.apply(linesBim, lines("5"))))
        assertEquals("1234", slotCells(ArtLabels.apply(bim, lines("1234"))))
        // The new name is drawn as glyphs in the slot's text colour, exactly where the old one was.
        val glyphs = ArtLabels.drawing(bim, lines("18")).commands.filterIsInstance<ArtCommand.Glyph>()
        assertEquals(listOf("1", "8"), glyphs.map { it.text })
        assertEquals(
            ArtRender.render(bim).commands.filterIsInstance<ArtCommand.Glyph>().map { Triple(it.cx, it.cy, it.argb) },
            glyphs.map { Triple(it.cx, it.cy, it.argb) },
        )
    }

    @Test
    fun aNameTooWideForTheSlotLeavesItBlank() {
        val linesBim = piece("lines-bim") // two cells inside the sign box
        val vrt = ArtLabels.apply(linesBim, lines("VRT"))
        assertNull(ArtLabels.text(linesBim, lines("VRT")))
        assertEquals("  ", slotCells(vrt))
        assertOnlySlotChanged(linesBim, vrt)

        val bim = piece("blocks-bim") // four cells
        val long = ArtLabels.apply(bim, lines("12345"))
        assertEquals("████", slotCells(long))
        assertEquals("bbbb", slotKeys(long))
        assertOnlySlotChanged(bim, long)
        // The blank is the body: the side of the tram reads as one unbroken red band and no glyph is left.
        assertEquals("█".repeat(23), String(long.cells[4], 30, 23))
        assertTrue(ArtLabels.drawing(bim, lines("12345")).commands.none { it is ArtCommand.Glyph })
        // Blocks U-Bahn and S-Bahn fill with their own body key.
        assertEquals("ssss", slotKeys(ArtLabels.apply(piece("blocks-ubahn"), lines("U12345"))))
        assertEquals("wwww", slotKeys(ArtLabels.apply(piece("blocks-sbahn"), lines("S12345"))))
        // Placeholders and empty names never show; no lines at all is blank as well.
        assertNull(ArtLabels.text(bim, lines("#777")))
        assertNull(ArtLabels.text(bim, lines("  ")))
        assertEquals("████", slotCells(ArtLabels.apply(bim, lines())))
        assertEquals("  ", slotCells(ArtLabels.apply(piece("lines-ubahn"), lines())))
    }

    @Test
    fun withoutAnIncidentTheDrawnLabelStays() {
        assertEquals(ArtLabel.Drawn, ArtLabels.of(ArtSubject.BIM, null))
        for (p in allPieces()) {
            assertSame(p, ArtLabels.apply(p, ArtLabel.Drawn))
            assertEquals("${p.style}-${p.piece}", ArtRender.render(p), ArtLabels.drawing(p, ArtLabel.Drawn))
            val slot = p.slot ?: continue
            assertEquals(slot.drawn, ArtLabels.text(p, ArtLabel.Drawn))
            // An incident on the drawn line gives the very same drawing, so one cached drawing serves both.
            assertEquals("${p.style}-${p.piece}", ArtRender.render(p), ArtLabels.drawing(p, lines(slot.drawn)))
        }
        // Pieces without a slot ignore any label.
        val logo = piece("lines-logo")
        assertNull(logo.slot)
        assertSame(logo, ArtLabels.apply(logo, lines("18")))
        assertNull(ArtLabels.text(logo, lines("18")))
    }

    @Test
    fun anIncidentWithSeveralLinesShowsTheFirstOfTheDrawnVehicleThatFits() {
        val mixed = listOf(line("13A"), line("18"), line("5"), line("U6"))
        assertEquals(lines("18", "5"), ArtLabels.of(ArtSubject.BIM, mixed))
        assertEquals(lines("U6"), ArtLabels.of(ArtSubject.UBAHN, mixed))
        val bim = piece("blocks-bim")
        assertEquals(" 18 ", slotCells(ArtLabels.apply(bim, ArtLabels.of(ArtSubject.BIM, mixed))))
        assertEquals("U6", slotCells(ArtLabels.apply(piece("lines-ubahn"), ArtLabels.of(ArtSubject.UBAHN, mixed))))
        // Two U-Bahn lines: the first one.
        assertEquals("U2", ArtLabels.text(piece("lines-ubahn"), ArtLabels.of(ArtSubject.UBAHN, listOf(line("U2"), line("U4")))))
        // The first that fits: a three-character tram name is too wide for the Lines tram, which shows the next line.
        val wide = ArtLabels.of(ArtSubject.BIM, listOf(line("100", "ptTram"), line("18")))
        assertEquals(lines("100", "18"), wide)
        assertEquals("18", ArtLabels.text(piece("lines-bim"), wide))
        assertEquals("100", ArtLabels.text(bim, wide))
        // The source's line type decides, as on the badges.
        assertEquals(lines("60"), ArtLabels.of(ArtSubject.BIM, listOf(line("60", "ptTram"), line("63", "ptBusCity"))))
        // Lines of another vehicle never show: an S-Bahn drawing for tram lines, or a tram for a bus, stays blank.
        assertEquals(lines(), ArtLabels.of(ArtSubject.SBAHN, listOf(line("18"), line("D"))))
        assertEquals("████", slotCells(ArtLabels.apply(piece("blocks-sbahn"), ArtLabels.of(ArtSubject.SBAHN, listOf(line("18"))))))
        assertNull(ArtLabels.text(bim, ArtLabels.of(ArtSubject.BIM, listOf(line("13A")))))
    }

    @Test
    fun aLabelLeavesEveryOtherCellsColourAsDrawn() {
        for (p in allPieces()) {
            val slot = p.slot ?: continue
            val base = ArtRender.cellColours(p)
            for (label in listOf(lines("18"), lines(), lines("S45"), lines("5"))) {
                val after = ArtRender.cellColours(ArtLabels.apply(p, label), gradientsOf = p)
                for (r in 0 until p.rows) for (c in 0 until p.cols) {
                    if (inSlot(slot, r, c)) continue
                    assertEquals("${p.style}-${p.piece} $label $r,$c", base[r][c], after[r][c])
                }
            }
        }
        // Without the drawn piece's boxes the blank Blocks S-Bahn would recolour its S sign (key u loses the label).
        val sbahn = piece("blocks-sbahn")
        val blank = ArtLabels.apply(sbahn, lines())
        assertTrue(ArtRender.cellColours(blank)[7][25] != ArtRender.cellColours(sbahn)[7][25])
        assertEquals(ArtRender.cellColours(sbahn)[7][25], ArtRender.cellColours(blank, gradientsOf = sbahn)[7][25])
    }

    // ---------- the packed slots ----------

    @Test
    fun everySlotMatchesItsDrawing() {
        val slots = allPieces().mapNotNull { p -> p.slot?.let { "${p.style}-${p.piece}" to it.drawn } }.toMap()
        assertEquals(
            mapOf(
                "blocks-allclear" to "D", "blocks-bim" to "49", "blocks-sbahn" to "S7", "blocks-ubahn" to "U1",
                "lines-allclear" to "71", "lines-bim" to "71", "lines-ubahn" to "U1",
            ),
            slots,
        )
        for (p in allPieces()) {
            val slot = p.slot ?: continue
            val name = "${p.style}-${p.piece}"
            assertTrue(name, slot.row in 0 until p.rows && slot.col >= 0 && slot.col + slot.width <= p.cols)
            assertTrue(name, ArtLabels.fits(slot, slot.drawn))
            val left = (slot.width - slot.drawn.length) / 2
            assertEquals(name, " ".repeat(left) + slot.drawn + " ".repeat(slot.width - left - slot.drawn.length), slotCells(p))
            assertEquals(name, slot.textKey.repeat(slot.drawn.length), slotKeys(p).substring(left, left + slot.drawn.length))
            assertTrue(name, slot.textKey in p.keys)
            assertEquals(name, 1, slot.blank.codePointCount(0, slot.blank.length))
            if (slot.blank != " ") assertTrue(name, slot.blankKey in p.keys)
        }
    }

    @Test
    fun packedFilesWithoutASlotStillParse() {
        val old = """{"style":"lines","piece":"bim","cols":2,"rows":1,"background":"#0b0f14","art":["71"],"mask":["ll"],""" +
            """"keys":{"l":{"from":"#ffffff","to":"#000000","dir":"h"}}}"""
        val p = ArtPiece.parse(old)
        assertNull(p.slot)
        assertSame(p, ArtLabels.apply(p, lines("18")))
        assertEquals(LabelSlot(4, 47, 4, "49", "n", "█", "b"), piece("blocks-bim").slot)
        // A slot outside the grid fails loudly rather than leaving the drawn (other) line's name in place.
        val bim = piece("blocks-bim")
        val broken = bim.copy(slot = bim.slot!!.copy(col = 55))
        assertTrue(runCatching { ArtLabels.apply(broken, lines("18")) }.exceptionOrNull() is IllegalArgumentException)
    }

    // ---------- no fixed line names in the art ----------

    private data class Run(val row: Int, val from: Int, val text: String)

    private fun isGlyph(cp: Int) = cp != ArtPiece.SPACE && cp !in ArtRender.BLOCKS && cp !in ArtRender.STROKES

    /** Runs of cells the renderer draws as glyphs, row by row. */
    private fun glyphRuns(p: ArtPiece): List<Run> {
        val out = ArrayList<Run>()
        for (r in 0 until p.rows) {
            val row = p.cells[r]
            var c = 0
            while (c < p.cols) {
                if (!isGlyph(row[c])) {
                    c++
                    continue
                }
                val from = c
                while (c < p.cols && isGlyph(row[c])) c++
                out += Run(r, from, String(row, from, c - from))
            }
        }
        return out
    }

    /** Text drawn into a vehicle that is not a line name: the S-Bahn sign and the Badner Bahn's destination. */
    private val fixedMarks = mapOf("sbahn" to setOf("S"), "badner" to setOf("BADEN"))

    /**
     * Drawn text that reads like a line name (a digit, or a capital letter outside the logo's wordmark) and is neither
     * the piece's slot nor a known mark. "(O)" is a wheel of the Lines style.
     */
    private fun undeclaredLineNames(p: ArtPiece): List<String> {
        val wordmark = p.piece == ArtSubject.LOGO.token
        val slot = p.slot
        return glyphRuns(p).filter { run ->
            val looksLikeName = run.text.any { it.isDigit() } || (!wordmark && run.text != "(O)" && run.text.any { it.isUpperCase() })
            val isSlot = slot != null && run.row == slot.row && run.from >= slot.col &&
                run.from + run.text.length <= slot.col + slot.width && run.text == slot.drawn
            looksLikeName && !isSlot && run.text !in fixedMarks[p.piece].orEmpty()
        }.map { "${p.style}-${p.piece} row ${it.row} col ${it.from}: \"${it.text}\"" }
    }

    @Test
    fun everyLineNameTheArtDrawsIsADeclaredSlot() {
        val pieces = allPieces()
        assertEquals(12, pieces.size)
        assertEquals("line names drawn outside a slot; declare each as its piece's slot", emptyList<String>(), pieces.flatMap { undeclaredLineNames(it) })
        // The check catches a fixed number: the tram without its slot, and a number added anywhere else.
        val bim = piece("blocks-bim")
        assertEquals(listOf("blocks-bim row 4 col 48: \"49\""), undeclaredLineNames(bim.copy(slot = null)))
        val extra = bim.copy(art = bim.art.mapIndexed { r, row -> if (r == 1) "13" + row.substring(2) else row })
        assertEquals(listOf("blocks-bim row 1 col 0: \"13\""), undeclaredLineNames(extra))
        val lettered = piece("lines-sbahn").let { p -> p.copy(art = p.art.mapIndexed { r, row -> if (r == 1) "S45" + row.substring(3) else row }) }
        assertEquals(listOf("lines-sbahn row 1 col 0: \"S45\""), undeclaredLineNames(lettered))
    }

    // ---------- which vehicle ----------

    @Test
    fun lineKindsMapToTheVehicleOfTheDetailScreen() {
        val samples = listOf(
            line("U2") to ArtSubject.UBAHN,
            line("U6", "ptMetro") to ArtSubject.UBAHN,
            line("31", "ptTram") to ArtSubject.BIM,
            line("18") to ArtSubject.BIM,
            line("D") to ArtSubject.BIM,
            line("O") to ArtSubject.BIM,
            line("S45") to ArtSubject.SBAHN,
            line("WLB") to ArtSubject.BADNER,
            line("13A") to null,
            line("N25") to null,
            line("VRT") to null,
            line("#777") to null,
        )
        for ((l, want) in samples) {
            assertEquals(l.name, want, ArtLabels.subjectOf(LineStyle.kind(l)))
            // The same vehicle the detail screen picks for an incident on this one line.
            assertEquals(l.name, want ?: ArtSubject.LOGO, LineStyle.vehicle(Operator.WL, Kind.LINE, listOf(l)))
        }
    }
}
