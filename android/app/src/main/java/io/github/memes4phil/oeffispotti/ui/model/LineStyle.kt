package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.ui.art.ArtSubject
import kotlin.math.pow

/** What kind of vehicle a line is. */
enum class LineKind { METRO, TRAM, BUS, NIGHT, SBAHN, BADNER, OTHER }

/** Colours of a badge as 0xRRGGBB; [border] is set where the badge would vanish on a light surface. */
data class BadgeColors(val background: Int, val label: Int, val border: Int? = null)

/**
 * Line badges in the real line colours. Every label keeps a contrast ratio of at least 4.5:1 against its badge:
 * white where white reaches it, otherwise the app's near-black, and where neither does the badge is darkened in
 * small steps until white does.
 */
object LineStyle {
    const val WHITE = 0xFFFFFF
    const val INK = 0x0B0F14
    const val MIN_CONTRAST = 4.5

    private val METRO = mapOf(
        "U1" to 0xE3000F,
        "U2" to 0xA05EB5,
        "U3" to 0xEF7C00,
        "U4" to 0x00963F,
        "U5" to 0x008F95,
        "U6" to 0x9C6A38,
    )
    const val METRO_OTHER = 0x5A6573
    const val TRAM_RED = 0xE3000F
    const val BUS_BLUE = 0x173F7A
    const val NIGHT_BLUE = 0x0E2550
    const val SBAHN_BLUE = 0x0089C4
    const val BADNER_BLUE = 0x1D4F9C
    const val OEBB_RED = 0xE2002A
    const val OTHER_GREY = 0x3A4654

    private val U = Regex("^U[0-9]+$")
    private val NIGHT = Regex("^N[0-9]+[A-Z]?$")
    private val BUS = Regex("^[0-9]+[A-Z]$")
    private val TRAM = Regex("^([0-9]+|[A-Z])$")
    private val S = Regex("^S[0-9]+$")

    /** The source's line type first, then the shape of the name ("U2", "13A", "N25", "71", "O", "S45", "WLB"). */
    fun kind(line: LineRef): LineKind {
        when (line.type) {
            "ptMetro" -> return LineKind.METRO
            "ptTram" -> return LineKind.TRAM
            "ptBusCity" -> return LineKind.BUS
            "ptBusNight" -> return LineKind.NIGHT
            "ptTrainS" -> return LineKind.SBAHN
        }
        val n = line.name.trim().uppercase()
        return when {
            U.matches(n) -> LineKind.METRO
            NIGHT.matches(n) -> LineKind.NIGHT
            BUS.matches(n) -> LineKind.BUS
            n == "WLB" || n.contains("BADNER") -> LineKind.BADNER
            S.matches(n) -> LineKind.SBAHN
            TRAM.matches(n) -> LineKind.TRAM
            line.type?.contains("WLB", ignoreCase = true) == true -> LineKind.BADNER
            else -> LineKind.OTHER
        }
    }

    fun colors(line: LineRef): BadgeColors = when (kind(line)) {
        LineKind.METRO -> readable(METRO[line.name.trim().uppercase()] ?: METRO_OTHER)
        LineKind.TRAM -> BadgeColors(WHITE, TRAM_RED, border = TRAM_RED)
        LineKind.BUS -> readable(BUS_BLUE)
        LineKind.NIGHT -> readable(NIGHT_BLUE)
        LineKind.SBAHN -> readable(SBAHN_BLUE)
        LineKind.BADNER -> readable(BADNER_BLUE)
        LineKind.OTHER -> readable(OTHER_GREY)
    }

    /** The operator chip: ÖBB in ÖBB red; Wiener Linien in the tram style. */
    fun operatorColors(op: Operator): BadgeColors =
        if (op == Operator.OEBB) readable(OEBB_RED) else BadgeColors(WHITE, TRAM_RED, border = TRAM_RED)

    /** A label colour with at least [MIN_CONTRAST] on [background], darkening the background only if needed. */
    fun readable(background: Int): BadgeColors {
        var bg = background
        repeat(40) {
            if (contrast(WHITE, bg) >= MIN_CONTRAST) return BadgeColors(bg, WHITE)
            if (bg == background && contrast(INK, bg) >= MIN_CONTRAST) return BadgeColors(bg, INK)
            bg = darken(bg, 0.97)
        }
        return BadgeColors(bg, WHITE)
    }

    private fun darken(rgb: Int, f: Double): Int {
        val r = (((rgb shr 16) and 0xFF) * f).toInt()
        val g = (((rgb shr 8) and 0xFF) * f).toInt()
        val b = ((rgb and 0xFF) * f).toInt()
        return (r shl 16) or (g shl 8) or b
    }

    /** WCAG relative luminance of 0xRRGGBB. */
    fun luminance(rgb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin((rgb shr 16) and 0xFF) + 0.7152 * lin((rgb shr 8) and 0xFF) + 0.0722 * lin(rgb and 0xFF)
    }

    /** WCAG contrast ratio of two colours, 1..21. */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /**
     * The drawing that fits an incident: tram → bim, U-Bahn → ubahn, S-Bahn and other ÖBB rail → sbahn,
     * Badner Bahn → badner, otherwise the logo. The first line that names a vehicle decides.
     */
    fun vehicle(operator: Operator, kind: Kind, lines: List<LineRef>): ArtSubject {
        for (line in lines) {
            when (kind(line)) {
                LineKind.METRO -> return ArtSubject.UBAHN
                LineKind.TRAM -> return ArtSubject.BIM
                LineKind.SBAHN -> return ArtSubject.SBAHN
                LineKind.BADNER -> return ArtSubject.BADNER
                else -> Unit
            }
        }
        if (operator == Operator.OEBB && kind != Kind.LIFT && kind != Kind.ESCALATOR) return ArtSubject.SBAHN
        return ArtSubject.LOGO
    }
}
