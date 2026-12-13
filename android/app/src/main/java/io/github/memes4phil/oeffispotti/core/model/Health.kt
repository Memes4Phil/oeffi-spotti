package io.github.memes4phil.oeffispotti.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The two polled sources. [token] is the name used in logs, keys and JSON ("wl", "oebb"). */
@Serializable
enum class SourceId(val token: String) {
    @SerialName("wl")
    WL("wl"),

    @SerialName("oebb")
    OEBB("oebb"),
    ;

    val operator: Operator get() = if (this == WL) Operator.WL else Operator.OEBB

    companion object {
        fun ofToken(token: String): SourceId? = entries.firstOrNull { it.token == token }
    }
}

/**
 * Class of one poll. OK, PARTIAL, REFUSED and NO_ANSWER are requests that were really sent and are
 * stored as poll rows; SKIPPED and CANCELLED are only counted per hour.
 */
enum class PollOutcomeKind { OK, PARTIAL, REFUSED, NO_ANSWER, SKIPPED, CANCELLED }

/**
 * One poll as it is logged. The engine numbers every poll it is given, also a skipped or cancelled one
 * that is not stored (see [sent]): ids of stored rows are ascending and may have gaps.
 */
@Serializable
data class PollRecord(
    val id: Long,
    val source: SourceId,
    val startedAt: Long,
    val at: Long,
    /** ui | watch | work. */
    val trigger: String,
    val outcome: PollOutcomeKind,
    /** Token only: "", mc_316, http_403, non_json, SocketTimeoutException, cap, held:fahrtreppeninfo. */
    val why: String,
    val httpCode: Int,
    val bytes: Int,
    val durationMs: Int,
    /** Items delivered by a healthy answer (a held category delivers none). */
    val itemCount: Int?,
    /** Items the adapter had to skip (no name, repeated name). */
    val skippedItems: Int,
    /** Hash over the sorted content hashes of the delivered items. */
    val itemsHash: String?,
    val serverTime: Long?,
    /** True when an item appeared, changed or went. */
    val changed: Boolean,
    val rulesVersion: Int,
    val appVersion: Int,
) {
    /** True for a request that was really sent: only these are stored as poll rows. */
    val sent: Boolean get() = outcome != PollOutcomeKind.SKIPPED && outcome != PollOutcomeKind.CANCELLED
}

enum class ChangeKind { APPEARED, CHANGED, GONE, SEEN }

/** One row of the append-only log. SEEN is written only by a capped answer, which proves presence alone. */
@Serializable
data class RawChange(
    val pollId: Long,
    val source: SourceId,
    val rawId: String,
    val change: ChangeKind,
    /** Null for GONE. */
    val contentHash: String?,
)

/** The current picture of one source. */
@Serializable
data class SourceState(
    val source: SourceId,
    /** True after the first successful poll (the baseline). */
    val seeded: Boolean = false,
    /** When the last request that was really sent got its result. */
    val lastAttemptAt: Long? = null,
    val lastOkAt: Long? = null,
    /** Class of the last request that was really sent; null before the first one. */
    val outcome: PollOutcomeKind? = null,
    val why: String = "",
    val consecutiveFails: Int = 0,
    val down: Boolean = false,
    val lastItemCount: Int = 0,
    val lastItemsHash: String? = null,
    /** Items per category in the last poll that was believed (guard G1). */
    val prevCounts: Map<String, Int> = emptyMap(),
    /** Consecutive empty polls per category (guard G1). */
    val holds: Map<String, Int> = emptyMap(),
    val rulesVersion: Int = 0,
)

/** Something unexpected in an answer. Ids and codes only, never text. [pollId] is set by the engine. */
@Serializable
data class Anomaly(
    val source: SourceId,
    val rawId: String?,
    val code: String,
    val pollId: Long = 0,
)
