package io.github.memes4phil.oeffispotti.store.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// The tables of incident rules, section 6. Enums are stored by name, JSON as text, instants as epoch
// milliseconds. Every row is plain data; the conversion lives in store/Mapping.kt.

/** One request that was really sent. The id is the engine's poll id (ascending, with gaps). */
@Entity(tableName = "poll", indices = [Index("source", "at")])
data class PollRow(
    @PrimaryKey val id: Long,
    val source: String,
    val startedAt: Long,
    val at: Long,
    /** ui | watch | work. */
    val trigger: String,
    /** OK, PARTIAL, REFUSED, NO_ANSWER. */
    val outcome: String,
    /** Token only. */
    val why: String,
    val httpCode: Int,
    val bytes: Int,
    val durationMs: Int,
    val itemCount: Int?,
    val skippedItems: Int,
    val itemsHash: String?,
    val serverTime: Long?,
    val changed: Boolean,
    val rulesVersion: Int,
    val appVersion: Int,
)

/** The append-only log: one row per appeared, changed, gone (or, capped, seen) item. */
@Entity(tableName = "raw_change", indices = [Index("source", "rawId", "id"), Index("pollId")])
data class RawChangeRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pollId: Long,
    val source: String,
    val rawId: String,
    /** APPEARED, CHANGED, GONE, SEEN. */
    val change: String,
    val contentHash: String?,
)

/** A raw item as the source wrote it (ÖBB: denormalized), stored once per content. */
@Entity(tableName = "raw_payload")
data class RawPayloadRow(
    @PrimaryKey val contentHash: String,
    val source: String,
    val category: String,
    val json: String,
    val firstPollId: Long,
    val lastUsedAt: Long,
)

/** One part (section 1): its lifecycle columns, its link, and its derived facts as JSON. */
@Entity(tableName = "part", indices = [Index("source", "open"), Index("key"), Index("incidentId")])
data class PartRow(
    @PrimaryKey val id: String,
    val key: String,
    val incidentId: String,
    val source: String,
    val type: String,
    val rawCategory: String,
    val open: Boolean,
    val missStreak: Int,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val firstAbsentAt: Long?,
    val endedAt: Long?,
    val endEvidence: String?,
    val statedEndAt: Long?,
    val minStartAt: Long?,
    val linkRule: String,
    val linkPollId: Long,
    /** Time of the poll that wrote the link (Link.pollAt). */
    val linkAt: Long,
    val linkEvidenceJson: String?,
    val factsJson: String,
    val rulesVersion: Int,
)

/** One raw item as a member of a part. */
@Entity(tableName = "part_member", primaryKeys = ["partId", "rawId"], indices = [Index("rawId")])
data class PartMemberRow(
    val partId: String,
    val rawId: String,
    val role: String,
    val n: Int,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val present: Boolean,
    val contentHash: String,
)

/**
 * One incident without its lists: lines and places have their own tables, the timeline too, and the
 * parts are the part rows that name it.
 */
@Entity(
    tableName = "incident",
    indices = [Index("status", "category"), Index("source", "status"), Index("firstSeenAt"), Index("resolvedAt")],
)
data class IncidentRow(
    @PrimaryKey val id: String,
    val key: String,
    val source: String,
    val kind: String,
    val category: String,
    val status: String,
    val longRunning: Boolean,
    val scope: String,
    val cause: String,
    val causeRawJson: String?,
    val effect: String,
    val effectRule: String?,
    val severity: String,
    val title: String,
    val textTitle: String?,
    val textBody: String?,
    val headRawId: String,
    val followUp: Int,
    val statedStartAt: Long?,
    /** activePeriod.end. */
    val periodEndAt: Long?,
    val sourceCreatedAt: Long?,
    val firstSeenAt: Long,
    val firstSeenKind: String,
    val previousOkPollAt: Long?,
    val notifiedAt: Long?,
    /** end.lastSeen while resolved; otherwise the latest sight of any part. */
    val lastSeenAt: Long,
    val expectedEndKind: String,
    val expectedEndAt: Long?,
    val expectedEndPrecision: String?,
    val expectedEndFrom: String?,
    val expectedEndRaw: String?,
    val displayUntilAt: Long?,
    /** end.confirmedAt; null while not resolved. */
    val resolvedAt: Long?,
    val firstAbsentAt: Long?,
    val statedEndAt: Long?,
    val endEvidence: String?,
    val announced: Boolean,
    val facetsJson: String,
    val extraJson: String,
    /** The last title a control-centre message gave the incident (reducer state). */
    val messageTitle: String?,
    val rulesVersion: Int,
)

@Entity(tableName = "incident_line", primaryKeys = ["incidentId", "lineName"], indices = [Index("lineName")])
data class IncidentLineRow(
    val incidentId: String,
    val lineName: String,
    val lineId: Int?,
    val type: String?,
)

/** A Wiener Linien stop or an ÖBB station of an incident. [ord] keeps the order of the source. */
@Entity(
    tableName = "incident_place",
    primaryKeys = ["incidentId", "placeKind", "placeId"],
    indices = [Index("placeKind", "placeId")],
)
data class IncidentPlaceRow(
    val incidentId: String,
    /** wl_stop | oebb_station. */
    val placeKind: String,
    val placeId: String,
    val name: String?,
    val inVienna: Boolean?,
    val ord: Int,
)

@Entity(tableName = "timeline_entry", indices = [Index("incidentId", "id")])
data class TimelineRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val incidentId: String,
    val at: Long,
    val pollId: Long,
    val type: String,
    val rawId: String?,
    val partKey: String?,
    val n: Int?,
    val sourceAt: Long?,
    val rule: String?,
    val evidence: String?,
    val facetsJson: String?,
    val title: String?,
    val body: String?,
    /** headRawId of the entry's text; null when the entry has no text. */
    val textHeadRawId: String?,
)

/** One feed event; the id is the engine's event id. */
@Entity(tableName = "feed_event", indices = [Index("at"), Index("audience", "at"), Index("incidentId")])
data class FeedEventRow(
    @PrimaryKey val id: Long,
    val at: Long,
    val pollId: Long,
    val type: String,
    val source: String,
    val incidentId: String?,
    val kind: String?,
    val category: String?,
    val severity: String?,
    val audience: String,
    val catchUp: Boolean,
    val wouldNotify: Boolean,
    val notifiedAt: Long?,
    val title: String?,
    val linesJson: String,
    val detailJson: String,
)

@Entity(tableName = "source_state")
data class SourceStateRow(
    @PrimaryKey val source: String,
    val seeded: Boolean,
    val lastAttemptAt: Long?,
    val lastOkAt: Long?,
    val outcome: String?,
    val why: String,
    val consecutiveFails: Int,
    val down: Boolean,
    val lastItemCount: Int,
    val lastItemsHash: String?,
    val prevCountsJson: String,
    val holdsJson: String,
    val rulesVersion: Int,
)

/** Polls per hour and source, skipped and cancelled ones included. */
@Entity(tableName = "health_hour", primaryKeys = ["source", "hourStart"])
data class HealthHourRow(
    val source: String,
    val hourStart: Long,
    val ok: Int,
    val partial: Int,
    val refused: Int,
    val noAnswer: Int,
    val skipped: Int,
    val cancelled: Int,
    val maxOkGapMs: Long,
)

@Entity(tableName = "line_ref")
data class LineRefRow(
    @PrimaryKey val lineId: Int,
    val name: String,
    val type: String?,
    /** learned. */
    val origin: String,
)

/** Something unexpected in an answer: ids and codes only, never text. */
@Entity(tableName = "anomaly", indices = [Index("pollId")])
data class AnomalyRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pollId: Long,
    val source: String,
    val rawId: String?,
    val code: String,
)

/**
 * The counters of the engine and the store, one row. The engine numbers every poll (skipped and
 * cancelled ones too, which are not stored) and every event; a reload must continue the numbering.
 */
@Entity(tableName = "engine_meta")
data class EngineMetaRow(
    @PrimaryKey val id: Int = 1,
    val nextPollId: Long,
    val nextEventId: Long,
    /** Rules version the derived tables were made with; 0 before the first write. */
    val rulesVersion: Int,
    /** When the log was last pruned; 0 never. */
    val prunedAt: Long,
)
