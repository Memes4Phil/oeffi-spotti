package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer

/** What one poll of one source came to, as the poller saw it. */
sealed interface PollResult {
    /** A healthy answer. */
    data class Ok(val answer: SourceAnswer.Ok) : PollResult

    /** The source answered without usable data. [why] is the refusal token. */
    data class Refused(val why: String) : PollResult

    /** No HTTP answer. [why] is an exception class name. */
    data class NoAnswer(val why: String) : PollResult

    /** Nothing was sent. [why] is "gate", "clock", "store" or "offline". */
    data class Skipped(val why: String) : PollResult

    /** The caller was cancelled; a request may have been sent. */
    data object Cancelled : PollResult
}

/**
 * One poll of one source. [at] is the phone clock when the answer was read completely (or when the poll
 * was given up); every time the engine uses comes from here. [trigger] is ui, watch or work.
 */
data class PollInput(
    val source: SourceId,
    val startedAt: Long,
    val at: Long,
    val trigger: String,
    val result: PollResult,
    val httpCode: Int = 0,
    val bytes: Int = 0,
    val durationMs: Int = 0,
    val appVersion: Int = 0,
)

/** What the poller wants to know about a poll it handed in. */
data class PollSummary(val newIncidents: Int, val events: Int)

/** Called by the poller for every outcome of every source; implemented by the store. Never throws. */
interface PollSink {
    suspend fun onPoll(input: PollInput): PollSummary
}
