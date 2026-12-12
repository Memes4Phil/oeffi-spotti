package io.github.memes4phil.oeffispotti.poll

/** Result class of one gated call. The gate picks its pause from the class alone. */
sealed interface Outcome<out T> {
    /** The source answered and the answer is healthy. */
    data class Ok<T>(val value: T) : Outcome<T>

    /**
     * The source answered, but not with usable data (HTTP error, error code in the body, not JSON).
     * [why] is a short token without source text. [body] is kept only so that it can be recorded.
     */
    data class Refused(
        val why: String,
        val code: Int = 0,
        val bytes: Int = 0,
        val body: String? = null,
    ) : Outcome<Nothing>

    /** No HTTP answer: timeout, no route, connection reset. [why] is an exception class name. */
    data class Failed(val why: String, val timeout: Boolean = false) : Outcome<Nothing>

    /** Nothing was sent. [why] is "gate" (not open within the allowed wait), "clock" or "store". */
    data class Skipped(val waitMs: Long, val why: String = "gate") : Outcome<Nothing>

    /** The caller was cancelled after the gate had opened. A request may have been sent. */
    data object Cancelled : Outcome<Nothing>
}

/** What the gate did for one call. Times are [Clock.elapsed] values. */
data class Gated<out T>(
    val outcome: Outcome<T>,
    /** Time spent waiting for the gate; for a skipped call the time the gate would have stayed closed. */
    val waitMs: Long,
    /** Start and end of the guarded block; both 0 when nothing was sent. */
    val startUp: Long,
    val endUp: Long,
    /** Consecutive failures after this call. */
    val fails: Int,
    /** Earliest start of the next call on this gate. */
    val nextUp: Long,
)
