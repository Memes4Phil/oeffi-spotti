package io.github.memes4phil.oeffispotti.watch

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A daily watch window in Europe/Vienna wall time, in minutes after midnight (0..1439).
 * An end at or before the start is on the next day. Start equal to end means "no window".
 */
data class Window(val startMin: Int, val endMin: Int) {
    init {
        require(startMin in 0..1439 && endMin in 0..1439) { "minutes of day expected" }
    }
}

/** Pure window arithmetic. java.time resolves daylight-saving gaps and overlaps. */
object Windows {
    val ZONE: ZoneId = ZoneId.of("Europe/Vienna")

    /** Windows closer than this are one session: Doze allows one while-idle alarm per nine minutes. */
    private const val MERGE_GAP_MS = 10 * 60_000L

    /** End of the merged window that contains [now], or null outside every window. */
    fun currentEnd(windows: List<Window>, now: Instant): Instant? {
        val t = now.toEpochMilli()
        return intervals(windows, now).firstOrNull { t >= it[0] && t < it[1] }?.let { Instant.ofEpochMilli(it[1]) }
    }

    /** The next window start strictly after [now], or null without windows. */
    fun nextStartAfter(windows: List<Window>, now: Instant): Instant? {
        val t = now.toEpochMilli()
        return intervals(windows, now).firstOrNull { it[0] > t }?.let { Instant.ofEpochMilli(it[0]) }
    }

    /**
     * Until when a watch session is wanted at [now]: the later of the current window end and
     * [manualUntilMs]. Null when neither applies or while [suppressedUntilMs] lies ahead.
     * Both stamps are epoch milliseconds, 0 for "none".
     */
    fun activeUntil(windows: List<Window>, manualUntilMs: Long, suppressedUntilMs: Long, now: Instant): Instant? {
        val t = now.toEpochMilli()
        if (t < suppressedUntilMs) return null
        val until = maxOf(currentEnd(windows, now)?.toEpochMilli() ?: 0L, manualUntilMs)
        return if (until > t) Instant.ofEpochMilli(until) else null
    }

    /** A window that starts [startInMin] minutes after [now] and lasts [forMin] minutes (1..1439). */
    fun fromNow(startInMin: Int, forMin: Int, now: Instant): Window {
        val local = now.atZone(ZONE).toLocalTime()
        // "In 0 minutes" must already be running; later starts are rounded up to a full minute.
        val roundUp = if (startInMin > 0 && (local.second > 0 || local.nano > 0)) 1 else 0
        val start = (local.hour * 60 + local.minute + roundUp + startInMin.coerceAtLeast(0)) % DAY_MIN
        return Window(start, (start + forMin.coerceIn(1, DAY_MIN - 1)) % DAY_MIN)
    }

    /** Merged [start, end) pairs in epoch ms from yesterday to the day after tomorrow, sorted. */
    internal fun intervals(windows: List<Window>, now: Instant): List<LongArray> {
        val today = now.atZone(ZONE).toLocalDate()
        val raw = ArrayList<LongArray>()
        for (window in windows) {
            if (window.startMin == window.endMin) continue
            for (offset in -1L..2L) {
                val day = today.plusDays(offset)
                val start = at(day, window.startMin)
                val end = at(if (window.endMin > window.startMin) day else day.plusDays(1), window.endMin)
                if (end > start) raw += longArrayOf(start, end)
            }
        }
        raw.sortBy { it[0] }
        val merged = ArrayList<LongArray>()
        for (interval in raw) {
            val last = merged.lastOrNull()
            if (last != null && interval[0] - last[1] < MERGE_GAP_MS) {
                last[1] = maxOf(last[1], interval[1])
            } else {
                merged += interval
            }
        }
        return merged
    }

    private fun at(day: LocalDate, minuteOfDay: Int): Long =
        day.atTime(minuteOfDay / 60, minuteOfDay % 60).atZone(ZONE).toInstant().toEpochMilli()

    private const val DAY_MIN = 24 * 60
}
