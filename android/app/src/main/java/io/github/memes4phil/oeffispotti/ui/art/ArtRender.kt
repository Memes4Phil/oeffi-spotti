package io.github.memes4phil.oeffispotti.ui.art

import kotlin.math.roundToLong

/*
 * Text art as shapes on a cell grid, independent of any font. The unit of every coordinate is one cell
 * width; a cell is 1 wide and 2 tall, so cell (row r, column c) covers x in [c, c + 1] and y in [2r, 2r + 2].
 * Block characters become rectangles, box-drawing characters become strokes from the cell centre to the
 * edges, every other character is one glyph centred in its cell. Colours are ARGB integers.
 */

/** One thing to draw. */
sealed interface ArtCommand {
    val argb: Int

    /** A filled rectangle; the alpha of [argb] carries the shade of U+2591 to U+2593. */
    data class Box(val x: Float, val y: Float, val w: Float, val h: Float, override val argb: Int) : ArtCommand

    /** A straight stroke with flat ends. */
    data class Line(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val width: Float, override val argb: Int) : ArtCommand

    /** A circular arc with flat ends. Angles in degrees, 0 = towards +x, positive = clockwise (y grows downwards). */
    data class Arc(
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val startDeg: Float,
        val sweepDeg: Float,
        val width: Float,
        override val argb: Int,
    ) : ArtCommand

    /** One character, centred on ([cx], [cy]), drawn with the monospace typeface at [ArtRender.GLYPH_SIZE] cell widths. */
    data class Glyph(val cx: Float, val cy: Float, val text: String, override val argb: Int) : ArtCommand
}

/** Everything needed to draw one piece. */
data class ArtDrawing(val cols: Int, val rows: Int, val background: Int, val commands: List<ArtCommand>)

/** A stroke of a box-drawing character in cell-local coordinates (x in [0, 1], y in [0, 2]). */
sealed interface Stroke {
    /** Axis-aligned filled bar. */
    data class Bar(val x0: Float, val y0: Float, val x1: Float, val y1: Float) : Stroke

    data class Diagonal(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val width: Float) : Stroke

    data class Curve(val cx: Float, val cy: Float, val radius: Float, val startDeg: Float, val sweepDeg: Float, val width: Float) : Stroke
}

/** The pure function from a packed piece to draw commands, and the tables behind it. */
object ArtRender {
    /** Stroke widths in cell widths. */
    const val LIGHT = 0.16f
    const val HEAVY = 0.30f
    const val DOUBLE = 0.11f

    /** Distance of each line of a double stroke from the centre line. */
    const val GAP = 0.21f

    /** Glyph size in cell widths: a monospace glyph about 0.6 em wide fills the cell width. */
    const val GLYPH_SIZE = 1.6f

    /** Colour of a drawn cell whose key has no gradient (never in the packed assets). */
    const val FALLBACK_RGB = 0x9AA7B4

    private const val CX = 0.5f
    private const val CY = 1f

    /** U+2588 full, U+2580 upper half, U+2584 lower half, U+258C left half, U+2590 right half; shades U+2591 to U+2593. */
    val BLOCKS: Map<Int, Pair<FloatArray, Float>> = mapOf(
        0x2588 to (floatArrayOf(0f, 0f, 1f, 2f) to 1f),
        0x2580 to (floatArrayOf(0f, 0f, 1f, 1f) to 1f),
        0x2584 to (floatArrayOf(0f, 1f, 1f, 1f) to 1f),
        0x258C to (floatArrayOf(0f, 0f, 0.5f, 2f) to 1f),
        0x2590 to (floatArrayOf(0.5f, 0f, 0.5f, 2f) to 1f),
        0x2591 to (floatArrayOf(0f, 0f, 1f, 2f) to 0.25f),
        0x2592 to (floatArrayOf(0f, 0f, 1f, 2f) to 0.5f),
        0x2593 to (floatArrayOf(0f, 0f, 1f, 2f) to 0.75f),
    )

    /** The 38 box-drawing code points the art uses, with their strokes. */
    val STROKES: Map<Int, List<Stroke>> = buildStrokes()

    /**
     * Draw commands of [piece]. The gradient boxes come from [gradientsOf] (the piece before its label slot was
     * filled, see [ArtLabels]), so that a different label leaves every other cell's colour as it was.
     */
    fun render(piece: ArtPiece, gradientsOf: ArtPiece = piece): ArtDrawing {
        val colours = cellColours(piece, gradientsOf)
        val out = ArrayList<ArtCommand>(piece.cols * piece.rows)
        for (r in 0 until piece.rows) {
            val row = piece.cells[r]
            for (c in 0 until piece.cols) {
                val cp = row[c]
                if (cp == ArtPiece.SPACE) continue
                cellCommands(cp, c.toFloat(), 2f * r, colours[r][c], out)
            }
        }
        return ArtDrawing(piece.cols, piece.rows, parseRgb(piece.background) or OPAQUE, out)
    }

    /** The commands of one character placed with its top-left corner at ([x], [y]). */
    fun cellCommands(cp: Int, x: Float, y: Float, argb: Int, out: MutableList<ArtCommand> = ArrayList()): MutableList<ArtCommand> {
        val block = BLOCKS[cp]
        val strokes = STROKES[cp]
        when {
            block != null -> {
                val (rect, alpha) = block
                val a = (alpha * 255f).roundToLong().toInt().coerceIn(0, 255)
                out += ArtCommand.Box(x + rect[0], y + rect[1], rect[2], rect[3], (argb and 0xFFFFFF) or (a shl 24))
            }
            strokes != null -> for (s in strokes) {
                out += when (s) {
                    is Stroke.Bar -> ArtCommand.Box(x + s.x0, y + s.y0, s.x1 - s.x0, s.y1 - s.y0, argb)
                    is Stroke.Diagonal -> ArtCommand.Line(x + s.x0, y + s.y0, x + s.x1, y + s.y1, s.width, argb)
                    is Stroke.Curve -> ArtCommand.Arc(x + s.cx, y + s.cy, s.radius, s.startDeg, s.sweepDeg, s.width, argb)
                }
            }
            else -> out += ArtCommand.Glyph(x + CX, y + CY, String(Character.toChars(cp)), argb)
        }
        return out
    }

    /**
     * The colour of every drawn cell (0 for an empty one). A key's gradient spans the bounding box of all drawn
     * cells with that key: `t` runs 0..1 across its columns (`h`), its rows (`v`) or the mean of both (`d`), and
     * each sRGB channel is the rounded linear mix of `from` and `to`. The boxes are taken from [gradientsOf] (a key it
     * does not draw: from [piece]); `t` is clamped to 0..1 for a cell outside its key's box.
     */
    fun cellColours(piece: ArtPiece, gradientsOf: ArtPiece = piece): Array<IntArray> {
        val boxes = boxes(gradientsOf)
        if (gradientsOf !== piece) for ((k, b) in boxes(piece)) boxes.putIfAbsent(k, b)
        val gradients = HashMap<Int, Gradient?>()
        return Array(piece.rows) { r ->
            IntArray(piece.cols) { c ->
                if (piece.cells[r][c] == ArtPiece.SPACE) return@IntArray 0
                val k = piece.keyCells[r][c]
                val g = gradients.getOrPut(k) { piece.keys[String(Character.toChars(k))] }
                    ?: return@IntArray FALLBACK_RGB or OPAQUE
                val b = boxes.getValue(k)
                val th = if (b[3] > b[2]) ((c - b[2]).toDouble() / (b[3] - b[2])).coerceIn(0.0, 1.0) else 0.0
                val tv = if (b[1] > b[0]) ((r - b[0]).toDouble() / (b[1] - b[0])).coerceIn(0.0, 1.0) else 0.0
                val t = when (g.dir) {
                    "v" -> tv
                    "d" -> (th + tv) / 2
                    else -> th
                }
                mix(parseRgb(g.from), parseRgb(g.to), t) or OPAQUE
            }
        }
    }

    /** Bounding box (r0, r1, c0, c1) of the drawn cells of each palette key. */
    private fun boxes(piece: ArtPiece): HashMap<Int, IntArray> {
        val boxes = HashMap<Int, IntArray>()
        for (r in 0 until piece.rows) for (c in 0 until piece.cols) {
            if (piece.cells[r][c] == ArtPiece.SPACE) continue
            val k = piece.keyCells[r][c]
            val b = boxes.getOrPut(k) { intArrayOf(r, r, c, c) }
            b[0] = minOf(b[0], r); b[1] = maxOf(b[1], r); b[2] = minOf(b[2], c); b[3] = maxOf(b[3], c)
        }
        return boxes
    }

    /** Linear mix of two RGB colours, each channel rounded half up (as JavaScript's Math.round). */
    fun mix(from: Int, to: Int, t: Double): Int {
        var out = 0
        for (shift in intArrayOf(16, 8, 0)) {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            val v = Math.round(a + (b - a) * t).toInt().coerceIn(0, 255)
            out = out or (v shl shift)
        }
        return out
    }

    /** `#rrggbb` to 0xRRGGBB. */
    fun parseRgb(hex: String): Int = hex.removePrefix("#").take(6).toInt(16)

    private const val OPAQUE = 0xFF shl 24

    // ---------- the stroke table ----------

    private fun h(x0: Float, x1: Float, y: Float, w: Float) = Stroke.Bar(x0, y - w / 2, x1, y + w / 2)

    private fun v(x: Float, y0: Float, y1: Float, w: Float) = Stroke.Bar(x - w / 2, y0, x + w / 2, y1)

    // Arms from the centre to one edge; they reach half a width past the centre so that corners are filled.
    private fun left(w: Float = LIGHT) = h(0f, CX + w / 2, CY, w)
    private fun right(w: Float = LIGHT) = h(CX - w / 2, 1f, CY, w)
    private fun up(w: Float = LIGHT) = v(CX, 0f, CY + w / 2, w)
    private fun down(w: Float = LIGHT) = v(CX, CY - w / 2, 2f, w)

    private fun dashesH(n: Int): List<Stroke> {
        val seg = 1f / n
        val dash = seg * 0.55f
        return List(n) { i -> h(i * seg + (seg - dash) / 2, i * seg + (seg + dash) / 2, CY, LIGHT) }
    }

    private fun dashesV(n: Int): List<Stroke> {
        val seg = 2f / n
        val dash = seg * 0.56f
        return List(n) { i -> v(CX, i * seg + (seg - dash) / 2, i * seg + (seg + dash) / 2, LIGHT) }
    }

    private fun buildStrokes(): Map<Int, List<Stroke>> {
        val d = DOUBLE / 2
        val top = CY - GAP
        val bottom = CY + GAP
        val l = CX - GAP
        val r = CX + GAP
        val t = LinkedHashMap<Int, List<Stroke>>()
        // Light and heavy lines.
        t[0x2500] = listOf(left(), right()) // ─
        t[0x2501] = listOf(left(HEAVY), right(HEAVY)) // ━
        t[0x2502] = listOf(up(), down()) // │
        t[0x2504] = dashesH(3) // ┄
        t[0x250A] = dashesV(4) // ┊
        t[0x250C] = listOf(right(), down()) // ┌
        t[0x2510] = listOf(left(), down()) // ┐
        t[0x2514] = listOf(right(), up()) // └
        t[0x2518] = listOf(left(), up()) // ┘
        t[0x251C] = listOf(up(), down(), right()) // ├
        t[0x2524] = listOf(up(), down(), left()) // ┤
        t[0x252C] = listOf(left(), right(), down()) // ┬
        t[0x2534] = listOf(left(), right(), up()) // ┴
        t[0x253C] = listOf(left(), right(), up(), down()) // ┼
        t[0x254E] = dashesV(2) // ╎
        // Double lines: two thin strokes GAP either side of the centre line; corners join outer to outer.
        t[0x2550] = listOf(h(0f, 1f, top, DOUBLE), h(0f, 1f, bottom, DOUBLE)) // ═
        t[0x2551] = listOf(v(l, 0f, 2f, DOUBLE), v(r, 0f, 2f, DOUBLE)) // ║
        t[0x2554] = listOf( // ╔
            h(l - d, 1f, top, DOUBLE), v(l, top - d, 2f, DOUBLE),
            h(r - d, 1f, bottom, DOUBLE), v(r, bottom - d, 2f, DOUBLE),
        )
        t[0x2557] = listOf( // ╗
            h(0f, r + d, top, DOUBLE), v(r, top - d, 2f, DOUBLE),
            h(0f, l + d, bottom, DOUBLE), v(l, bottom - d, 2f, DOUBLE),
        )
        t[0x255A] = listOf( // ╚
            h(l - d, 1f, bottom, DOUBLE), v(l, 0f, bottom + d, DOUBLE),
            h(r - d, 1f, top, DOUBLE), v(r, 0f, top + d, DOUBLE),
        )
        t[0x255D] = listOf( // ╝
            h(0f, r + d, bottom, DOUBLE), v(r, 0f, bottom + d, DOUBLE),
            h(0f, l + d, top, DOUBLE), v(l, 0f, top + d, DOUBLE),
        )
        t[0x255E] = listOf(v(CX, 0f, 2f, LIGHT), h(CX, 1f, top, DOUBLE), h(CX, 1f, bottom, DOUBLE)) // ╞
        t[0x2560] = listOf( // ╠
            v(l, 0f, 2f, DOUBLE),
            v(r, 0f, top + d, DOUBLE), h(r - d, 1f, top, DOUBLE),
            v(r, bottom - d, 2f, DOUBLE), h(r - d, 1f, bottom, DOUBLE),
        )
        t[0x2561] = listOf(v(CX, 0f, 2f, LIGHT), h(0f, CX, top, DOUBLE), h(0f, CX, bottom, DOUBLE)) // ╡
        t[0x2564] = listOf(h(0f, 1f, top, DOUBLE), h(0f, 1f, bottom, DOUBLE), v(CX, bottom - d, 2f, LIGHT)) // ╤
        t[0x2566] = listOf( // ╦
            h(0f, 1f, top, DOUBLE),
            h(0f, l + d, bottom, DOUBLE), v(l, bottom - d, 2f, DOUBLE),
            h(r - d, 1f, bottom, DOUBLE), v(r, bottom - d, 2f, DOUBLE),
        )
        t[0x2569] = listOf( // ╩
            h(0f, 1f, bottom, DOUBLE),
            h(0f, l + d, top, DOUBLE), v(l, 0f, top + d, DOUBLE),
            h(r - d, 1f, top, DOUBLE), v(r, 0f, top + d, DOUBLE),
        )
        t[0x256A] = listOf(h(0f, 1f, top, DOUBLE), h(0f, 1f, bottom, DOUBLE), v(CX, 0f, 2f, LIGHT)) // ╪
        // Rounded corners: a quarter circle of radius one half, then a short straight stem to the edge.
        t[0x256D] = listOf(Stroke.Curve(1f, 1.5f, 0.5f, 180f, 90f, LIGHT), v(CX, 1.5f, 2f, LIGHT)) // ╭
        t[0x256E] = listOf(Stroke.Curve(0f, 1.5f, 0.5f, 270f, 90f, LIGHT), v(CX, 1.5f, 2f, LIGHT)) // ╮
        t[0x256F] = listOf(Stroke.Curve(0f, 0.5f, 0.5f, 0f, 90f, LIGHT), v(CX, 0f, 0.5f, LIGHT)) // ╯
        t[0x2570] = listOf(Stroke.Curve(1f, 0.5f, 0.5f, 90f, 90f, LIGHT), v(CX, 0f, 0.5f, LIGHT)) // ╰
        // Diagonals from corner to corner.
        t[0x2571] = listOf(Stroke.Diagonal(1f, 0f, 0f, 2f, LIGHT)) // ╱
        t[0x2572] = listOf(Stroke.Diagonal(0f, 0f, 1f, 2f, LIGHT)) // ╲
        // Half lines.
        t[0x2574] = listOf(h(0f, CX, CY, LIGHT)) // ╴
        t[0x2576] = listOf(h(CX, 1f, CY, LIGHT)) // ╶
        t[0x2577] = listOf(v(CX, CY, 2f, LIGHT)) // ╷
        t[0x257B] = listOf(v(CX, CY, 2f, HEAVY)) // ╻
        return t
    }
}
