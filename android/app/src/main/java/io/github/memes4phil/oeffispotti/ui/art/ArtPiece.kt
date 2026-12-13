package io.github.memes4phil.oeffispotti.ui.art

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A two-colour gradient of one palette key. [dir] is `h` (across columns), `v` (across rows) or `d` (the mean of both). */
@Serializable
data class Gradient(val from: String, val to: String, val dir: String)

/**
 * The label slot of a piece: the [width] cells of row [row] from column [col] (both counted from 0) where the drawing
 * shows a line name, [drawn], centred (left margin `(width - length) / 2`, rounded down) with the other cells empty.
 * A label put there takes the palette key [textKey]; a slot without a label is filled with [blank] in key [blankKey]
 * (the surrounding body; `" "` when [blank] is a space). `tools/build-art.mjs` checks all of this against the drawing.
 */
@Serializable
data class LabelSlot(
    val row: Int,
    val col: Int,
    val width: Int,
    val drawn: String,
    val textKey: String,
    val blank: String,
    val blankKey: String,
)

/**
 * One packed text-art piece as written by `tools/build-art.mjs`: [art] and [mask] are rows of equal length (in code
 * points); a mask cell holds the palette key of the drawn cell at the same place. [slot] is set only for pieces that
 * draw a line name (older packed files have no slot and stay valid).
 */
@Serializable
data class ArtPiece(
    val style: String,
    val piece: String,
    val cols: Int,
    val rows: Int,
    val background: String,
    val art: List<String>,
    val mask: List<String>,
    val keys: Map<String, Gradient>,
    val slot: LabelSlot? = null,
) {
    /** The drawing as code points, row by row, padded with spaces to [cols]. */
    val cells: List<IntArray> by lazy { art.map { pad(it.codePoints().toArray()) } }

    /** The palette key of every cell, as code points; a space where the mask has none. */
    val keyCells: List<IntArray> by lazy { List(rows) { r -> pad(mask.getOrNull(r)?.codePoints()?.toArray() ?: IntArray(0)) } }

    private fun pad(points: IntArray): IntArray = IntArray(cols) { c -> points.getOrElse(c) { SPACE } }

    companion object {
        const val SPACE = ' '.code
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): ArtPiece = json.decodeFromString(serializer(), text)
    }
}

/** One line of `index.json`. */
@Serializable
data class ArtIndexEntry(val style: String, val piece: String, val file: String, val cols: Int, val rows: Int) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parseIndex(text: String): List<ArtIndexEntry> = json.decodeFromString(ListSerializer(serializer()), text)
    }
}

/** The two drawing styles in use. */
enum class ArtStyle(val token: String) {
    BLOCKS("blocks"),
    LINES("lines"),
}

/** The six pieces. [vehicle] is true for the four vehicles that can stand for an incident. */
enum class ArtSubject(val token: String, val vehicle: Boolean) {
    LOGO("logo", false),
    BIM("bim", true),
    UBAHN("ubahn", true),
    SBAHN("sbahn", true),
    BADNER("badner", true),
    ALL_CLEAR("allclear", false),
}
