package io.github.memes4phil.oeffispotti.ui.art

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.model.LineRef
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The art background, the same in the dark and the light theme. */
val ArtBackground = Color(0xFF0B0F14)
private val ArtBorder = Color(0xFF1B242E)

/** "Zeichnung: Straßenbahn" and so on. */
fun ArtSubject.description(): Int = when (this) {
    ArtSubject.LOGO -> R.string.art_logo
    ArtSubject.BIM -> R.string.art_bim
    ArtSubject.UBAHN -> R.string.art_ubahn
    ArtSubject.SBAHN -> R.string.art_sbahn
    ArtSubject.BADNER -> R.string.art_badner
    ArtSubject.ALL_CLEAR -> R.string.art_allclear
}

/** Grid size of each piece, to reserve the space before the asset is read. */
private fun ArtSubject.grid(): Pair<Int, Int> = when (this) {
    ArtSubject.LOGO -> 55 to 8
    ArtSubject.ALL_CLEAR -> 56 to 18
    else -> 56 to 12
}

/**
 * One text-art piece on its own dark card, drawn as a cell grid on a Canvas: cell width = available width / columns
 * (whole pixels, so that cell edges fall on pixel edges and neighbouring shapes join without seams), cell height =
 * twice the width. A blurred copy underneath gives the soft glow. The cells are not accessibility nodes; the card
 * carries one description.
 *
 * [incidentLines]: null on decorative places (the drawn line name stays); on an incident its lines, so that the
 * label slot shows the incident's own line or stays blank (see [ArtLabels]).
 */
@Composable
fun ArtCard(
    choice: ArtChoice,
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    glow: Boolean = true,
    incidentLines: List<LineRef>? = null,
    onTap: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val label = remember(choice.subject, incidentLines) { ArtLabels.of(choice.subject, incidentLines) }
    // produceState keeps its value across key changes, so every new choice or label sets it again.
    val drawing by produceState(ArtStore.cached(choice, label), choice, label) {
        value = ArtStore.cached(choice, label) ?: withContext(Dispatchers.IO) { ArtStore.drawing(context, choice, label) }
    }
    val description = stringResource(choice.subject.description())
    val tapLabel = stringResource(R.string.art_tap_hint)
    val shape = RoundedCornerShape(20.dp)
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }
    var card = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(ArtBackground)
        .border(1.dp, ArtBorder, shape)
    card = if (onTap != null) {
        card.clickable(onClickLabel = tapLabel, role = Role.Button, onClick = onTap).semantics { contentDescription = description }
    } else {
        card.semantics { contentDescription = description }
    }
    BoxWithConstraints(card) {
        val density = LocalDensity.current
        val (fallbackCols, fallbackRows) = choice.subject.grid()
        val cols = drawing?.cols ?: fallbackCols
        val rows = drawing?.rows ?: fallbackRows
        val padPx = with(density) { padding.roundToPx() }
        val cell = max(1, (constraints.maxWidth - 2 * padPx) / cols)
        val artWidth = cell * cols
        val totalHeight = cell * 2 * rows + 2 * padPx
        val ox = ((constraints.maxWidth - artWidth) / 2).toFloat()
        val oy = padPx.toFloat()
        Box(Modifier.fillMaxWidth().height(with(density) { totalHeight.toDp() }).clearAndSetSemantics { }) {
            val d = drawing
            if (d != null) {
                if (glow) {
                    val radius = cell * 0.9f
                    Canvas(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                renderEffect = BlurEffect(radius, radius, TileMode.Decal)
                                alpha = 0.55f
                            },
                    ) { drawArt(d, cell.toFloat(), ox, oy, paint) }
                }
                // Own layer: the commands are recorded once and not replayed while a list scrolls.
                Canvas(Modifier.matchParentSize().graphicsLayer()) { drawArt(d, cell.toFloat(), ox, oy, paint) }
            }
        }
    }
}

/** Draws the commands with one cell width = [s] pixels, the grid's top-left corner at ([ox], [oy]). */
fun DrawScope.drawArt(d: ArtDrawing, s: Float, ox: Float, oy: Float, paint: Paint) {
    for (cmd in d.commands) {
        when (cmd) {
            is ArtCommand.Box -> {
                // Edges are rounded one by one: a shared edge rounds the same way on both sides, so there is no seam.
                val l = (ox + cmd.x * s).roundToInt().toFloat()
                val t = (oy + cmd.y * s).roundToInt().toFloat()
                val r = (ox + (cmd.x + cmd.w) * s).roundToInt().toFloat()
                val b = (oy + (cmd.y + cmd.h) * s).roundToInt().toFloat()
                if (r > l && b > t) drawRect(Color(cmd.argb), Offset(l, t), Size(r - l, b - t))
            }
            is ArtCommand.Line -> drawLine(
                Color(cmd.argb),
                Offset(ox + cmd.x0 * s, oy + cmd.y0 * s),
                Offset(ox + cmd.x1 * s, oy + cmd.y1 * s),
                strokeWidth = cmd.width * s,
                cap = StrokeCap.Butt,
            )
            is ArtCommand.Arc -> drawArc(
                Color(cmd.argb),
                startAngle = cmd.startDeg,
                sweepAngle = cmd.sweepDeg,
                useCenter = false,
                topLeft = Offset(ox + (cmd.cx - cmd.radius) * s, oy + (cmd.cy - cmd.radius) * s),
                size = Size(2 * cmd.radius * s, 2 * cmd.radius * s),
                style = DrawStroke(width = cmd.width * s, cap = StrokeCap.Butt),
            )
            is ArtCommand.Glyph -> drawIntoCanvas { canvas ->
                paint.color = cmd.argb
                paint.textSize = ArtRender.GLYPH_SIZE * s
                val fm = paint.fontMetrics
                val baseline = oy + cmd.cy * s - (fm.ascent + fm.descent) / 2
                canvas.nativeCanvas.drawText(cmd.text, ox + cmd.cx * s, baseline, paint)
            }
        }
    }
}
