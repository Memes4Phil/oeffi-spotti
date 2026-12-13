package io.github.memes4phil.oeffispotti.store.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.Dispatchers

/** The local history of incident rules, section 6. Version 1; the schema is exported to android/app/schemas. */
@Database(
    entities = [
        PollRow::class, RawChangeRow::class, RawPayloadRow::class, PartRow::class, PartMemberRow::class,
        IncidentRow::class, IncidentLineRow::class, IncidentPlaceRow::class, TimelineRow::class, FeedEventRow::class,
        SourceStateRow::class, HealthHourRow::class, LineRefRow::class, AnomalyRow::class, EngineMetaRow::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDb : RoomDatabase() {
    abstract fun write(): WriteDao

    abstract fun read(): ReadDao

    companion object {
        const val NAME = "incidents.db"

        /**
         * The database file of the app. Building it touches no disk; the first query does. Room talks to
         * the platform SQLite through a driver, the same API the unit tests use with the bundled SQLite.
         * Queries run on the IO dispatcher.
         */
        fun open(context: Context): AppDb =
            Room.databaseBuilder(context.applicationContext, AppDb::class.java, NAME)
                .setDriver(AndroidSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
    }
}
