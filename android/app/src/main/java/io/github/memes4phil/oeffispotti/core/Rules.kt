package io.github.memes4phil.oeffispotti.core

/** Version of the rules that derive parts, incidents and events from the log. Stored with every derived row. */
const val RULES_VERSION = 1

/** Rectangle in the coordinate unit of the ÖBB answers (degrees times one million). */
data class Box(val x0: Long, val x1: Long, val y0: Long, val y1: Long) {
    fun contains(x: Long, y: Long): Boolean = x in x0..x1 && y in y0..y1
}

/**
 * The constants of the incident rules. Every value that is a guess is a field here, so that a test or a
 * later rules version can change it without touching the reducer.
 */
data class Rules(
    val version: Int = RULES_VERSION,
    /** A part ends after it was absent from this many consecutive successful polls. */
    val absentPollsToEnd: Int = 2,
    /** A message id that comes back within this time reopens the same part. */
    val reopenWindowIdMs: Long = 24 * HOUR,
    /** A display text or a device that comes back within this time reopens the same part. */
    val reopenWindowTextMs: Long = 30 * MINUTE,
    /** A successful poll later than this after the previous one marks its events as catch-up. */
    val catchUpGapMs: Long = 20 * MINUTE,
    /** A display text whose copies all start later than this after its last sight is a new part. */
    val gapSplitMs: Long = 30 * MINUTE,
    /** A stated period of this length makes planned works long-running. */
    val longRunningMs: Long = 14 * DAY,
    /** Default lifetime of a display copy: its end is no statement about the event. */
    val displayDefaultLifetimeMinMs: Long = 55 * MINUTE,
    val displayDefaultLifetimeMaxMs: Long = 65 * MINUTE,
    /** A display text whose present copies span this long in one sighting is planned works (not a demonstration). */
    val displayWorksMs: Long = 12 * HOUR,
    /** A live message with a stated period of this length is planned works. */
    val messageWorksMs: Long = DAY,
    /** An incident is PLANNED while its stated start is further away than this. */
    val plannedLeadMs: Long = 60_000,
    /** SOURCE_DOWN is written at this many failed or refused requests in a row. */
    val sourceDownFails: Int = 3,
    /** Guard G1: a category with at least this many items that delivers nothing is held ... */
    val guardMinItems: Int = 5,
    /** ... for this many consecutive polls. */
    val guardHoldPolls: Int = 5,
    /** "In Vienna" for ÖBB locations: 16.18 to 16.58 E, 48.11 to 48.33 N. */
    val viennaBox: Box = VIENNA_BOX,
    /** Local time zone of both sources. */
    val zone: String = ZONE,
    /** The board calls a source fresh while its last good answer is not older than this. */
    val boardFreshMs: Long = 150_000,
) {
    companion object {
        const val MINUTE = 60_000L
        const val HOUR = 3_600_000L
        const val DAY = 86_400_000L

        /** Hex characters of SHA-256 kept for the text hash inside display keys. */
        const val TEXT_HASH_HEX = 12

        /** Hex characters of SHA-256 kept for the content hash of a raw item. */
        const val CONTENT_HASH_HEX = 16

        const val ZONE = "Europe/Vienna"
        val VIENNA_BOX = Box(16_180_000, 16_580_000, 48_110_000, 48_330_000)

        val V1 = Rules()
    }
}
