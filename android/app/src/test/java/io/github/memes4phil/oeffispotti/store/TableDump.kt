package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.store.db.AnomalyRow
import io.github.memes4phil.oeffispotti.store.db.AppDb
import io.github.memes4phil.oeffispotti.store.db.EngineMetaRow
import io.github.memes4phil.oeffispotti.store.db.FeedEventRow
import io.github.memes4phil.oeffispotti.store.db.HealthHourRow
import io.github.memes4phil.oeffispotti.store.db.IncidentLineRow
import io.github.memes4phil.oeffispotti.store.db.IncidentPlaceRow
import io.github.memes4phil.oeffispotti.store.db.IncidentRow
import io.github.memes4phil.oeffispotti.store.db.LineRefRow
import io.github.memes4phil.oeffispotti.store.db.PartMemberRow
import io.github.memes4phil.oeffispotti.store.db.PartRow
import io.github.memes4phil.oeffispotti.store.db.PollRow
import io.github.memes4phil.oeffispotti.store.db.RawChangeRow
import io.github.memes4phil.oeffispotti.store.db.RawPayloadRow
import io.github.memes4phil.oeffispotti.store.db.SourceStateRow
import io.github.memes4phil.oeffispotti.store.db.TimelineRow

/** Every table of the database, for comparisons before and after. */
data class TableDump(
    val polls: List<PollRow>,
    val rawChanges: List<RawChangeRow>,
    val payloads: List<RawPayloadRow>,
    val anomalies: List<AnomalyRow>,
    val healthHours: List<HealthHourRow>,
    val derived: Derived,
) {
    /** The tables the reducer derives from the log. Timeline rows without their row id, per incident in order. */
    data class Derived(
        val incidents: List<IncidentRow>,
        val lines: List<IncidentLineRow>,
        val places: List<IncidentPlaceRow>,
        val timeline: Map<String, List<TimelineRow>>,
        val parts: List<PartRow>,
        val members: List<PartMemberRow>,
        val events: List<FeedEventRow>,
        val sources: List<SourceStateRow>,
        val lineRefs: List<LineRefRow>,
        val meta: EngineMetaRow?,
    )

    companion object {
        suspend fun of(db: AppDb): TableDump {
            val r = db.read()
            return TableDump(
                polls = r.allPolls(),
                rawChanges = r.allRawChanges(),
                payloads = r.allPayloads(),
                anomalies = r.allAnomalies(),
                healthHours = r.allHealthHours(),
                derived = derived(db),
            )
        }

        suspend fun derived(db: AppDb): Derived {
            val r = db.read()
            return Derived(
                incidents = r.allIncidentRows(),
                lines = r.allLines(),
                places = r.allPlaces(),
                timeline = r.allTimeline().groupBy({ it.incidentId }, { it.copy(id = 0) }).toSortedMap(),
                parts = r.allParts(),
                members = r.allMembers(),
                events = r.allEvents(),
                sources = r.sourceStates(),
                lineRefs = r.lineRefs(),
                meta = r.meta(),
            )
        }
    }
}
