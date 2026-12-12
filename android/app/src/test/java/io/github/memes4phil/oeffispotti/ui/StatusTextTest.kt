package io.github.memes4phil.oeffispotti.ui

import io.github.memes4phil.oeffispotti.poll.PollOutcome
import io.github.memes4phil.oeffispotti.poll.SourceStatus
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusTextTest {
    private val now = LocalDateTime.parse("2027-01-15T10:15:30").atZone(ZoneId.of("Europe/Vienna")).toInstant().toEpochMilli()

    @Test
    fun onlyRecentHealthyDataReadsAsFine() {
        assertEquals(SourceHealth.NO_DATA_YET, StatusText.health(SourceStatus(), now))
        assertEquals(SourceHealth.FRESH, StatusText.health(SourceStatus(now - 30_000, PollOutcome.OK, items = 3, lastOkAt = now - 30_000), now))
        assertEquals(SourceHealth.STALE, StatusText.health(SourceStatus(now - 600_000, PollOutcome.OK, lastOkAt = now - 600_000), now))
        assertEquals(SourceHealth.STALE, StatusText.health(SourceStatus(now, PollOutcome.OK, lastOkAt = 0), now))
        assertEquals(SourceHealth.REFUSED, StatusText.health(SourceStatus(now, PollOutcome.REFUSED, "http_403", lastOkAt = now - 1_000), now))
        assertEquals(SourceHealth.NO_ANSWER, StatusText.health(SourceStatus(now, PollOutcome.NO_ANSWER, "x"), now))
    }

    @Test
    fun timesAreViennaWallTime() {
        assertEquals("10:15:30", StatusText.time(now, now))
        assertEquals("14.01. 23:59:00", StatusText.time(now - (10 * 3600 + 16 * 60 + 30) * 1_000L, now))
        assertEquals("10:15", StatusText.minute(now))
        assertEquals("07:05", StatusText.minuteOfDay(425))
        assertEquals("00:00", StatusText.minuteOfDay(0))
    }
}
