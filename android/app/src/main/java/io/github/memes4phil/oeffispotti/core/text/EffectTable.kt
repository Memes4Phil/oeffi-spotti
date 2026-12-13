package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.Severity

/** Result of the effect table. [rule] is the row id the user interface translates; null = nothing matched. */
data class EffectMatch(val rule: String?, val row: Int, val effect: Effect, val severity: Severity)

/**
 * One ordered table for message heads, display texts and ÖBB messages. The text is N1-normalized, joined
 * to one line and lower-cased; the first matching row wins.
 */
object EffectTable {
    class Row(val id: String, val effect: Effect, val severity: Severity, val pattern: Regex)

    private const val B = Rx.B
    private const val NS = Rx.NS

    val rows: List<Row> = listOf(
        // Stands first on purpose: the aftermath sentence contains "Fahrtbehinderung".
        Row(
            "nachwirkung", Effect.SIGNIFICANT_DELAYS, Severity.INFO,
            Rx.of("nach einer? (fahrtbehinderung|störung|betriebsstörung|betriebsunterbrechung)"),
        ),
        Row(
            "kein_betrieb", Effect.NO_SERVICE, Severity.SEVERE,
            Rx.of(
                "${B}kein betrieb$B|fährt (derzeit )?nicht|verkehrt (derzeit )?nicht|betrieb (ist )?(eingestellt|unterbrochen)" +
                    "|${B}keine ($NS+ ){0,3}$NS*züge$B",
            ),
        ),
        Row("umleitung", Effect.DETOUR, Severity.WARNING, Rx.of("umleitung|umgeleitet")),
        Row(
            "kurzfuehrung", Effect.REDUCED_SERVICE, Severity.WARNING,
            Rx.of("betrieb (nur )?(ab|bis|zwischen)$B|kurzgeführt|kurzführung|geteilt geführt|schienenersatzverkehr|zugausfall|teilausfall"),
        ),
        Row(
            "kein_halt", Effect.MODIFIED_SERVICE, Severity.WARNING,
            Rx.of("${B}kein halt$B|haltausfall|halte? entf|halten nicht|aufgelassen|${B}sperre$B|gesperrt"),
        ),
        Row("fahrtbehinderung", Effect.SIGNIFICANT_DELAYS, Severity.WARNING, Rx.of("fahrtbehinderung")),
        Row(
            "unregelmaessig", Effect.SIGNIFICANT_DELAYS, Severity.INFO,
            Rx.of("unregelmäßig|unterschiedlichen? intervall|verspätung|längere[nr]? wartezeit"),
        ),
        Row(
            "halt_verlegt", Effect.STOP_MOVED, Severity.INFO,
            Rx.of("(züge|busse) halten|halten bei|einstieg|ersatzhaltestelle"),
        ),
        Row("fahrplan", Effect.MODIFIED_SERVICE, Severity.INFO, Rx.of("geänderte[nr]? fahrzeit|vorverlegt")),
    )

    /** Row index of "nothing matched": sorts after every table row. */
    const val NO_ROW = 99

    /** Lifts and escalators: always this, never the table. */
    val FACILITY = EffectMatch("facility", 50, Effect.ACCESSIBILITY_ISSUE, Severity.INFO)

    /** The text as the patterns see it. */
    fun flat(text: String?): String = Normalize.n1(text).replace('\n', ' ').lowercase()

    fun of(text: String?, category: Category): EffectMatch {
        val flat = flat(text)
        rows.forEachIndexed { index, row ->
            if (row.pattern.containsMatchIn(flat)) return EffectMatch(row.id, index, row.effect, row.severity)
        }
        val severity = if (category == Category.DISRUPTION) Severity.WARNING else Severity.INFO
        return EffectMatch(null, NO_ROW, Effect.UNKNOWN_EFFECT, severity)
    }
}
