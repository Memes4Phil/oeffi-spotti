package io.github.memes4phil.oeffispotti.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

enum class FeedType { NEW, UPDATED, ENDED, REOPENED, STARTED, MISSED, BASELINE, SOURCE_DOWN, SOURCE_BACK }

/**
 * Who should see an event without asking for it. HIDDEN: scope ELSEWHERE. MAIN: disruptions, and the
 * start and end of long-running local works. SYSTEM: baseline and source health. QUIET: everything else.
 */
enum class Audience { MAIN, QUIET, SYSTEM, HIDDEN }

/**
 * One row of the feed. Never edited after it was written, except [notifiedAt].
 *
 * [detail] by type, exactly as it is written to JSON (instants are ISO strings with milliseconds and offset):
 * NEW `lagMs`, `pollGapMs`; UPDATED `facets`, `from`, `to`; ENDED `evidence`, `endedBetween`, `statedEnd`;
 * MISSED `statedEnd`; BASELINE `incidents`, `rawItems`; SOURCE_DOWN `why`, `fails`; otherwise empty.
 */
@Serializable
data class FeedEvent(
    val id: Long,
    val at: Long,
    val pollId: Long,
    val type: FeedType,
    val source: SourceId,
    val incidentId: String?,
    val kind: Kind?,
    val category: Category?,
    val severity: Severity?,
    val audience: Audience,
    val catchUp: Boolean,
    /** Computed and stored although alerts are off. */
    val wouldNotify: Boolean,
    val notifiedAt: Long?,
    val title: String?,
    /** Line names as they were at that moment. */
    val lines: List<String>,
    val detail: JsonObject,
)
