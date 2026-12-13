package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.IncidentDetail
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import java.time.ZoneId
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One line of the timeline of the detail screen: a title in words, a note below it (for an update the old and new
 * values, one facet per line), and the source's own text where the entry carries one.
 */
data class TimelineLine(val at: Long, val title: UiText, val note: UiText?, val text: SourceText?)

/** One row of the "Zeiten / Timing" block: a timestamp or a lag; [value] null shows "–". */
data class TimingLine(val label: UiText, val value: String?, val note: UiText? = null)

/** One source of an incident: a raw item id, or a per-stop text with its copies folded in. */
data class SourceLine(val rawId: String, val role: String, val present: Boolean, val copies: Int)

/** The words of the detail screen that come from the incident's own fields. Pure. */
object DetailModel {
    // The timeline entry types the engine writes (incident rules, section 1; IncidentEngine): ROOT and FOLLOW_UP are
    // the roles of a control-centre item, EVENT:<type> one per feed event of the incident.
    const val FIRST_SEEN = "FIRST_SEEN"
    const val ROOT = "ROOT"
    const val FOLLOW_UP = "FOLLOW_UP"
    const val PART_JOINED = "PART_JOINED"
    const val PART_ENDED = "PART_ENDED"
    const val PART_BACK = "PART_BACK"
    const val TEXT_CHANGED = "TEXT_CHANGED"
    const val SILENT_CHANGE = "SILENT_CHANGE"
    const val EVENT = "EVENT:"

    /** Timeline, oldest first. */
    fun timeline(detail: IncidentDetail, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): List<TimelineLine> =
        timeline(detail.incident.timeline, detail.events, now, lang, zone)

    /** [events]: the feed events of the incident; an update and an end take their details from the matching one. */
    fun timeline(entries: List<TimelineEntry>, events: List<FeedEvent>, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): List<TimelineLine> =
        entries.sortedBy { it.at }.map { e -> TimelineLine(e.at, title(e), note(e, events, now, lang, zone), text(e)) }

    /** The feed event type of an "EVENT:<type>" entry; null for every other entry and for an unknown type. */
    fun eventType(e: TimelineEntry): FeedType? =
        if (e.type.startsWith(EVENT)) FeedType.entries.firstOrNull { it.name == e.type.removePrefix(EVENT) } else null

    /**
     * The title of a timeline entry, always in words of the string files and never a type token. An update reads
     * like its feed row ("Geändert: Text, Folgemeldung"); an entry of a type this version does not know is
     * "Sonstiger Eintrag".
     */
    fun title(e: TimelineEntry): UiText = when (e.type) {
        FIRST_SEEN -> UiText.res(R.string.tl_first_seen)
        ROOT -> UiText.res(R.string.tl_root)
        FOLLOW_UP -> UiText.res(R.string.tl_follow_up, e.n ?: 0)
        PART_JOINED -> UiText.res(R.string.tl_part_joined)
        PART_ENDED -> UiText.res(R.string.tl_part_ended)
        PART_BACK -> UiText.res(R.string.tl_part_back)
        TEXT_CHANGED -> UiText.res(R.string.tl_text_changed)
        SILENT_CHANGE -> UiText.res(R.string.tl_silent_change)
        else -> when (eventType(e)) {
            FeedType.NEW -> UiText.res(R.string.tl_new)
            FeedType.UPDATED -> e.facets?.takeIf { it.isNotEmpty() }?.let { Labels.changed(it) } ?: UiText.res(R.string.tl_updated)
            FeedType.ENDED -> UiText.res(R.string.tl_ended)
            FeedType.REOPENED -> UiText.res(R.string.tl_reopened)
            FeedType.STARTED -> UiText.res(R.string.tl_started)
            FeedType.MISSED -> UiText.res(R.string.tl_missed)
            // Baseline and source health have no incident; an unknown type is not shown by its token either.
            FeedType.BASELINE, FeedType.SOURCE_DOWN, FeedType.SOURCE_BACK, null -> UiText.res(R.string.tl_other)
        }
    }

    /** The line below the title: when the source created an item, why a part ended, what an update changed. */
    private fun note(e: TimelineEntry, events: List<FeedEvent>, now: Long, lang: Lang, zone: ZoneId): UiText? = when (e.type) {
        ROOT, FOLLOW_UP -> e.sourceAt?.let { UiText.res(R.string.tl_source_at, TimeFmt.moment(it, now, lang, zone = zone)) }
        PART_ENDED -> evidence(e.evidence)
        SILENT_CHANGE -> silentFields(e.facets)
        else -> when (eventType(e)) {
            FeedType.UPDATED -> e.facets?.let { changes(it, event(events, FeedType.UPDATED, e.at), now, lang, zone) }
            FeedType.ENDED -> evidence(value(event(events, FeedType.ENDED, e.at)?.detail, "evidence"))
            FeedType.MISSED -> UiText.res(R.string.feed_text_missed)
            else -> null
        }
    }

    /** The source's text as the entry kept it; event entries carry none. */
    private fun text(e: TimelineEntry): SourceText? = when (e.type) {
        ROOT, FOLLOW_UP, PART_JOINED, TEXT_CHANGED -> e.text
        FIRST_SEEN, PART_ENDED, PART_BACK, SILENT_CHANGE -> null
        else -> if (e.type.startsWith(EVENT)) null else e.text
    }

    /** Source fields of a silent change that have a name on screen; every other field is a raw path and not shown. */
    private val SILENT_FIELDS = mapOf("attributes.reason" to R.string.tl_field_reason)

    /** The named fields of a silent change ("Grund" for a lift's reason text); null when none of them has a name. */
    private fun silentFields(fields: List<String>?): UiText? =
        fields.orEmpty().mapNotNull { SILENT_FIELDS[it] }.distinct().takeIf { it.isNotEmpty() }
            ?.let { ids -> UiText.Joined(ids.map { UiText.res(it) }, ", ") }

    private fun event(events: List<FeedEvent>, type: FeedType, at: Long): FeedEvent? = events.firstOrNull { it.type == type && it.at == at }

    private fun evidence(name: String?): UiText? = EndEvidence.entries.firstOrNull { it.name == name }?.let { Labels.evidence(it) }

    /**
     * The old and new values of an update, one facet per line, with the feed's facet names: "Folgemeldung: keine → 1",
     * "erwartetes Ende: Ende unbekannt → 22:11". Facets whose value is a hash (the text) are named in the title only.
     */
    private fun changes(facets: List<String>, event: FeedEvent?, now: Long, lang: Lang, zone: ZoneId): UiText? {
        val from = event?.detail?.get("from") as? JsonObject
        val to = event?.detail?.get("to") as? JsonObject
        val parts = facets.mapNotNull { f ->
            val a = Labels.facetValue(f, value(from, f), now, lang, zone)
            val b = Labels.facetValue(f, value(to, f), now, lang, zone)
            if (a == null && b == null) null else UiText.res(R.string.tl_change, Labels.facet(f), a ?: UiText.raw("–"), b ?: UiText.raw("–"))
        }
        return if (parts.isEmpty()) null else UiText.Joined(parts, "\n")
    }

    private fun value(o: JsonObject?, key: String): String? = (o?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    /**
     * The four timestamps and the lags between them. "Benachrichtigt" is "–" with the note that notifications are
     * off while they are. Lags after a first check or a gap say nothing about our speed and get a note.
     */
    fun timing(incident: Incident, alertsOn: Boolean, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): List<TimingLine> {
        val t = incident.times
        fun at(ms: Long?) = ms?.let { TimeFmt.moment(it, now, lang, seconds = true, zone = zone) }
        fun lag(a: Long?, b: Long?) = if (a != null && b != null) TimeFmt.duration(b - a, lang) else null
        val seenNote = when (incident.firstSeenDetail.kind) {
            FirstSeenKind.BASELINE -> UiText.res(R.string.timing_baseline_note)
            FirstSeenKind.CATCH_UP -> incident.firstSeenDetail.previousOkPoll?.let {
                val (a, b) = TimeFmt.span(it, t.firstSeen, now, lang, zone)
                UiText.res(R.string.timing_catchup_note, a, b)
            }
            FirstSeenKind.LIVE -> incident.firstSeenDetail.previousOkPoll?.let {
                val (a, b) = TimeFmt.span(it, t.firstSeen, now, lang, zone)
                UiText.res(R.string.timing_live_note, a, b)
            }
        }
        val notifiedNote = if (t.notified == null && !alertsOn) UiText.res(R.string.timing_alerts_off) else null
        return listOf(
            TimingLine(UiText.res(R.string.timing_stated_start), at(t.statedStart)),
            TimingLine(UiText.res(R.string.timing_source_created), at(t.sourceCreated)),
            TimingLine(UiText.res(R.string.timing_first_seen), at(t.firstSeen), seenNote),
            TimingLine(UiText.res(R.string.timing_notified), at(t.notified), notifiedNote),
            TimingLine(UiText.res(R.string.timing_lag_start_source), lag(t.statedStart, t.sourceCreated)),
            TimingLine(UiText.res(R.string.timing_lag_source_seen), lag(t.sourceCreated, t.firstSeen)),
            TimingLine(UiText.res(R.string.timing_lag_seen_notified), lag(t.firstSeen, t.notified)),
        )
    }

    /**
     * The raw items behind the incident: message items one by one; the per-stop copies of a display text as one
     * line with the number of copies folded in.
     */
    fun sources(incident: Incident): List<SourceLine> {
        val displayKeys = incident.parts.filter { it.type == PartType.DISPLAY }.map { it.key }.toSet()
        val out = ArrayList<SourceLine>()
        val copies = incident.sources.filter { it.part in displayKeys }.groupBy { it.part }
        for (s in incident.sources) {
            if (s.part in displayKeys) continue
            out += SourceLine(s.rawId, s.role, s.present, 1)
        }
        for ((_, list) in copies) {
            val first = list.minByOrNull { it.rawId } ?: continue
            out += SourceLine(first.rawId, first.role, list.any { it.present }, list.size)
        }
        return out
    }

    /** The reason text of a lift or escalator, in the source's German. */
    fun deviceReason(incident: Incident): String? =
        (incident.causeRaw?.get("reason") as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }

    /** Where a lift or escalator is, in the source's German. */
    fun deviceLocation(incident: Incident): String? =
        incident.parts.firstOrNull { it.type == PartType.DEVICE }?.text?.body?.ifBlank { null }
}
