package io.github.memes4phil.oeffispotti.ui.art

import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtRenderTest {
    private val artDir: File =
        listOf(File("src/main/assets/art"), File("app/src/main/assets/art")).first { it.isDirectory }

    private fun piece(file: String): ArtPiece = ArtPiece.parse(File(artDir, file).readText(Charsets.UTF_8))

    private fun hex(argb: Int) = "#%06x".format(argb and 0xFFFFFF)

    // ---------- the packed assets ----------

    @Test
    fun indexListsTwelvePiecesThatParse() {
        val index = ArtIndexEntry.parseIndex(File(artDir, "index.json").readText(Charsets.UTF_8))
        assertEquals(12, index.size)
        assertEquals(ArtStyle.entries.map { it.token }.toSet(), index.map { it.style }.toSet())
        assertEquals(ArtSubject.entries.map { it.token }.toSet(), index.map { it.piece }.toSet())
        for (entry in index) {
            val p = piece(entry.file)
            assertEquals(entry.file, ArtChoice(ArtSubject.entries.first { it.token == entry.piece }, ArtStyle.entries.first { it.token == entry.style }).file)
            assertEquals(entry.cols, p.cols)
            assertEquals(entry.rows, p.rows)
            assertEquals(p.rows, p.cells.size)
            for (row in p.cells) assertEquals(p.cols, row.size)
        }
    }

    // ---------- colours ----------

    /** Expected values come from the reference rule of `.local/design/ascii/render.mjs`, run on the packed files. */
    @Test
    fun cellColoursFollowTheReferenceGradients() {
        val logo = ArtRender.cellColours(piece("lines-logo.json"))
        val expectLogo = mapOf(
            (1 to 1) to "#e3000f", // ╔, key a (h), left end of its box
            (1 to 4) to "#e81817",
            (1 to 24) to "#38c6ff", // key b (h)
            (1 to 52) to "#8981ff",
            (3 to 20) to "#a9bccf", // key h, single-column box: t = 0
            (7 to 9) to "#c9d6e3", // glyph S, key t
            (7 to 45) to "#8fa8ff",
            (6 to 1) to "#6f8296", // key r
            (6 to 54) to "#b8c7d6",
            (0 to 1) to "#e3000f",
            (1 to 34) to "#3dff9a", // key o, diagonal: (th + tv) / 2
            (2 to 36) to "#6affb2",
            (3 to 35) to "#6affb2",
            (4 to 35) to "#7affba",
            (5 to 38) to "#b6ffd9",
        )
        for ((rc, want) in expectLogo) assertEquals("lines-logo $rc", want, hex(logo[rc.first][rc.second]))

        val bim = ArtRender.cellColours(piece("blocks-bim.json"))
        val expectBim = mapOf(
            (5 to 3) to "#ffcf6b", // key i, vertical
            (5 to 10) to "#9ad4f0", // key d, vertical
            (4 to 48) to "#ffe066",
            (0 to 0) to "#8494a6",
            (0 to 55) to "#d4dce6",
            (10 to 5) to "#5b6b7e",
            (7 to 53) to "#fff3b0",
        )
        for ((rc, want) in expectBim) assertEquals("blocks-bim $rc", want, hex(bim[rc.first][rc.second]))

        val lines = ArtRender.cellColours(piece("lines-bim.json"))
        val expectLines = mapOf((5 to 45) to "#ffd84d", (6 to 46) to "#ffe274", (7 to 45) to "#ffec9b", (8 to 53) to "#fff6c2")
        for ((rc, want) in expectLines) assertEquals("lines-bim $rc", want, hex(lines[rc.first][rc.second]))

        // Empty cells have no colour; drawn cells are opaque.
        assertEquals(0, logo[2][35])
        assertEquals(0xFF, (logo[1][1] ushr 24) and 0xFF)
    }

    @Test
    fun mixRoundsHalfUpLikeTheReference() {
        assertEquals(0x010101, ArtRender.mix(0x000000, 0x020202, 0.5))
        assertEquals(0x000000, ArtRender.mix(0x000000, 0xFFFFFF, 0.0))
        assertEquals(0xFFFFFF, ArtRender.mix(0x000000, 0xFFFFFF, 1.0))
        assertEquals(0x808080, ArtRender.mix(0x000000, 0xFFFFFF, 0.5)) // 127.5 rounds up
    }

    // ---------- blocks ----------

    @Test
    fun blockCharactersAreRectanglesOfTheCell() {
        val c = 3f
        val y = 8f // row 4: y = 2 * row
        fun box(cp: Int) = ArtRender.cellCommands(cp, c, y, 0xFF123456.toInt()).single() as ArtCommand.Box
        fun check(cp: Int, x: Float, top: Float, w: Float, h: Float, alpha: Int) {
            val b = box(cp)
            assertEquals("x of ${cp.toString(16)}", c + x, b.x, 1e-6f)
            assertEquals("y of ${cp.toString(16)}", y + top, b.y, 1e-6f)
            assertEquals("w of ${cp.toString(16)}", w, b.w, 1e-6f)
            assertEquals("h of ${cp.toString(16)}", h, b.h, 1e-6f)
            assertEquals("alpha of ${cp.toString(16)}", alpha, (b.argb ushr 24) and 0xFF)
            assertEquals(0x123456, b.argb and 0xFFFFFF)
        }
        check(0x2588, 0f, 0f, 1f, 2f, 255) // █ full
        check(0x2580, 0f, 0f, 1f, 1f, 255) // ▀ upper half
        check(0x2584, 0f, 1f, 1f, 1f, 255) // ▄ lower half
        check(0x258C, 0f, 0f, 0.5f, 2f, 255) // ▌ left half
        check(0x2590, 0.5f, 0f, 0.5f, 2f, 255) // ▐ right half
        check(0x2591, 0f, 0f, 1f, 2f, 64) // ░ 25 %
        check(0x2592, 0f, 0f, 1f, 2f, 128) // ▒ 50 %
        check(0x2593, 0f, 0f, 1f, 2f, 191) // ▓ 75 %
    }

    @Test
    fun otherCharactersAreCentredGlyphs() {
        val g = ArtRender.cellCommands('7'.code, 10f, 12f, 0xFFFFFFFF.toInt()).single() as ArtCommand.Glyph
        assertEquals("7", g.text)
        assertEquals(10.5f, g.cx, 1e-6f)
        assertEquals(13f, g.cy, 1e-6f)
    }

    // ---------- box-drawing strokes ----------

    private val the38 = listOf(
        0x2500, 0x2501, 0x2502, 0x2504, 0x250A, 0x250C, 0x2510, 0x2514, 0x2518, 0x251C, 0x2524, 0x252C, 0x2534,
        0x253C, 0x254E, 0x2550, 0x2551, 0x2554, 0x2557, 0x255A, 0x255D, 0x255E, 0x2560, 0x2561, 0x2564, 0x2566,
        0x2569, 0x256A, 0x256D, 0x256E, 0x256F, 0x2570, 0x2571, 0x2572, 0x2574, 0x2576, 0x2577, 0x257B,
    )

    @Test
    fun strokeTableCoversTheThirtyEightCodePoints() {
        assertEquals(38, the38.toSet().size)
        assertEquals(the38.toSet(), ArtRender.STROKES.keys)
        for (cp in the38) assertTrue("no strokes for ${cp.toString(16)}", ArtRender.STROKES.getValue(cp).isNotEmpty())
    }

    @Test
    fun everyBoxAndBlockCharacterInTheAssetsIsDrawnAsShapes() {
        val used = HashSet<Int>()
        for (file in artDir.listFiles()!!.filter { it.name.endsWith(".json") && it.name != "index.json" }) {
            val p = piece(file.name)
            for (row in p.cells) for (cp in row) used += cp
        }
        val box = used.filter { it in 0x2500..0x257F }.toSet()
        val blocks = used.filter { it in 0x2580..0x259F }.toSet()
        assertEquals("box-drawing code points in the assets", the38.toSet(), box)
        assertTrue("blocks without a rectangle: $blocks", ArtRender.BLOCKS.keys.containsAll(blocks))
        // Nothing else from those ranges ever falls through to a glyph.
        for (cp in box + blocks) assertTrue(ArtRender.cellCommands(cp, 0f, 0f, 0).none { it is ArtCommand.Glyph })
    }

    /** One stroke end on a cell edge: the side, where along the side its centre is, and its width. */
    private data class Port(val side: Char, val at: Float, val width: Float)

    /** The ports of one character drawn at the origin, from its commands alone. */
    private fun ports(cp: Int): Set<Port> {
        val out = HashSet<Port>()
        fun near(a: Float, b: Float) = abs(a - b) < 1e-4f
        fun r(v: Float) = Math.round(v * 1000f) / 1000f
        for (cmd in ArtRender.cellCommands(cp, 0f, 0f, 0)) {
            when (cmd) {
                is ArtCommand.Box -> {
                    if (near(cmd.x, 0f)) out += Port('L', r(cmd.y + cmd.h / 2), r(cmd.h))
                    if (near(cmd.x + cmd.w, 1f)) out += Port('R', r(cmd.y + cmd.h / 2), r(cmd.h))
                    if (near(cmd.y, 0f)) out += Port('U', r(cmd.x + cmd.w / 2), r(cmd.w))
                    if (near(cmd.y + cmd.h, 2f)) out += Port('D', r(cmd.x + cmd.w / 2), r(cmd.w))
                }
                is ArtCommand.Arc -> for (deg in listOf(cmd.startDeg, cmd.startDeg + cmd.sweepDeg)) {
                    val a = Math.toRadians(deg.toDouble())
                    val x = cmd.cx + cmd.radius * cos(a).toFloat()
                    val y = cmd.cy + cmd.radius * sin(a).toFloat()
                    if (near(x, 0f)) out += Port('L', r(y), r(cmd.width))
                    if (near(x, 1f)) out += Port('R', r(y), r(cmd.width))
                    if (near(y, 0f)) out += Port('U', r(x), r(cmd.width))
                    if (near(y, 2f)) out += Port('D', r(x), r(cmd.width))
                }
                is ArtCommand.Line -> for ((x, y) in listOf(cmd.x0 to cmd.y0, cmd.x1 to cmd.y1)) out += Port('C', r(x * 10 + y), r(cmd.width))
                is ArtCommand.Glyph -> Unit
            }
        }
        return out
    }

    @Test
    fun strokesMeetExactlyAtCellEdges() {
        val l = ArtRender.LIGHT
        val h = ArtRender.HEAVY
        val d = ArtRender.DOUBLE
        val g = ArtRender.GAP
        fun r(v: Float) = Math.round(v * 1000f) / 1000f
        // Horizontal sides (L, R) carry ports at heights; vertical sides (U, D) at x positions. The centre line
        // is y = 1 and x = 0.5; a double line is two thin strokes GAP either side of it.
        fun light(side: Char) = setOf(Port(side, if (side == 'L' || side == 'R') 1f else 0.5f, r(l)))
        fun heavy(side: Char) = setOf(Port(side, if (side == 'L' || side == 'R') 1f else 0.5f, r(h)))
        fun double(side: Char): Set<Port> {
            val c = if (side == 'L' || side == 'R') 1f else 0.5f
            return setOf(Port(side, r(c - g), r(d)), Port(side, r(c + g), r(d)))
        }
        fun corners(vararg xy: Pair<Float, Float>) = xy.map { (x, y) -> Port('C', r(x * 10 + y), r(l)) }.toSet()
        val expected = mapOf(
            0x2500 to light('L') + light('R'), // ─
            0x2501 to heavy('L') + heavy('R'), // ━
            0x2502 to light('U') + light('D'), // │
            0x2504 to emptySet(), // ┄ dashes stop short of the edges
            0x250A to emptySet(), // ┊
            0x250C to light('R') + light('D'), // ┌
            0x2510 to light('L') + light('D'), // ┐
            0x2514 to light('R') + light('U'), // └
            0x2518 to light('L') + light('U'), // ┘
            0x251C to light('U') + light('D') + light('R'), // ├
            0x2524 to light('U') + light('D') + light('L'), // ┤
            0x252C to light('L') + light('R') + light('D'), // ┬
            0x2534 to light('L') + light('R') + light('U'), // ┴
            0x253C to light('L') + light('R') + light('U') + light('D'), // ┼
            0x254E to emptySet(), // ╎
            0x2550 to double('L') + double('R'), // ═
            0x2551 to double('U') + double('D'), // ║
            0x2554 to double('R') + double('D'), // ╔
            0x2557 to double('L') + double('D'), // ╗
            0x255A to double('R') + double('U'), // ╚
            0x255D to double('L') + double('U'), // ╝
            0x255E to light('U') + light('D') + double('R'), // ╞
            0x2560 to double('U') + double('D') + double('R'), // ╠
            0x2561 to light('U') + light('D') + double('L'), // ╡
            0x2564 to double('L') + double('R') + light('D'), // ╤
            0x2566 to double('L') + double('R') + double('D'), // ╦
            0x2569 to double('L') + double('R') + double('U'), // ╩
            0x256A to double('L') + double('R') + light('U') + light('D'), // ╪
            0x256D to light('R') + light('D'), // ╭
            0x256E to light('L') + light('D'), // ╮
            0x256F to light('L') + light('U'), // ╯
            0x2570 to light('R') + light('U'), // ╰
            0x2571 to corners(1f to 0f, 0f to 2f), // ╱
            0x2572 to corners(0f to 0f, 1f to 2f), // ╲
            0x2574 to light('L'), // ╴
            0x2576 to light('R'), // ╶
            0x2577 to light('D'), // ╷
            0x257B to heavy('D'), // ╻
        )
        assertEquals(the38.toSet(), expected.keys)
        for ((cp, want) in expected) assertEquals("ports of ${cp.toString(16)}", want, ports(cp))
    }

    @Test
    fun dashedLinesStayOnTheCentreLine() {
        for (cp in listOf(0x2504, 0x250A, 0x254E)) {
            val bars = ArtRender.cellCommands(cp, 0f, 0f, 0).map { it as ArtCommand.Box }
            assertEquals(mapOf(0x2504 to 3, 0x250A to 4, 0x254E to 2).getValue(cp), bars.size)
            for (b in bars) {
                if (cp == 0x2504) assertEquals(1f, b.y + b.h / 2, 1e-5f) else assertEquals(0.5f, b.x + b.w / 2, 1e-5f)
            }
        }
    }

    // ---------- whole pieces ----------

    @Test
    fun renderIsPureAndCoversEveryDrawnCell() {
        for (file in artDir.listFiles()!!.filter { it.name.endsWith(".json") && it.name != "index.json" }) {
            val p = piece(file.name)
            val a = ArtRender.render(p)
            val b = ArtRender.render(piece(file.name))
            assertEquals(file.name, a, b)
            assertEquals(0xFF0B0F14.toInt(), a.background)
            val drawn = p.cells.sumOf { row -> row.count { it != ArtPiece.SPACE } }
            val glyphs = p.cells.sumOf { row -> row.count { it != ArtPiece.SPACE && it !in ArtRender.STROKES && it !in ArtRender.BLOCKS } }
            assertTrue(file.name, a.commands.size >= drawn)
            assertEquals(file.name, glyphs, a.commands.count { it is ArtCommand.Glyph })
            // Every command lies inside the grid.
            for (cmd in a.commands) {
                if (cmd is ArtCommand.Box) {
                    assertTrue(cmd.x >= -1e-5f && cmd.x + cmd.w <= p.cols + 1e-5f)
                    assertTrue(cmd.y >= -1e-5f && cmd.y + cmd.h <= 2 * p.rows + 1e-5f)
                }
            }
        }
    }

    // ---------- choice ----------

    @Test
    fun pickerFollowsTheSettingAndNeverRepeatsOnTap() {
        val random = Random(7)
        repeat(50) {
            val blocks = ArtPicker.pick(ArtPicker.HEADER, ArtStyleSetting.BLOCKS, random)
            assertEquals(ArtStyle.BLOCKS, blocks.style)
            assertTrue(blocks.subject in ArtPicker.HEADER)
            val lines = ArtPicker.pick(ArtPicker.HEADER, ArtStyleSetting.LINES, random)
            assertEquals(ArtStyle.LINES, lines.style)
            val any = ArtPicker.pick(ArtPicker.HEADER, ArtStyleSetting.RANDOM, random)
            assertNotEquals(any, ArtPicker.pick(ArtPicker.HEADER, ArtStyleSetting.RANDOM, random, avoid = any))
        }
        assertTrue(ArtSubject.ALL_CLEAR !in ArtPicker.HEADER)
        // Random mixes both styles.
        val styles = (1..40).map { ArtPicker.style(ArtStyleSetting.RANDOM, random) }.toSet()
        assertEquals(ArtStyle.entries.toSet(), styles)
        // With a single option the same piece comes back rather than nothing.
        val only = ArtChoice(ArtSubject.LOGO, ArtStyle.LINES)
        assertEquals(only, ArtPicker.pick(listOf(ArtSubject.LOGO), ArtStyleSetting.LINES, random, avoid = only))
    }
}
