package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.Rules
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The two user-interface languages. Anything that is not German reads the English strings. */
enum class Lang {
    DE,
    EN,
    ;

    companion object {
        fun of(language: String?): Lang = if (language == "de") DE else EN
    }
}

/** Times and dates on screen: Vienna wall time, digits only where the language does not matter. */
object TimeFmt {
    /** Both sources and the owner are in Vienna. */
    val VIENNA: ZoneId = ZoneId.of(Rules.ZONE)

    private val HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val HMS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    private val DE_SHORT = DateTimeFormatter.ofPattern("dd.MM.", Locale.ROOT)
    private val DE_LONG = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
    private val EN_SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val EN_LONG = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun day(ms: Long, zone: ZoneId = VIENNA): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun hm(ms: Long, zone: ZoneId = VIENNA): String = HM.format(Instant.ofEpochMilli(ms).atZone(zone))

    fun hms(ms: Long, zone: ZoneId = VIENNA): String = HMS.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** "13.12." or "13 Dec"; with the year: "13.12.2026" or "13 Dec 2026". */
    fun date(ms: Long, lang: Lang, withYear: Boolean = false, zone: ZoneId = VIENNA): String {
        val f = when (lang) {
            Lang.DE -> if (withYear) DE_LONG else DE_SHORT
            Lang.EN -> if (withYear) EN_LONG else EN_SHORT
        }
        return f.format(Instant.ofEpochMilli(ms).atZone(zone))
    }

    /**
     * A moment relative to [now]: "16:51" on the same Vienna day, "10.12. 16:51" on another day of the same year,
     * "10.12.2025 16:51" in another year. [seconds] adds the seconds to the time.
     */
    fun moment(ms: Long, now: Long, lang: Lang, seconds: Boolean = false, zone: ZoneId = VIENNA): String {
        val time = if (seconds) hms(ms, zone) else hm(ms, zone)
        val d = day(ms, zone)
        val today = day(now, zone)
        return when {
            d == today -> time
            d.year == today.year -> "${date(ms, lang, false, zone)} $time"
            else -> "${date(ms, lang, true, zone)} $time"
        }
    }

    /** The two ends of a span; the second end leaves out the date when it is on the same day as the first. */
    fun span(from: Long, to: Long, now: Long, lang: Lang, zone: ZoneId = VIENNA): Pair<String, String> {
        val a = moment(from, now, lang, zone = zone)
        val b = if (day(from, zone) == day(to, zone)) hm(to, zone) else moment(to, now, lang, zone = zone)
        return a to b
    }

    /** A duration: "45 s", "1 min 05 s", "2 h 05 min", "3 d 4 h" ("3 T 4 h" in German). Negative values keep their sign. */
    fun duration(ms: Long, lang: Lang): String {
        val sign = if (ms < 0) "−" else ""
        val total = kotlin.math.abs(ms) / 1000
        val d = total / 86_400
        val h = (total % 86_400) / 3_600
        val m = (total % 3_600) / 60
        val s = total % 60
        val dayUnit = if (lang == Lang.DE) "T" else "d"
        val body = when {
            d > 0 -> "$d $dayUnit $h h"
            h > 0 -> String.format(Locale.ROOT, "%d h %02d min", h, m)
            m > 0 -> String.format(Locale.ROOT, "%d min %02d s", m, s)
            else -> "$s s"
        }
        return sign + body
    }
}
