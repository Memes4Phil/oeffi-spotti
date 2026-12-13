package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.store.db.EngineMetaRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Room on this toolchain, first of all: an empty database opens, takes a row and gives it back. */
class DbSmokeTest {
    @Test
    fun emptyDatabaseOpensAndRoundTripsOneRow() = runBlocking {
        val db = TestDb.open()
        try {
            assertNull(db.read().meta())
            val row = EngineMetaRow(nextPollId = 7, nextEventId = 3, rulesVersion = 1, prunedAt = 0)
            db.write().upsertMeta(row)
            assertEquals(row, db.read().meta())
        } finally {
            db.close()
        }
    }
}
