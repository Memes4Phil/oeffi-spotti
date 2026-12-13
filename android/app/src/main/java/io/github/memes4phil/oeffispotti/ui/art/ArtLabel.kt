package io.github.memes4phil.oeffispotti.ui.art

import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.ui.model.LineKind
import io.github.memes4phil.oeffispotti.ui.model.LineStyle

/** What the label slot of a piece shows. */
sealed interface ArtLabel {
    /** The line name drawn in the art: for decorative places with no incident (Now header, all clear, More). */
    data object Drawn : ArtLabel

    /**
     * The names of an incident's own lines that ride the drawn vehicle, in the incident's order. The slot shows the
     * first one that fits it; when none fits, or the list is empty, the slot is blank. Never another line's name.
     */
    data class Lines(val names: List<String>) : ArtLabel
}

/** Puts the right line name into a piece's label slot. Pure. */
object ArtLabels {
    /** The vehicle drawing a line rides in; null for buses, night buses and other lines (they have no vehicle art). */
    fun subjectOf(kind: LineKind): ArtSubject? = when (kind) {
        LineKind.METRO -> ArtSubject.UBAHN
        LineKind.TRAM -> ArtSubject.BIM
        LineKind.SBAHN -> ArtSubject.SBAHN
        LineKind.BADNER -> ArtSubject.BADNER
        LineKind.BUS, LineKind.NIGHT, LineKind.OTHER -> null
    }

    /**
     * The label for [subject]: [ArtLabel.Drawn] where there is no incident ([incidentLines] null), otherwise the
     * incident's lines whose vehicle is [subject].
     */
    fun of(subject: ArtSubject, incidentLines: List<LineRef>?): ArtLabel =
        if (incidentLines == null) {
            ArtLabel.Drawn
        } else {
            ArtLabel.Lines(incidentLines.filter { subjectOf(LineStyle.kind(it)) == subject }.map { it.name.trim() })
        }

    /** True when [name] fits [slot]: 1 to `width` letters, digits, inner spaces or hyphens (so "#777" never does). */
    fun fits(slot: LabelSlot, name: String): Boolean {
        val points = name.trim().codePoints().toArray()
        return points.isNotEmpty() && points.size <= slot.width &&
            points.all { Character.isLetterOrDigit(it) || it == ' '.code || it == '-'.code }
    }

    /** The text the slot of [piece] shows for [label]; null when the slot is blank or the piece has no slot. */
    fun text(piece: ArtPiece, label: ArtLabel): String? {
        val slot = piece.slot ?: return null
        return when (label) {
            ArtLabel.Drawn -> slot.drawn
            is ArtLabel.Lines -> label.names.map { it.trim() }.firstOrNull { fits(slot, it) }
        }
    }

    /**
     * [piece] with its slot filled for [label]: the text centred (left margin rounded down) on empty cells in the slot's
     * text key, or every cell [LabelSlot.blank] when there is no text. A piece without a slot, or [ArtLabel.Drawn],
     * comes back unchanged. A slot that does not fit the grid throws: showing the drawn name instead could show
     * another line's name.
     */
    fun apply(piece: ArtPiece, label: ArtLabel): ArtPiece {
        val slot = piece.slot ?: return piece
        if (label == ArtLabel.Drawn) return piece
        require(slot.row in 0 until piece.rows && slot.col >= 0 && slot.width >= 1 && slot.col + slot.width <= piece.cols) {
            "slot outside ${piece.style}-${piece.piece}"
        }
        val art = piece.cells[slot.row].copyOf()
        val keys = piece.keyCells[slot.row].copyOf()
        val text = text(piece, label)
        if (text == null) {
            val blank = slot.blank.codePointAt(0)
            val blankKey = if (blank == ArtPiece.SPACE) ArtPiece.SPACE else slot.blankKey.codePointAt(0)
            for (c in slot.col until slot.col + slot.width) {
                art[c] = blank
                keys[c] = blankKey
            }
        } else {
            val points = text.codePoints().toArray()
            val left = (slot.width - points.size) / 2
            val textKey = slot.textKey.codePointAt(0)
            for (i in 0 until slot.width) {
                val cp = points.getOrNull(i - left)
                art[slot.col + i] = cp ?: ArtPiece.SPACE
                keys[slot.col + i] = if (cp == null || cp == ArtPiece.SPACE) ArtPiece.SPACE else textKey
            }
        }
        return piece.copy(
            art = piece.art.mapIndexed { r, row -> if (r == slot.row) String(art, 0, art.size) else row },
            mask = List(piece.rows) { r -> if (r == slot.row) String(keys, 0, keys.size) else piece.mask.getOrElse(r) { "" } },
        )
    }

    /** The draw commands of [piece] with its slot filled for [label]; colours outside the slot stay as drawn. */
    fun drawing(piece: ArtPiece, label: ArtLabel): ArtDrawing = ArtRender.render(apply(piece, label), gradientsOf = piece)
}
