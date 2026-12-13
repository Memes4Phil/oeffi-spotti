package io.github.memes4phil.oeffispotti.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// Instants are epoch milliseconds. Absent is null, never an empty string.

enum class Operator { WL, OEBB }

/** Fixed when the incident is created. */
enum class Kind { LINE, STOP, RAIL, LIFT, ESCALATOR }

/** Unplanned | planned works and measures | lifts and escalators. */
enum class Category { DISRUPTION, WORKS, FACILITY }

/** SUSPECTED is reserved for a later phase. */
enum class Status { SUSPECTED, ACTIVE, PLANNED, RESOLVED }

/** Relation to Vienna; Wiener Linien is always LOCAL. */
enum class Scope { LOCAL, TOUCHES, ELSEWHERE, UNKNOWN }

enum class Severity { INFO, WARNING, SEVERE }

/** GTFS-Realtime names, unchanged. */
enum class Cause {
    UNKNOWN_CAUSE, OTHER_CAUSE, TECHNICAL_PROBLEM, STRIKE, DEMONSTRATION, ACCIDENT, HOLIDAY, WEATHER,
    MAINTENANCE, CONSTRUCTION, POLICE_ACTIVITY, MEDICAL_EMERGENCY,
}

/** GTFS-Realtime names, unchanged. */
enum class Effect {
    NO_SERVICE, REDUCED_SERVICE, SIGNIFICANT_DELAYS, DETOUR, ADDITIONAL_SERVICE, MODIFIED_SERVICE,
    OTHER_EFFECT, UNKNOWN_EFFECT, STOP_MOVED, NO_EFFECT, ACCESSIBILITY_ISSUE,
}

/** Control-centre message chain | display text | lift or escalator | ÖBB message. */
enum class PartType { MESSAGE, DISPLAY, DEVICE, HIM }

enum class LinkRule { FOUNDER, L1, L1G, L2, L3 }

/** Never folded into one null. */
enum class ExpectedEndKind { UNKNOWN, NOT_FORESEEABLE, AT }

enum class Precision { MINUTE, DAY, YEAR }

enum class EndEvidence { SOURCE_STATUS, ABSENT_AFTER_STATED_END, GAP_SUPERSEDED, ABSENT_2 }

enum class FirstSeenKind { LIVE, CATCH_UP, BASELINE }

@Serializable
data class LineRef(val id: Int?, val name: String, val type: String?)

/** ÖBB station of an incident. Names stay in the local database. */
@Serializable
data class StationRef(val extId: String, val inVienna: Boolean)

/** Stated start; end as stated by the source. */
@Serializable
data class Period(val start: Long?, val end: Long?)

@Serializable
data class ExpectedEnd(
    val kind: ExpectedEndKind,
    val at: Long?,
    val precision: Precision?,
    /** "text", "field:time.end" or "field:eDate+eTime". */
    val from: String?,
    /** The matched words or the raw field value. */
    val raw: String?,
) {
    companion object {
        val UNKNOWN = ExpectedEnd(ExpectedEndKind.UNKNOWN, null, null, null, null)
    }
}

/** Original German text of the source, unmodified. */
@Serializable
data class SourceText(val lang: String = "de", val title: String?, val body: String?, val headRawId: String)

@Serializable
data class Times(val statedStart: Long?, val sourceCreated: Long?, val firstSeen: Long, val notified: Long?)

/** The item appeared inside (previousOkPoll, firstSeen]. */
@Serializable
data class FirstSeenDetail(val kind: FirstSeenKind, val previousOkPoll: Long?, val pollGapMs: Long?)

/** Both bounds of an end nobody watched: present at [lastSeen], absent at [firstAbsent]. */
@Serializable
data class End(
    val confirmedAt: Long,
    val evidence: EndEvidence,
    val statedEnd: Long?,
    val lastSeen: Long,
    val firstAbsent: Long?,
)

@Serializable
data class PartEnd(val at: Long, val evidence: EndEvidence, val statedEnd: Long?)

/** Why a part belongs to its incident. Written once, never changed. */
@Serializable
data class Link(val rule: LinkRule, val pollAt: Long, val evidence: JsonObject?)

@Serializable
data class Part(
    /** key + "@" + stamp of the poll that first saw this episode of the key. */
    val id: String,
    val key: String,
    val type: PartType,
    val link: Link,
    val open: Boolean,
    /** DISPLAY: the label used for linking; otherwise null. */
    val line: String?,
    /** MESSAGE and HIM: head title and body; DISPLAY: body = the text; DEVICE: title = station, body = location. */
    val text: SourceText?,
    val category: Category,
    val effect: Effect,
    val effectRule: String?,
    val severity: Severity,
    val stops: List<Int>,
    /** Copies present in the last poll that saw the part. */
    val copies: Int,
    val statedStart: Long?,
    val displayUntil: Long?,
    val firstSeen: Long,
    val lastSeen: Long,
    val firstAbsent: Long?,
    val end: PartEnd?,
)

@Serializable
data class SourceRef(
    /** "wl.trafficInfoList" | "oebb.HimSearch". */
    val feed: String,
    /** stoerunglang | stoerungkurz | aufzugsinfo | fahrtreppeninfo | him. */
    val category: String,
    /** Wiener Linien name or ÖBB hid. */
    val rawId: String,
    /** Key of its part. */
    val part: String,
    /** ROOT | FOLLOW_UP | COPY | DEVICE | MESSAGE. */
    val role: String,
    /** Follow-up number, 0 otherwise. */
    val n: Int,
    val firstSeen: Long,
    val lastSeen: Long,
    val present: Boolean,
    /** Local change detector; not written to golden files. */
    val contentHash: String,
)

/**
 * Types: FIRST_SEEN; ROOT and FOLLOW_UP (a control-centre item seen for the first time); PART_JOINED;
 * PART_ENDED; PART_BACK; TEXT_CHANGED; SILENT_CHANGE; EVENT:<type> for every feed event of the incident.
 */
@Serializable
data class TimelineEntry(
    val at: Long,
    val type: String,
    val rawId: String? = null,
    val part: String? = null,
    val n: Int? = null,
    val sourceAt: Long? = null,
    val rule: String? = null,
    val evidence: String? = null,
    val facets: List<String>? = null,
    val text: SourceText? = null,
)

@Serializable
data class Incident(
    /** key + "@" + UTC stamp (yyyyMMdd'T'HHmmss'Z') of the poll that first saw it; never changes. */
    val id: String,
    /** Key of the founding part. */
    val key: String,
    val rulesVersion: Int,
    val operator: Operator,
    val kind: Kind,
    val category: Category,
    val status: Status,
    /** Pinned baseline, never daily news. */
    val longRunning: Boolean,
    val scope: Scope,
    val cause: Cause,
    /** The source's own cause fields, untouched. */
    val causeRaw: JsonObject?,
    val effect: Effect,
    /** Id of the table row that decided; null = nothing matched. */
    val effectRule: String?,
    val severity: Severity,
    /** The source's own title, or "<line labels>: <the source's cause word>"; nothing invented. */
    val title: String,
    /** Sorted by name. */
    val lines: List<LineRef>,
    /** Wiener Linien StopIDs of the live parts, ascending. */
    val stops: List<Int>,
    val stations: List<StationRef>,
    val activePeriod: Period,
    val expectedEnd: ExpectedEnd,
    /** Latest end of the live display texts that is not a default lifetime; a display fact, not an estimate. */
    val displayUntil: Long?,
    /** Highest follow-up number seen (0 = none). */
    val followUp: Int,
    val text: SourceText,
    /** Every part ever attached, sorted by key. */
    val parts: List<Part>,
    /** Every raw item that is or was a member, sorted by rawId. */
    val sources: List<SourceRef>,
    val times: Times,
    val firstSeenDetail: FirstSeenDetail,
    /** Null while not resolved. */
    val end: End?,
    /** Kind-specific raw values: window, deviceId, station, messageExpiresAt, modes. */
    val extra: JsonObject,
    val timeline: List<TimelineEntry>,
)
