package io.github.memes4phil.oeffispotti.poll

enum class PollOutcome {
    /** No request has been sent by this process yet. */
    NONE,

    /** Healthy answer. */
    OK,

    /** The source answered without usable data; see [SourceStatus.why]. */
    REFUSED,

    /** No HTTP answer. */
    NO_ANSWER,
}

/** Last known state of one source. Times are wall-clock epoch milliseconds; 0 means "never". */
data class SourceStatus(
    /** When the last request that was really sent got its result. */
    val at: Long = 0,
    /** Class of that result. */
    val outcome: PollOutcome = PollOutcome.NONE,
    /** Short reason token for REFUSED and NO_ANSWER ("http_403", "mc_316", "SocketTimeoutException"). */
    val why: String = "",
    /** Item count of the last healthy answer. */
    val items: Int = 0,
    /** When the last healthy answer arrived. */
    val lastOkAt: Long = 0,
    /** Earliest time the rate gate allows the next request. */
    val nextAllowedAt: Long = 0,
)

data class PollStatus(val wl: SourceStatus, val oebb: SourceStatus)

/** Result of one [Poller.pollOnce]. [newIds] counts ids that raised an alert in this poll. */
data class TickResult(
    val at: Long,
    /** False when the poll was skipped because no validated network was available. */
    val online: Boolean,
    val wl: SourceStatus,
    val oebb: SourceStatus,
    val newIds: Int,
)

/** One gated call as it goes into the evidence log. */
data class HttpLine(
    val key: String,
    /** ok, refused, failed, skip or cancel. */
    val out: String,
    val why: String,
    val waitMs: Long,
    val durMs: Long,
    val startUp: Long,
    val endUp: Long,
    val code: Int,
    val bytes: Int,
    val items: Int,
    val newIds: Int,
    val fails: Int,
    val nextWall: Long,
) {
    companion object {
        fun of(key: String, call: Gated<*>, clock: Clock, items: Int = 0, newIds: Int = 0): HttpLine {
            var out = "cancel"
            var why = ""
            var code = 0
            var bytes = 0
            when (val o = call.outcome) {
                is Outcome.Ok -> {
                    out = "ok"
                    code = (o.value as? Fetched)?.code ?: 200
                    bytes = (o.value as? Fetched)?.bytes ?: 0
                }
                is Outcome.Refused -> {
                    out = "refused"
                    why = o.why
                    code = o.code
                    bytes = o.bytes
                }
                is Outcome.Failed -> {
                    out = "failed"
                    why = o.why
                }
                is Outcome.Skipped -> {
                    out = "skip"
                    why = o.why
                }
                Outcome.Cancelled -> Unit
            }
            return HttpLine(
                key, out, why, call.waitMs, call.endUp - call.startUp, call.startUp, call.endUp,
                code, bytes, items, newIds, call.fails,
                nextWall = clock.wall() + (call.nextUp - clock.elapsed()).coerceAtLeast(0),
            )
        }
    }
}

/** What the poller reports. The app writes evidence, raw files and notifications; tests record the calls. */
interface PollEvents {
    fun http(line: HttpLine) {}

    /** Posts the alerts for [fresh]. Returns the wall time of posting, or 0 when nothing was posted. */
    fun alert(src: Source, fresh: List<Item>): Long = 0

    /** New ids (or the seed) of a healthy answer. [ids] never holds text. */
    fun change(src: String, ids: List<String>, count: Int, gone: Int, seed: Boolean, notifiedAt: Long) {}

    /** A response body worth keeping: [tag] is seed, change, gone or refused_<why>. */
    fun raw(src: String, tag: String, body: String) {}

    fun error(where: String, e: Throwable) {}
}
