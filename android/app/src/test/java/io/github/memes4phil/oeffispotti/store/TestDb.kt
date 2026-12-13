package io.github.memes4phil.oeffispotti.store

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.memes4phil.oeffispotti.store.db.AppDb
import kotlinx.coroutines.Dispatchers

/**
 * An in-memory [AppDb] on the plain JVM: Room with the bundled SQLite driver (native SQLite inside the
 * driver's jar), so no device and no Android framework is needed. The context is never used by Room for
 * an in-memory database with a driver and a fixed journal mode; it only has to exist.
 */
object TestDb {
    fun open(): AppDb = Room.inMemoryDatabaseBuilder(ContextWrapper(null), AppDb::class.java)
        .setDriver(BundledSQLiteDriver())
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .setQueryCoroutineContext(Dispatchers.IO)
        .allowMainThreadQueries()
        .build()
}
