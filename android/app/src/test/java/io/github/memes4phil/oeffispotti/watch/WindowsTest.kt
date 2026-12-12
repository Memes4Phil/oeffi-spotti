package io.github.memes4phil.oeffispotti.watch

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Window arithmetic in Europe/Vienna. All windows here are synthetic test values. */
class WindowsTest {
    /** A Vienna wall time; only for times that exist exactly once. */
    private fun vienna(local: String): Instant = LocalDateTime.parse(local).atZone(Windows.ZONE).toInstant()

    private fun utc(text: String): Instant = Instant.parse(text)

    private fun w(start: String, end: String) = Window(minutes(start), minutes(end))

    private fun minutes(hhmm: String): Int = hhmm.substring(0, 2).toInt() * 60 + hhmm.substring(3, 5).toInt()

    // --- the active window ----------------------------------------------------------------------

    @Test
    fun activeWindowIsHalfOpen() {
        val windows = listOf(w("10:00", "11:30"))
        assertNull(Windows.currentEnd(windows, vienna("2027-01-15T09:59:59")))
        assertEquals(vienna("2027-01-15T11:30"), Windows.currentEnd(windows, vienna("2027-01-15T10:00")))
        assertEquals(vienna("2027-01-15T11:30"), Windows.currentEnd(windows, vienna("2027-01-15T11:29:59")))
        assertNull(Windows.currentEnd(windows, vienna("2027-01-15T11:30")))
    }

    @Test
    fun nextStartIsStrictlyInTheFuture() {
        val windows = listOf(w("10:00", "11:30"))
        assertEquals(vienna("2027-01-15T10:00"), Windows.nextStartAfter(windows, vienna("2027-01-15T06:00")))
        assertEquals(vienna("2027-01-16T10:00"), Windows.nextStartAfter(windows, vienna("2027-01-15T10:00")))
        assertEquals(vienna("2027-01-16T10:00"), Windows.nextStartAfter(windows, vienna("2027-01-15T10:30")))
        assertNull(Windows.nextStartAfter(emptyList(), vienna("2027-01-15T10:30")))
    }

    @Test
    fun activeUntilTakesTheLaterOfWindowAndManualAndHonoursSuppression() {
        val windows = listOf(w("10:00", "11:30"))
        val now = vienna("2027-01-15T10:30")
        val windowEnd = vienna("2027-01-15T11:30")
        val later = vienna("2027-01-15T12:30").toEpochMilli()
        val earlier = vienna("2027-01-15T11:00").toEpochMilli()

        assertEquals(windowEnd, Windows.activeUntil(windows, 0, 0, now))
        assertEquals(Instant.ofEpochMilli(later), Windows.activeUntil(windows, later, 0, now))
        assertEquals(windowEnd, Windows.activeUntil(windows, earlier, 0, now))
        assertEquals(Instant.ofEpochMilli(later), Windows.activeUntil(emptyList(), later, 0, now))
        assertNull(Windows.activeUntil(windows, 0, windowEnd.toEpochMilli(), now))
        assertNull(Windows.activeUntil(emptyList(), now.toEpochMilli(), 0, now))
        assertNull(Windows.activeUntil(emptyList(), 0, 0, now))
    }

    @Test
    fun startEqualToEndIsNoWindow() {
        val windows = listOf(w("10:00", "10:00"))
        assertNull(Windows.currentEnd(windows, vienna("2027-01-15T10:00")))
        assertNull(Windows.nextStartAfter(windows, vienna("2027-01-15T09:00")))
    }

    // --- crossing midnight ----------------------------------------------------------------------

    @Test
    fun endBeforeStartCrossesMidnight() {
        val windows = listOf(w("23:00", "01:00"))
        assertEquals(vienna("2027-01-16T01:00"), Windows.currentEnd(windows, vienna("2027-01-15T23:30")))
        // Shortly after midnight the window that started yesterday is still running.
        assertEquals(vienna("2027-01-15T01:00"), Windows.currentEnd(windows, vienna("2027-01-15T00:30")))
        assertNull(Windows.currentEnd(windows, vienna("2027-01-15T01:00")))
        assertEquals(vienna("2027-01-15T23:00"), Windows.nextStartAfter(windows, vienna("2027-01-15T01:00")))
    }

    // --- merging --------------------------------------------------------------------------------

    @Test
    fun windowsUnderTenMinutesApartAreOneSession() {
        val windows = listOf(w("10:00", "10:30"), w("10:39", "11:00"))
        assertEquals(vienna("2027-01-15T11:00"), Windows.currentEnd(windows, vienna("2027-01-15T10:35")))
        assertEquals(vienna("2027-01-15T11:00"), Windows.currentEnd(windows, vienna("2027-01-15T10:10")))
        assertEquals(vienna("2027-01-15T10:00"), Windows.nextStartAfter(windows, vienna("2027-01-15T09:00")))
        // The second start is merged away: no separate alarm at 10:39.
        assertEquals(vienna("2027-01-16T10:00"), Windows.nextStartAfter(windows, vienna("2027-01-15T10:00")))
    }

    @Test
    fun windowsTenMinutesApartStaySeparate() {
        val windows = listOf(w("10:40", "11:00"), w("10:00", "10:30"))
        assertNull(Windows.currentEnd(windows, vienna("2027-01-15T10:35")))
        assertEquals(vienna("2027-01-15T10:30"), Windows.currentEnd(windows, vienna("2027-01-15T10:10")))
        assertEquals(vienna("2027-01-15T10:40"), Windows.nextStartAfter(windows, vienna("2027-01-15T10:35")))
    }

    @Test
    fun overlappingWindowsMerge() {
        val windows = listOf(w("10:00", "11:00"), w("10:30", "11:40"))
        assertEquals(vienna("2027-01-15T11:40"), Windows.currentEnd(windows, vienna("2027-01-15T10:45")))
    }

    @Test
    fun windowEndingNearMidnightMergesWithOneStartingAfterIt() {
        val windows = listOf(w("23:00", "23:55"), w("00:02", "00:30"))
        assertEquals(vienna("2027-01-16T00:30"), Windows.currentEnd(windows, vienna("2027-01-15T23:30")))
    }

    // --- daylight saving, spring: 2027-03-28 02:00 CET -> 03:00 CEST ------------------------------

    @Test
    fun springForwardWindowAcrossTheGapIsOneHourShorter() {
        val windows = listOf(w("01:30", "03:30"))
        val start = Windows.nextStartAfter(windows, utc("2027-03-27T23:00:00Z"))
        assertEquals(utc("2027-03-28T00:30:00Z"), start) // 01:30 CET
        val end = Windows.currentEnd(windows, utc("2027-03-28T00:45:00Z"))
        assertEquals(utc("2027-03-28T01:30:00Z"), end) // 03:30 CEST
        assertEquals(Duration.ofHours(1), Duration.between(start, end))
    }

    @Test
    fun springForwardWindowInsideTheGapMovesAfterIt() {
        // 02:00-02:30 does not exist that night; java.time moves both ends forward by the gap.
        val windows = listOf(w("02:00", "02:30"))
        assertEquals(utc("2027-03-28T01:00:00Z"), Windows.nextStartAfter(windows, utc("2027-03-27T22:00:00Z")))
        assertEquals(utc("2027-03-28T01:30:00Z"), Windows.currentEnd(windows, utc("2027-03-28T01:15:00Z")))
    }

    @Test
    fun springForwardDailyWindowKeepsItsWallTime() {
        val windows = listOf(w("10:00", "11:30"))
        assertEquals(utc("2027-03-27T09:00:00Z"), Windows.nextStartAfter(windows, utc("2027-03-27T06:00:00Z")))
        assertEquals(utc("2027-03-28T08:00:00Z"), Windows.nextStartAfter(windows, utc("2027-03-27T12:00:00Z")))
    }

    @Test
    fun springForwardOvernightWindowIsSevenHours() {
        val windows = listOf(w("22:00", "06:00"))
        assertEquals(utc("2027-03-28T04:00:00Z"), Windows.currentEnd(windows, utc("2027-03-28T02:00:00Z")))
        assertEquals(utc("2027-03-27T21:00:00Z"), Windows.nextStartAfter(windows, utc("2027-03-27T12:00:00Z")))
    }

    // --- daylight saving, autumn: 2027-10-31 03:00 CEST -> 02:00 CET -----------------------------

    @Test
    fun fallBackWindowAcrossTheRepeatedHourIsOneHourLonger() {
        val windows = listOf(w("02:00", "03:00"))
        val start = Windows.nextStartAfter(windows, utc("2027-10-30T22:00:00Z"))
        assertEquals(utc("2027-10-31T00:00:00Z"), start) // first 02:00, CEST
        // Both passes through 02:30 are inside the window, and it ends at 03:00 CET.
        assertEquals(utc("2027-10-31T02:00:00Z"), Windows.currentEnd(windows, utc("2027-10-31T00:30:00Z")))
        assertEquals(utc("2027-10-31T02:00:00Z"), Windows.currentEnd(windows, utc("2027-10-31T01:30:00Z")))
        assertNull(Windows.currentEnd(windows, utc("2027-10-31T02:00:00Z")))
    }

    @Test
    fun fallBackDailyWindowKeepsItsWallTime() {
        val windows = listOf(w("10:00", "11:30"))
        assertEquals(utc("2027-10-30T08:00:00Z"), Windows.nextStartAfter(windows, utc("2027-10-30T06:00:00Z")))
        assertEquals(utc("2027-10-31T09:00:00Z"), Windows.nextStartAfter(windows, utc("2027-10-30T12:00:00Z")))
        assertEquals(utc("2027-10-31T10:30:00Z"), Windows.currentEnd(windows, utc("2027-10-31T09:30:00Z")))
    }

    @Test
    fun fallBackOvernightWindowIsNineHours() {
        val windows = listOf(w("22:00", "06:00"))
        val start = Windows.nextStartAfter(windows, utc("2027-10-30T12:00:00Z"))
        assertEquals(utc("2027-10-30T20:00:00Z"), start)
        val end = Windows.currentEnd(windows, utc("2027-10-31T03:00:00Z"))
        assertEquals(utc("2027-10-31T05:00:00Z"), end)
        assertEquals(Duration.ofHours(9), Duration.between(start, end))
    }

    // --- "start in N minutes for M minutes" -----------------------------------------------------

    @Test
    fun fromNowRoundsUpToTheNextFullMinute() {
        val now = vienna("2027-01-15T10:15:30")
        assertEquals(w("10:19", "11:49"), Windows.fromNow(3, 90, now))
        assertEquals(w("10:15", "10:45"), Windows.fromNow(0, 30, now))
        assertEquals(vienna("2027-01-15T10:45"), Windows.currentEnd(listOf(Windows.fromNow(0, 30, now)), now))
    }

    @Test
    fun fromNowWrapsPastMidnight() {
        val now = vienna("2027-01-15T23:50")
        val window = Windows.fromNow(5, 30, now)
        assertEquals(w("23:55", "00:25"), window)
        assertEquals(vienna("2027-01-16T00:25"), Windows.currentEnd(listOf(window), vienna("2027-01-16T00:10")))
    }
}
