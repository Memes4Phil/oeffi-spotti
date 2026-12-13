package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Part
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.core.source.RawItem

/** One raw item as a member of a part. */
data class MemberState(
    val rawId: String,
    /** ROOT | FOLLOW_UP | COPY | DEVICE | MESSAGE. */
    val role: String,
    val n: Int,
    val firstSeen: Long,
    val lastSeen: Long,
    val present: Boolean,
    val contentHash: String,
)

/** A part with everything the reducer keeps about it: its miss streak, its member rows and its derived facts. */
data class PartState(
    val part: Part,
    val incidentId: String,
    val source: SourceId,
    /** Category of its raw items: stoerunglang, stoerungkurz, aufzugsinfo, fahrtreppeninfo, him. */
    val rawCategory: String,
    /** Consecutive successful polls without the part; 0 while present, held or capped. */
    val missStreak: Int,
    val members: List<MemberState>,
    val facts: PartFacts,
    /** DISPLAY: smallest time.start ever seen on a copy. HIM: earliest publication time ever seen. */
    val minStart: Long?,
    /** Id of the poll that wrote the link. */
    val linkPollId: Long,
)

/** An incident with what the reducer keeps beside the model. */
data class IncidentState(
    val incident: Incident,
    val source: SourceId,
    /** Set by a NEW or REOPENED that would notify, cleared by its ENDED. */
    val announced: Boolean = false,
    /** The material facets as stored after the last poll that derived the incident (incident rules, section 3.3). */
    val facets: Map<String, String> = emptyMap(),
    /** The last title a control-centre message gave the incident. */
    val messageTitle: String? = null,
    /** ÖBB: extId to station name; for the local database only. */
    val stationNames: Map<String, String> = emptyMap(),
    /** In a [PollDelta]: the timeline entries this poll added (the tail of incident.timeline). */
    val newTimeline: List<TimelineEntry> = emptyList(),
)

/**
 * What one poll changed; the store writes it in one transaction.
 *
 * [poll] is stored only when [PollRecord.sent] is true; a skipped or cancelled poll changes nothing but
 * [hourCounter]. [parts] and [incidents] hold every part and incident whose stored form differs from
 * before the poll, complete, so that a plain upsert is enough. [payloads] are the items behind the
 * APPEARED and CHANGED rows of [rawChanges].
 */
data class PollDelta(
    val poll: PollRecord,
    val rawChanges: List<RawChange>,
    val payloads: List<RawItem>,
    val parts: List<PartState>,
    val incidents: List<Incident>,
    val events: List<FeedEvent>,
    val sourceState: SourceState,
    val anomalies: List<Anomaly>,
    /** The counter of the hour to raise: ok, partial, refused, noAnswer, skipped or cancelled. */
    val hourCounter: String?,
    /** The same incidents as [incidents], with the reducer's own fields and the new timeline entries. */
    val incidentStates: List<IncidentState> = emptyList(),
    /** Line table entries learned or changed by this poll. */
    val lineRefs: List<LineRef> = emptyList(),
    /** Time since the previous successful poll of the source, for the largest gap of the hour; null if not a good poll or the first. */
    val okGapMs: Long? = null,
) {
    fun summary(): PollSummary = PollSummary(newIncidents = events.count { it.type == FeedType.NEW }, events = events.size)
}
