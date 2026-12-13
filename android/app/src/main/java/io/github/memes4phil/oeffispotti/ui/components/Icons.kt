package io.github.memes4phil.oeffispotti.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The few icons the screens need, drawn here (no icon library is part of the build). 24 × 24, line style. */
object AppIcons {
    val Now: ImageVector by lazy {
        icon("now") {
            line { circle(12f, 12f, 8.5f) }
            line { moveTo(12f, 12f); lineTo(17.6f, 6.4f) }
            line(width = 1.6f) { moveTo(12f, 7.2f); arcTo(4.8f, 4.8f, 0f, false, false, 7.2f, 12f) }
            fill { circle(12f, 12f, 2.1f) }
        }
    }

    val Feed: ImageVector by lazy {
        icon("feed") {
            line(width = 1.6f) { moveTo(6f, 4f); lineTo(6f, 20f) }
            fill { circle(6f, 6.5f, 2.2f); circle(6f, 12f, 2.2f); circle(6f, 17.5f, 2.2f) }
            line { moveTo(11f, 6.5f); lineTo(20f, 6.5f); moveTo(11f, 12f); lineTo(18f, 12f); moveTo(11f, 17.5f); lineTo(19f, 17.5f) }
        }
    }

    val More: ImageVector by lazy {
        icon("more") {
            line { moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 12f); lineTo(20f, 12f); moveTo(4f, 17f); lineTo(20f, 17f) }
            fill { circle(15f, 7f, 2.4f); circle(8.5f, 12f, 2.4f); circle(13.5f, 17f, 2.4f) }
        }
    }

    val Back: ImageVector by lazy {
        icon("back") { line { moveTo(19.5f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) } }
    }

    val ChevronDown: ImageVector by lazy {
        icon("chevron") { line { moveTo(6.5f, 9.5f); lineTo(12f, 15f); lineTo(17.5f, 9.5f) } }
    }

    val Lift: ImageVector by lazy {
        icon("lift") {
            line(width = 1.8f) { moveTo(6f, 3.5f); lineTo(18f, 3.5f); lineTo(18f, 20.5f); lineTo(6f, 20.5f); close() }
            fill {
                moveTo(9f, 10f); lineTo(12f, 6.5f); lineTo(15f, 10f); close()
                moveTo(9f, 14f); lineTo(12f, 17.5f); lineTo(15f, 14f); close()
            }
        }
    }

    val Escalator: ImageVector by lazy {
        icon("escalator") {
            line { moveTo(3.5f, 19f); lineTo(8f, 19f); lineTo(16f, 7f); lineTo(20.5f, 7f) }
            line(width = 1.4f) { moveTo(8f, 15.5f); lineTo(14f, 6.5f) }
            fill { circle(16.5f, 4f, 1.6f) }
        }
    }

    val External: ImageVector by lazy {
        icon("external") {
            line(width = 1.8f) {
                moveTo(13f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 11f)
                moveTo(19.5f, 4.5f); lineTo(11f, 13f)
                moveTo(17f, 14f); lineTo(17f, 19.5f); lineTo(4.5f, 19.5f); lineTo(4.5f, 7f); lineTo(10f, 7f)
            }
        }
    }

    private class IconScope(val builder: ImageVector.Builder) {
        fun line(width: Float = 2f, block: PathBuilder.() -> Unit) {
            builder.path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }

        fun fill(block: PathBuilder.() -> Unit) {
            builder.path(fill = SolidColor(Color.Black), pathBuilder = block)
        }
    }

    private fun icon(name: String, block: IconScope.() -> Unit): ImageVector {
        val builder = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        IconScope(builder).block()
        return builder.build()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        close()
    }
}
