package io.github.memes4phil.oeffispotti.ui

import org.junit.Assert.assertEquals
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
}
