package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.model.Cause

/**
 * Cause of a display text. [generic] means the text names no cause of its own ("U2 Störung", "Kein Halt");
 * [headlineLine] is the line named in the first text line, if the text has such a headline.
 */
data class DisplayCause(val cause: String, val generic: Boolean, val headlineLine: String? = null)

/** Cause word, planned words and cause enum of Wiener Linien texts. */
object CauseWords {
    private const val LINE = "U[1-6]|${Rx.D}{1,3}[AB]?|[DO]|N${Rx.D}{1,2}|WLB"

    /** A Wiener Linien line label. */
    val LINE_LABEL: Regex = Rx.of("^($LINE)$")

    private val HEADLINE = Rx.of("^($LINE)${Rx.S}+(Störung|Betriebsstörung)$")
    private val EFFECT_WORD =
        Rx.ofIgnoreCase("^(fahrtbehinderung|störung|betriebsstörung|verspätung(en)?|kein halt|kein betrieb|umleitung|kurzführung)$")
    private val INSTRUCTION = Rx.ofIgnoreCase(
        "^(betrieb (nur )?(ab|bis|zwischen)|züge halten|busse halten|umleitung|kein betrieb|kein halt|einstieg|bis ${Rx.D}|no stop|until )",
    )
    private val WEGEN = Rx.ofIgnoreCase("^wegen${Rx.S}+")

    // Planned words are matched on the cause line only and anchored, so that a stop name inside an
    // instruction line ("Marathonweg") can never match.
    private val PLANNED_CAUSE = Rx.ofIgnoreCase(
        "^(gleisbauarbeiten|bauarbeiten|baustelle|gleisbau|umbau|sanierung|erneuerung|einkaufssamstag|veranstaltung|straßenfest" +
            "|silvester|marathon|feiertag)(?![a-zäöüß])",
    )
    private val PLANNED_NOTICE = Rx.ofIgnoreCase("${Rx.B}aufgelassen${Rx.B}|^sperre${Rx.B}")
    private val OPEN_END = Rx.ofIgnoreCase("nicht absehbar|bis auf weiteres|auf unbestimmte zeit")

    /** Cause word of a display text; [normText] is N1 of its title. */
    fun ofDisplay(normText: String): DisplayCause {
        val lines = normText.split('\n')
        val first = lines[0]
        val headline = HEADLINE.find(first)
        if (headline != null) return DisplayCause("Störung", generic = true, headlineLine = headline.groupValues[1])
        if (EFFECT_WORD.containsMatchIn(first)) {
            val second = lines.getOrNull(1)
            if (!second.isNullOrEmpty() && !INSTRUCTION.containsMatchIn(second)) {
                return DisplayCause(second.replace(WEGEN, ""), generic = false)
            }
            return DisplayCause(first, generic = true)
        }
        return DisplayCause(first, generic = false)
    }

    /** True when the cause line names planned works or a planned measure. */
    fun isPlannedCause(causeLine: String?): Boolean = !causeLine.isNullOrEmpty() && PLANNED_CAUSE.containsMatchIn(causeLine)

    /** True for a standing notice ("... aufgelassen", "Sperre ..."); [normText] is N1 of the whole text. */
    fun isPlannedNotice(normText: String): Boolean = PLANNED_NOTICE.containsMatchIn(normText)

    /** The words by which a source says that no end can be given, or null. */
    fun openEnd(text: String?): String? = if (text == null) null else OPEN_END.find(text)?.value

    /** Cause of a control-centre message from its alertCause field. */
    fun ofAlertCause(alertCause: String?): Cause = when (alertCause) {
        "accident" -> Cause.ACCIDENT
        "demonstration" -> Cause.DEMONSTRATION
        "defective vehicle" -> Cause.TECHNICAL_PROBLEM
        "emergency medical services" -> Cause.MEDICAL_EMERGENCY
        "undefined alert cause" -> Cause.UNKNOWN_CAUSE
        else -> Cause.OTHER_CAUSE
    }

    private val CONSTRUCTION = Rx.ofIgnoreCase("bauarbeiten")
    private val DEMONSTRATION = Rx.ofIgnoreCase("demonstration")
    private val ACCIDENT = Rx.ofIgnoreCase("unfall")
    private val MEDICAL = Rx.ofIgnoreCase("rettungseinsatz")
    private val POLICE = Rx.ofIgnoreCase("polizeieinsatz")
    private val DEVICE_CONSTRUCTION = Rx.ofIgnoreCase("bauarbeiten|baustelle|gleisbau|umbau")
    private val DEVICE_TECHNICAL = Rx.ofIgnoreCase("schadhaft|defekt|technisch")
    private val DEVICE_MAINTENANCE = Rx.ofIgnoreCase("erneuerung|wartung|instandsetzung")

    /** Display texts all carry the same alert cause id, so their cause comes from a word. */
    fun ofDisplayText(normText: String): Cause = when {
        CONSTRUCTION.containsMatchIn(normText) -> Cause.CONSTRUCTION
        DEMONSTRATION.containsMatchIn(normText) -> Cause.DEMONSTRATION
        ACCIDENT.containsMatchIn(normText) -> Cause.ACCIDENT
        MEDICAL.containsMatchIn(normText) -> Cause.MEDICAL_EMERGENCY
        POLICE.containsMatchIn(normText) -> Cause.POLICE_ACTIVITY
        else -> Cause.UNKNOWN_CAUSE
    }

    /** Cause of a lift or escalator outage from the reason the source gives. */
    fun ofDeviceReason(reason: String): Cause = when {
        DEVICE_CONSTRUCTION.containsMatchIn(reason) -> Cause.CONSTRUCTION
        DEMONSTRATION.containsMatchIn(reason) -> Cause.DEMONSTRATION
        ACCIDENT.containsMatchIn(reason) -> Cause.ACCIDENT
        MEDICAL.containsMatchIn(reason) -> Cause.MEDICAL_EMERGENCY
        POLICE.containsMatchIn(reason) -> Cause.POLICE_ACTIVITY
        DEVICE_TECHNICAL.containsMatchIn(reason) -> Cause.TECHNICAL_PROBLEM
        DEVICE_MAINTENANCE.containsMatchIn(reason) -> Cause.MAINTENANCE
        else -> Cause.UNKNOWN_CAUSE
    }
}
