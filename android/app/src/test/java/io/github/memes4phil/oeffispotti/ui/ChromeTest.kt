package io.github.memes4phil.oeffispotti.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.memes4phil.oeffispotti.ui.model.LineStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chrome around the tabs, as far as it can be checked without a device. */
class ChromeTest {
    /** Content scrolled under the status bar must not show through: the scrim is the screen background, opaque. */
    @Test
    fun statusBarScrimIsOpaqueInBothThemes() {
        for (dark in listOf(true, false)) {
            val p = palette(dark)
            assertEquals("dark=$dark", 1f, statusBarScrimColor(p).alpha, 0f)
            assertEquals("dark=$dark", p.background, statusBarScrimColor(p))
        }
    }

    /** Whatever is written on a card can be read in both themes, also a departure that is out of reach. */
    @Test
    fun textOnACardKeepsItsContrast() {
        fun rgb(c: Color) = c.toArgb() and 0xFFFFFF
        for (dark in listOf(true, false)) {
            val p = palette(dark)
            for ((name, color) in listOf("text" to p.text, "muted" to p.textMuted, "late" to p.late, "cancelled" to p.bad)) {
                assertEquals("$name is faded", 1f, color.alpha, 0f)
                val contrast = LineStyle.contrast(rgb(color), rgb(p.surface))
                assertTrue("$name, dark=$dark: $contrast", contrast >= LineStyle.MIN_CONTRAST)
            }
        }
    }
}
