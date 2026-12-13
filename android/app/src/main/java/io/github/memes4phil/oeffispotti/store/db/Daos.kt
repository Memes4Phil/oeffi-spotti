package io.github.memes4phil.oeffispotti.store.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** An item listed in the last successful poll of its source, with its payload. */
data class CurrentItemRow(
    val source: String,
    val rawId: String,
    val contentHash: String,
    val category: String,
    val json: String,
)

/** A raw change with the payload it names (null for GONE and SEEN, or when the payload was pruned). */
data class LoggedChangeRow(
    val id: Long,
    val pollId: Long,
    val source: String,
    val rawId: String,
    val change: String,
    val contentHash: String?,
    val category: String?,
    val json: String?,
)

/** An incident or event with a notification time, carried over by a rebuild. */
data class NotifiedIncidentRow(val id: String, val notifiedAt: Long?)

data class NotifiedEventRow(val pollId: Long, val type: String, val incidentId: String?, val notifiedAt: Long?)

/**
 * Everything a poll writes. Called inside one transaction of [io.github.memes4phil.oeffispotti.store.EngineStore].
 * Rows are replaced whole (INSERT OR REPLACE): every table here is written from complete model objects, and
 * no table has a foreign key that a delete-and-insert could trip.
 */
@Dao
interface WriteDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPoll(row: PollRow)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRawChanges(rows: List<RawChangeRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPayloads(rows: List<RawPayloadRow>)

    @Query("UPDATE raw_payload SET lastUsedAt = MAX(lastUsedAt, :at) WHERE contentHash IN (:hashes)")
    suspend fun touchPayloads(hashes: List<String>, at: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParts(rows: List<PartRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembers(rows: List<PartMemberRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIncidents(rows: List<IncidentRow>)

    @Query("DELETE FROM incident_line WHERE incidentId IN (:ids)")
    suspend fun deleteLines(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLines(rows: List<IncidentLineRow>)

    @Query("DELETE FROM incident_place WHERE incidentId IN (:ids)")
    suspend fun deletePlaces(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPlaces(rows: List<IncidentPlaceRow>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTimeline(rows: List<TimelineRow>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvents(rows: List<FeedEventRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSourceState(row: SourceStateRow)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAnomalies(rows: List<AnomalyRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLineRefs(rows: List<LineRefRow>)

    @Query("SELECT * FROM health_hour WHERE source = :source AND hourStart = :hourStart")
    suspend fun healthHour(source: String, hourStart: Long): HealthHourRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHealthHour(row: HealthHourRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(row: EngineMetaRow)

    // ---------- pruning (section 6) ----------

    @Query("DELETE FROM anomaly WHERE pollId IN (SELECT id FROM poll WHERE at < :before)")
    suspend fun pruneAnomalies(before: Long): Int

    @Query(
        """DELETE FROM poll WHERE changed = 0 AND at < :before
           AND id NOT IN (SELECT pollId FROM raw_change)
           AND id NOT IN (SELECT pollId FROM feed_event)
           AND id NOT IN (SELECT pollId FROM timeline_entry)
           AND id NOT IN (SELECT linkPollId FROM part)
           AND id NOT IN (SELECT pollId FROM anomaly)""",
    )
    suspend fun prunePolls(before: Long): Int

    @Query(
        """DELETE FROM raw_payload WHERE lastUsedAt < :before
           AND contentHash NOT IN (SELECT m.contentHash FROM part_member m JOIN part p ON p.id = m.partId WHERE p.open = 1)
           AND contentHash NOT IN (SELECT rc.contentHash FROM raw_change rc
               WHERE rc.id IN (SELECT MAX(id) FROM raw_change WHERE change != 'SEEN' GROUP BY source, rawId)
               AND rc.change != 'GONE' AND rc.contentHash IS NOT NULL)""",
    )
    suspend fun prunePayloads(before: Long): Int

    // ---------- rebuild: the derived tables ----------

    @Query("DELETE FROM part_member WHERE partId IN (SELECT id FROM part WHERE incidentId IN (SELECT id FROM incident WHERE firstSeenAt >= :from))")
    suspend fun deleteMembersFrom(from: Long)

    @Query("DELETE FROM part WHERE incidentId IN (SELECT id FROM incident WHERE firstSeenAt >= :from)")
    suspend fun deletePartsFrom(from: Long)

    @Query("DELETE FROM incident_line WHERE incidentId IN (SELECT id FROM incident WHERE firstSeenAt >= :from)")
    suspend fun deleteLinesFrom(from: Long)

    @Query("DELETE FROM incident_place WHERE incidentId IN (SELECT id FROM incident WHERE firstSeenAt >= :from)")
    suspend fun deletePlacesFrom(from: Long)

    @Query("DELETE FROM timeline_entry WHERE incidentId IN (SELECT id FROM incident WHERE firstSeenAt >= :from)")
    suspend fun deleteTimelineFrom(from: Long)

    @Query("DELETE FROM incident WHERE firstSeenAt >= :from")
    suspend fun deleteIncidentsFrom(from: Long)

    @Query("DELETE FROM feed_event WHERE pollId >= :fromPoll")
    suspend fun deleteEventsFrom(fromPoll: Long)

    @Query("DELETE FROM source_state")
    suspend fun deleteSourceStates()

    @Query("DELETE FROM line_ref")
    suspend fun deleteLineRefs()
}

/** Reads of the store and the screens. */
@Dao
interface ReadDao {
    @Query("SELECT * FROM engine_meta WHERE id = 1")
    suspend fun meta(): EngineMetaRow?

    @Query("SELECT * FROM source_state ORDER BY source")
    suspend fun sourceStates(): List<SourceStateRow>

    /** For each raw id the last log row that is not SEEN; the item is listed when that row is not GONE. */
    @Query(
        """SELECT rc.source AS source, rc.rawId AS rawId, p.contentHash AS contentHash, p.category AS category, p.json AS json
           FROM raw_change rc JOIN raw_payload p ON p.contentHash = rc.contentHash
           WHERE rc.id IN (SELECT MAX(id) FROM raw_change WHERE change != 'SEEN' GROUP BY source, rawId)
           AND rc.change != 'GONE'
           ORDER BY rc.source, rc.rawId""",
    )
    suspend fun currentItems(): List<CurrentItemRow>

    /**
     * Incidents the engine may still need: not resolved, or with a part that is open, that was last seen,
     * went absent or ended at [since] or later (the caller passes now minus the longest reopen window), or
     * that has a member still listed. A superset of what EngineState.prune keeps.
     */
    @Query(
        """SELECT id FROM incident WHERE status != 'RESOLVED'
           UNION SELECT incidentId FROM part WHERE open = 1 OR COALESCE(firstAbsentAt, endedAt, lastSeenAt) >= :since
           UNION SELECT p.incidentId FROM part_member m JOIN part p ON p.id = m.partId WHERE m.present = 1""",
    )
    suspend fun incidentIdsToLoad(since: Long): List<String>

    @Query("SELECT id FROM incident WHERE status != 'RESOLVED'")
    suspend fun openIncidentIds(): List<String>

    @Query("SELECT id FROM incident ORDER BY id")
    suspend fun allIncidentIds(): List<String>

    @Query("SELECT * FROM incident WHERE id IN (:ids)")
    suspend fun incidents(ids: List<String>): List<IncidentRow>

    @Query("SELECT * FROM incident_line WHERE incidentId IN (:ids)")
    suspend fun lines(ids: List<String>): List<IncidentLineRow>

    @Query("SELECT * FROM incident_place WHERE incidentId IN (:ids)")
    suspend fun places(ids: List<String>): List<IncidentPlaceRow>

    @Query("SELECT * FROM timeline_entry WHERE incidentId IN (:ids) ORDER BY id")
    suspend fun timeline(ids: List<String>): List<TimelineRow>

    @Query("SELECT * FROM part WHERE incidentId IN (:ids)")
    suspend fun partsOf(ids: List<String>): List<PartRow>

    @Query("SELECT * FROM part_member WHERE partId IN (:partIds)")
    suspend fun membersOf(partIds: List<String>): List<PartMemberRow>

    @Query("SELECT * FROM line_ref ORDER BY lineId")
    suspend fun lineRefs(): List<LineRefRow>

    @Query("SELECT * FROM feed_event ORDER BY id")
    suspend fun allEvents(): List<FeedEventRow>

    /** Paged by key, not by offset: an event written between two pages can never push an event into the next page twice. */
    @Query("SELECT * FROM feed_event WHERE id < :before ORDER BY id DESC LIMIT :limit")
    suspend fun eventsBefore(before: Long, limit: Int): List<FeedEventRow>

    @Query("SELECT * FROM feed_event WHERE incidentId = :id ORDER BY id")
    suspend fun eventsOf(id: String): List<FeedEventRow>

    @Query("SELECT * FROM poll ORDER BY id LIMIT :limit OFFSET :offset")
    suspend fun polls(limit: Int, offset: Int): List<PollRow>

    @Query("SELECT * FROM poll ORDER BY id")
    suspend fun allPolls(): List<PollRow>

    @Query(
        """SELECT rc.id AS id, rc.pollId AS pollId, rc.source AS source, rc.rawId AS rawId, rc.change AS change,
                  rc.contentHash AS contentHash, p.category AS category, p.json AS json
           FROM raw_change rc LEFT JOIN raw_payload p ON p.contentHash = rc.contentHash AND rc.change IN ('APPEARED', 'CHANGED')
           WHERE rc.pollId BETWEEN :fromPoll AND :toPoll ORDER BY rc.pollId, rc.id""",
    )
    suspend fun loggedChanges(fromPoll: Long, toPoll: Long): List<LoggedChangeRow>

    @Query("SELECT * FROM raw_change ORDER BY id")
    suspend fun allRawChanges(): List<RawChangeRow>

    @Query("SELECT * FROM raw_payload ORDER BY contentHash")
    suspend fun allPayloads(): List<RawPayloadRow>

    @Query("SELECT * FROM anomaly ORDER BY id")
    suspend fun allAnomalies(): List<AnomalyRow>

    @Query("SELECT * FROM health_hour WHERE hourStart >= :since ORDER BY source, hourStart")
    suspend fun healthHours(since: Long): List<HealthHourRow>

    @Query("SELECT * FROM part ORDER BY id")
    suspend fun allParts(): List<PartRow>

    // Whole tables, for exports and for tests that compare the database before and after.

    @Query("SELECT * FROM part_member ORDER BY partId, rawId")
    suspend fun allMembers(): List<PartMemberRow>

    @Query("SELECT * FROM incident_line ORDER BY incidentId, lineName")
    suspend fun allLines(): List<IncidentLineRow>

    @Query("SELECT * FROM incident_place ORDER BY incidentId, placeKind, placeId")
    suspend fun allPlaces(): List<IncidentPlaceRow>

    @Query("SELECT * FROM timeline_entry ORDER BY id")
    suspend fun allTimeline(): List<TimelineRow>

    @Query("SELECT * FROM health_hour ORDER BY source, hourStart")
    suspend fun allHealthHours(): List<HealthHourRow>

    @Query("SELECT * FROM incident ORDER BY id")
    suspend fun allIncidentRows(): List<IncidentRow>

    @Query("SELECT id, notifiedAt FROM incident WHERE notifiedAt IS NOT NULL")
    suspend fun notifiedIncidents(): List<NotifiedIncidentRow>

    @Query("SELECT pollId, type, incidentId, notifiedAt FROM feed_event WHERE notifiedAt IS NOT NULL")
    suspend fun notifiedEvents(): List<NotifiedEventRow>

    @Query("SELECT MAX(id) FROM feed_event")
    suspend fun maxEventId(): Long?

    @Query("SELECT COUNT(*) FROM poll")
    suspend fun pollCount(): Int
}
