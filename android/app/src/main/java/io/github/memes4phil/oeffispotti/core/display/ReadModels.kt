package io.github.memes4phil.oeffispotti.core.display

import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.Status

// What the screens read. Built by pure functions from stored incidents and events.

/** NOW: unplanned. PLANNED: works, not long-running. FACILITIES: lifts and escalators. LONG_RUNNING: pinned works. */
enum class SectionId { NOW, PLANNED, FACILITIES, LONG_RUNNING }

data class BoardModel(
    val asOf: Long,
    /** Always the four sections, in the order of [SectionId]. */
    val sections: List<BoardSection>,
    val lineStatus: List<LineStatus>,
    /** Incidents that are stored but shown in no section (ÖBB messages outside Vienna). */
    val hiddenCount: Int,
    /** True only when every source is fresh; an empty board may say "all clear" only then. */
    val allFresh: Boolean,
)

data class BoardSection(
    val id: SectionId,
    val incidentCount: Int,
    val rows: List<BoardRow>,
    /** Only for FACILITIES, whose [rows] are empty. */
    val stations: List<StationGroup>,
)

/** One row of the board: one incident, or several whose display texts are the same (see [incidentIds]). */
data class BoardRow(
    val rowId: String,
    val incidentIds: List<String>,
    val operator: Operator,
    val kind: Kind,
    val lines: List<LineRef>,
    val title: String,
    val severity: Severity,
    val effect: Effect,
    val effectRule: String?,
    val status: Status,
    val scope: Scope,
    /** The stated start; null when the source gives none (lifts, escalators). */
    val since: Long?,
    val expectedEnd: ExpectedEnd,
    val displayUntil: Long?,
    val stopCount: Int,
    val firstSeenKind: FirstSeenKind,
    /** The Wiener Linien numbers (StopID) of all these stops, also of those without a known name. */
    val stops: List<Int> = emptyList(),
)

/** The lifts and escalators of one station. [station] is the station name, or an ÖBB station id without a known name. */
data class StationGroup(val station: String, val operator: Operator, val lifts: List<BoardRow>, val escalators: List<BoardRow>)

/** The status board: one chip per affected line. */
data class LineStatus(val line: LineRef, val worst: Severity, val incidentIds: List<String>)

/** ALL leaves out HIDDEN and escalators; FACILITIES shows lifts and escalators. See [FeedView.matches]. */
enum class FeedFilter { ALL, DISRUPTIONS, PLANNED, FACILITIES }

/** One row of the feed: one event, or several lift and escalator events of one poll ([count] > 1). */
data class FeedRow(
    val eventIds: List<Long>,
    val at: Long,
    val type: FeedType,
    val audience: Audience,
    val incidentId: String?,
    val operator: Operator?,
    /** The source of the events; also for the rows of the source itself (first check, down, back). */
    val source: SourceId,
    val kind: Kind?,
    val lines: List<String>,
    val title: String?,
    val severity: Severity?,
    val catchUp: Boolean,
    /** Catch-up rows: the incident appeared between these two polls; the exact time is unknown. */
    val seenBetween: Pair<Long, Long>?,
    val facets: List<String>,
    val endedBetween: Pair<Long, Long>?,
    val evidence: EndEvidence?,
    val count: Int,
)

/** The timeline and the four timestamps are in the incident. */
data class IncidentDetail(val incident: Incident, val events: List<FeedEvent>, val stationNames: Map<String, String>)

/** One hour of polls of one source. */
data class HealthHour(
    val hourStart: Long,
    val ok: Int,
    val partial: Int,
    val refused: Int,
    val noAnswer: Int,
    val skipped: Int,
    val cancelled: Int,
    val maxOkGapMs: Long,
)

/**
 * The current picture of one source. Times are 0 for "never". [outcome] is OK, PARTIAL, REFUSED,
 * NO_ANSWER or NONE; [partial] names what a PARTIAL answer lacks: held categories, or "cap".
 */
data class SourceHealth(
    val source: SourceId,
    val lastAttemptAt: Long,
    val lastOkAt: Long,
    val outcome: String,
    val why: String,
    val consecutiveFails: Int,
    val down: Boolean,
    val partial: List<String>,
    val itemCount: Int,
    val nextAllowedAt: Long,
    val lastHours: List<HealthHour>,
)

/**
 * The health of a source as the screens read it, from the stored state of the source. [nextAllowedAt]
 * comes from the rate gate, [lastHours] from the hourly counters.
 */
fun SourceState.toHealth(nextAllowedAt: Long, lastHours: List<HealthHour> = emptyList()): SourceHealth = SourceHealth(
    source = source,
    lastAttemptAt = lastAttemptAt ?: 0,
    lastOkAt = lastOkAt ?: 0,
    outcome = outcome?.name ?: "NONE",
    why = why,
    consecutiveFails = consecutiveFails,
    down = down,
    partial = when {
        outcome != PollOutcomeKind.PARTIAL -> emptyList()
        why.startsWith("held:") -> why.removePrefix("held:").split(',').filter { it.isNotEmpty() }
        else -> listOf(why)
    },
    itemCount = lastItemCount,
    nextAllowedAt = nextAllowedAt,
    lastHours = lastHours,
)
