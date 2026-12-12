package io.github.memes4phil.oeffispotti.ui

import io.github.memes4phil.oeffispotti.poll.PollOutcome
import io.github.memes4phil.oeffispotti.poll.SourceStatus
import io.github.memes4phil.oeffispotti.watch.Windows
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How a source reads on the screen. Only [FRESH] is shown as fine. */
enum class SourceHealth {
    /** No answer has arrived in this process yet. */
    NO_DATA_YET,

    /** The last request got a healthy answer, and that answer is recent. */
    FRESH,

    /** The last request got a healthy answer, but it is older than [StatusText.FRESH_MS]. */
    STALE,

    /** The source answered without usable data. */
    REFUSED,

    /** The last request got no HTTP answer. */
    NO_ANSWER,
}

/** Pure helpers behind the status card, free of Android so that they are unit-tested. */
object StatusText {
    /** Same limit as the status notification: older healthy data no longer counts as current. */
    const val FRESH_MS = 150_000L

    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(Windows.ZONE)
    private val MINUTE = DateTimeFormatter.ofPattern("HH:mm").withZone(Windows.ZONE)
    private val DAY_TIME = DateTimeFormatter.ofPattern("dd.MM. HH:mm:ss").withZone(Windows.ZONE)

    fun health(status: SourceStatus, now: Long): SourceHealth = when (status.outcome) {
        PollOutcome.NONE -> SourceHealth.NO_DATA_YET
        PollOutcome.OK -> if (status.lastOkAt > 0 && now - status.lastOkAt <= FRESH_MS) SourceHealth.FRESH else SourceHealth.STALE
        PollOutcome.REFUSED -> SourceHealth.REFUSED
        PollOutcome.NO_ANSWER -> SourceHealth.NO_ANSWER
    }

    /** Vienna time with seconds; the date is added when [ms] is not on the same Vienna day as [now]. */
    fun time(ms: Long, now: Long): String {
        val at = Instant.ofEpochMilli(ms)
        val sameDay = at.atZone(Windows.ZONE).toLocalDate() == Instant.ofEpochMilli(now).atZone(Windows.ZONE).toLocalDate()
        return if (sameDay) TIME.format(at) else DAY_TIME.format(at)
    }

    /** Vienna wall time HH:mm of an epoch stamp. */
    fun minute(ms: Long): String = MINUTE.format(Instant.ofEpochMilli(ms))

    /** HH:mm of a minute of the day (0..1439). */
    fun minuteOfDay(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
}
