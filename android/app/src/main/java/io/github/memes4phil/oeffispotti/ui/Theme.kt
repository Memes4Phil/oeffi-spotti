package io.github.memes4phil.oeffispotti.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.memes4phil.oeffispotti.core.model.Severity

/** Light, dark, or as the system says. The app is designed dark first; dark is the default. */
enum class ThemeMode { DARK, SYSTEM, LIGHT }

/**
 * The palette beyond Material's roles: built around the art background `#0b0f14`, with accents taken from the art's
 * own gradients and the line colours.
 */
@Immutable
data class Palette(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val surfaceHigher: Color,
    val outline: Color,
    val outlineSoft: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val accent: Color,
    val accent2: Color,
    val fresh: Color,
    val warn: Color,
    val bad: Color,
    val severe: Color,
    val warning: Color,
    val info: Color,
) {
    /**
     * Text of a departure that cannot be reached any more. Grey and not faded: it stays readable, at least 4.5:1 on a
     * card; the smaller and lighter type tells it from the others.
     */
    val late: Color get() = textFaint

    fun severity(s: Severity?): Color = when (s) {
        Severity.SEVERE -> severe
        Severity.WARNING -> warning
        Severity.INFO -> info
        null -> textFaint
    }
}

/** Gradients of the art, reused for section rules and accents. */
object ArtGradients {
    val red = listOf(Color(0xFFE3000F), Color(0xFFFF8A3D))
    val amber = listOf(Color(0xFFFFB347), Color(0xFFFFE08A))
    val cyan = listOf(Color(0xFF38C6FF), Color(0xFF8F7CFF))
    val steel = listOf(Color(0xFF6F8296), Color(0xFFB8C7D6))
    val mint = listOf(Color(0xFF3DFF9A), Color(0xFFB6FFD9))

    fun brush(colors: List<Color>): Brush = Brush.horizontalGradient(colors)
}

private val DarkPalette = Palette(
    dark = true,
    background = Color(0xFF0B0F14),
    surface = Color(0xFF11171E),
    surfaceHigh = Color(0xFF161E27),
    surfaceHigher = Color(0xFF1D2733),
    outline = Color(0xFF2A3644),
    outlineSoft = Color(0xFF1B242E),
    text = Color(0xFFE8EEF4),
    textMuted = Color(0xFF9AA7B4),
    textFaint = Color(0xFF768392),
    accent = Color(0xFFFF6A3D),
    accent2 = Color(0xFF38C6FF),
    fresh = Color(0xFF3DDC97),
    warn = Color(0xFFFFB547),
    bad = Color(0xFFFF5C6C),
    severe = Color(0xFFFF4D5E),
    warning = Color(0xFFFFB020),
    info = Color(0xFF5AB0FF),
)

private val LightPalette = Palette(
    dark = false,
    background = Color(0xFFF3F5F8),
    surface = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFEDF1F5),
    surfaceHigher = Color(0xFFE2E8EF),
    outline = Color(0xFFC4CED9),
    outlineSoft = Color(0xFFDDE3EA),
    text = Color(0xFF0B0F14),
    textMuted = Color(0xFF465464),
    textFaint = Color(0xFF5B6876),
    accent = Color(0xFFC9400E),
    accent2 = Color(0xFF0A6E9C),
    fresh = Color(0xFF0E7A50),
    warn = Color(0xFF955800),
    bad = Color(0xFFB80F2A),
    severe = Color(0xFFC8102E),
    warning = Color(0xFF9A5B00),
    info = Color(0xFF1C64C2),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

/** The palette of the dark or the light theme. */
internal fun palette(dark: Boolean): Palette = if (dark) DarkPalette else LightPalette

/** Times and counts: digits of equal width, so that columns of times line up. */
val Tabular = TextStyle(fontFeatureSettings = "tnum")

/** Times in the feed and raw ids: the monospace face, a quiet nod to the text art. */
val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

private fun typography(): Typography {
    val base = Typography()
    return base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = base.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp, fontSize = 12.5.sp),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
        labelSmall = base.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

/** Material 3 with the app's own palette. Dynamic colour stays off: the look comes from the art. */
@Composable
fun OeffiSpottiTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = palette(dark)
    val scheme = if (dark) {
        darkColorScheme(
            primary = p.accent,
            onPrimary = Color(0xFF0B0F14),
            primaryContainer = Color(0xFF3A1A10),
            onPrimaryContainer = Color(0xFFFFD9CC),
            secondary = p.accent2,
            onSecondary = Color(0xFF0B0F14),
            secondaryContainer = Color(0xFF12303D),
            onSecondaryContainer = Color(0xFFCFEFFF),
            tertiary = p.fresh,
            background = p.background,
            onBackground = p.text,
            surface = p.background,
            onSurface = p.text,
            surfaceVariant = p.surfaceHigh,
            onSurfaceVariant = p.textMuted,
            surfaceContainerLowest = p.background,
            surfaceContainerLow = p.surface,
            surfaceContainer = p.surface,
            surfaceContainerHigh = p.surfaceHigh,
            surfaceContainerHighest = p.surfaceHigher,
            outline = p.outline,
            outlineVariant = p.outlineSoft,
            error = p.bad,
        )
    } else {
        lightColorScheme(
            primary = p.accent,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFFFE2D6),
            onPrimaryContainer = Color(0xFF3A1206),
            secondary = p.accent2,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFD5EEFA),
            onSecondaryContainer = Color(0xFF062B3D),
            tertiary = p.fresh,
            background = p.background,
            onBackground = p.text,
            surface = p.background,
            onSurface = p.text,
            surfaceVariant = p.surfaceHigh,
            onSurfaceVariant = p.textMuted,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = p.surface,
            surfaceContainer = p.surface,
            surfaceContainerHigh = p.surfaceHigh,
            surfaceContainerHighest = p.surfaceHigher,
            outline = p.outline,
            outlineVariant = p.outlineSoft,
            error = p.bad,
        )
    }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = typography(), shapes = AppShapes, content = content)
    }
}
