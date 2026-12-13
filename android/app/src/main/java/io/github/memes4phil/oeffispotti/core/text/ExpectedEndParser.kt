package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.Precision
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Times as the sources write them, and the stamps and ISO strings the model uses. */
object SourceTime {
    private val WL_OFFSET = Regex("([+-][0-9]{2})([0-9]{2})$")
    private val STAMP = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'")
    private val ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxxx")
    private val DIGITS = Regex("^[0-9]+$")

    fun zone(rules: Rules = Rules.V1): ZoneId = ZoneId.of(rules.zone)

    /** A Wiener Linien time ("2026-12-12T16:15:00.000+0100"), or null when it is absent or unreadable. */
    fun wl(text: String?): Long? {
        if (text.isNullOrEmpty()) return null
        return try {
            OffsetDateTime.parse(text.replace(WL_OFFSET, "\$1:\$2")).toInstant().toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }

    /** An ÖBB date (yyyyMMdd) and time (HHmmss, optional) in local time, or null. */
    fun him(date: String?, time: String?, zone: ZoneId): Long? {
        if (date == null || date.length != 8 || !DIGITS.matches(date)) return null
        val clock = if (time != null && time.length >= 6 && DIGITS.matches(time.substring(0, 6))) time else "000000"
        return try {
            LocalDateTime.of(
                date.substring(0, 4).toInt(), 1, 1, 0, 0, 0,
            ).plusMonths(date.substring(4, 6).toLong() - 1).plusDays(date.substring(6, 8).toLong() - 1)
                .plusHours(clock.substring(0, 2).toLong()).plusMinutes(clock.substring(2, 4).toLong())
                .plusSeconds(clock.substring(4, 6).toLong())
                .atZone(zone).toInstant().toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }

    /** UTC stamp of a poll for part and incident ids: yyyyMMdd'T'HHmmss'Z'. */
    fun stamp(at: Long): String = STAMP.format(Instant.ofEpochMilli(at).atOffset(ZoneOffset.UTC))

    /** ISO-8601 with milliseconds and the local offset: 2026-12-12T21:23:18.482+01:00. */
    fun iso(at: Long, zone: ZoneId): String = ISO.format(Instant.ofEpochMilli(at).atZone(zone))

    /** Reads what [iso] wrote; null for anything else. */
    fun parseIso(text: String?): Long? {
        if (text.isNullOrEmpty()) return null
        return try {
            OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }
}

/** Incident rules, section 5.2: the expected end of each kind of part, text before field. */
object ExpectedEndParser {
    private const val D = Rx.D
    private val DURATION = Rx.of("Voraussichtliche Dauer:${Rx.S}*($D{1,2})[:.]($D{2})${Rx.S}*Uhr")
    private val UNTIL_CLOCK = Rx.of("${Rx.B}bis ($D{1,2})[:.]($D{2}) Uhr")
    private val UNTIL_DAY = Rx.of("bis ($D{1,2})\\.($D{1,2})\\.($D{4})")
    private val UNTIL_YEAR = Rx.of("bis (20$D{2})")

    /**
     * Head member of a live message: the open-end words, then the stated duration in the text, then the
     * time.end field. [body] is the description, [start] its time.start, [endRaw] its time.end as written.
     */
    fun ofMessage(body: String?, start: Long?, endRaw: String?, zone: ZoneId): ExpectedEnd {
        val text = body.orEmpty()
        CauseWords.openEnd(text)?.let { return ExpectedEnd(ExpectedEndKind.NOT_FORESEEABLE, null, null, "text", it) }
        DURATION.find(text)?.let { m ->
            val at = clockOn(start, m.groupValues[1].toInt(), m.groupValues[2].toInt(), zone)
            if (at != null) return ExpectedEnd(ExpectedEndKind.AT, at, Precision.MINUTE, "text", m.value)
        }
        val end = SourceTime.wl(endRaw)
        if (end != null) return ExpectedEnd(ExpectedEndKind.AT, end, Precision.MINUTE, "field:time.end", endRaw)
        return ExpectedEnd.UNKNOWN
    }

    /** A display text with "bis HH:MM Uhr"; [normText] is N1 of the text, [start] the part's stated start. */
    fun ofDisplay(normText: String, start: Long?, zone: ZoneId): ExpectedEnd {
        UNTIL_CLOCK.find(normText)?.let { m ->
            val at = clockOn(start, m.groupValues[1].toInt(), m.groupValues[2].toInt(), zone)
            if (at != null) return ExpectedEnd(ExpectedEndKind.AT, at, Precision.MINUTE, "text", m.value)
        }
        return ExpectedEnd.UNKNOWN
    }

    /** A lift or escalator: "bis 31.12.2026" (end of that day) or "bis 2030" (end of that year) in the reason. */
    fun ofDevice(reason: String?, zone: ZoneId): ExpectedEnd {
        val text = reason.orEmpty()
        UNTIL_DAY.find(text)?.let { m ->
            val day = date(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
            return ExpectedEnd(ExpectedEndKind.AT, endOfDay(day, zone), Precision.DAY, "text", m.value)
        }
        UNTIL_YEAR.find(text)?.let { m ->
            val day = date(m.groupValues[1].toInt(), 12, 31)
            return ExpectedEnd(ExpectedEndKind.AT, endOfDay(day, zone), Precision.YEAR, "text", m.value)
        }
        return ExpectedEnd.UNKNOWN
    }

    /** An ÖBB message: the open-end words in head or text, else the stated end of its period. */
    fun ofHim(flatText: String, periodEnd: Long?, endRaw: String?): ExpectedEnd {
        // The matched words are not kept: nothing of an ÖBB text goes into a field that is printed by id.
        if (CauseWords.openEnd(flatText) != null) return ExpectedEnd(ExpectedEndKind.NOT_FORESEEABLE, null, null, "text", null)
        if (periodEnd != null) return ExpectedEnd(ExpectedEndKind.AT, periodEnd, Precision.MINUTE, "field:eDate+eTime", endRaw)
        return ExpectedEnd.UNKNOWN
    }

    /**
     * The clock time [hour]:[minute] on the local day of [base]; the next day if that lies more than an
     * hour before [base]. Null without a base.
     */
    fun clockOn(base: Long?, hour: Int, minute: Int, zone: ZoneId): Long? {
        if (base == null) return null
        val day = Instant.ofEpochMilli(base).atZone(zone).toLocalDate()
        val local = day.atStartOfDay().plusHours(hour.toLong()).plusMinutes(minute.toLong())
        val at = local.atZone(zone).toInstant().toEpochMilli()
        if (at < base - Rules.HOUR) return local.plusDays(1).atZone(zone).toInstant().toEpochMilli()
        return at
    }

    /** Lenient like a calendar that carries over: the 31st of a 30-day month is the 1st of the next. */
    private fun date(year: Int, month: Int, day: Int): LocalDate =
        LocalDate.of(year, 1, 1).plusMonths(month.toLong() - 1).plusDays(day.toLong() - 1)

    private fun endOfDay(day: LocalDate, zone: ZoneId): Long = day.atTime(23, 59).atZone(zone).toInstant().toEpochMilli()
}
