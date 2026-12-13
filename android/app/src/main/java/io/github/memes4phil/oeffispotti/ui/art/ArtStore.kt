package io.github.memes4phil.oeffispotti.ui.art

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/** Loads the packed pieces from `assets/art` once and keeps their draw commands, per piece and slot text. */
object ArtStore {
    private val pieces = ConcurrentHashMap<ArtChoice, ArtPiece>()

    /** Keyed by the piece and the text its slot shows (null: blank slot, or no slot). */
    private val drawings = ConcurrentHashMap<Pair<ArtChoice, String?>, ArtDrawing>()

    fun cached(choice: ArtChoice, label: ArtLabel = ArtLabel.Drawn): ArtDrawing? {
        val piece = pieces[choice] ?: return null
        return drawings[choice to ArtLabels.text(piece, label)]
    }

    /** Reads and renders one piece with [label] in its slot; null when the asset is missing or broken. Call it off the main thread. */
    fun drawing(context: Context, choice: ArtChoice, label: ArtLabel = ArtLabel.Drawn): ArtDrawing? = try {
        val piece = pieces[choice] ?: context.assets.open("art/${choice.file}").bufferedReader(Charsets.UTF_8)
            .use { ArtPiece.parse(it.readText()) }
            .also { pieces[choice] = it }
        val key = choice to ArtLabels.text(piece, label)
        drawings[key] ?: ArtLabels.drawing(piece, label).also { drawings[key] = it }
    } catch (e: Exception) {
        null
    }

    /** Renders all twelve pieces with their drawn labels, so that the first screen does not wait. Call it off the main thread. */
    fun preload(context: Context) {
        for (subject in ArtSubject.entries) for (style in ArtStyle.entries) drawing(context, ArtChoice(subject, style))
    }
}
