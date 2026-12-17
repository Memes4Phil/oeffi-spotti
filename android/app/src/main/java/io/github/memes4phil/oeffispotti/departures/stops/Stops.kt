package io.github.memes4phil.oeffispotti.departures.stops

import android.content.Context
import io.github.memes4phil.oeffispotti.departures.StopIndex
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Loads the shipped station list once. */
object Stops {
    private val lock = Mutex()

    @Volatile
    private var loaded: StopIndex? = null

    /** Reads the asset on the first call (off the main thread) and returns the same index afterwards. */
    suspend fun index(context: Context): StopIndex = loaded ?: lock.withLock {
        loaded ?: withContext(Dispatchers.IO) {
            StopList.parse(read(context, StopList.STATIONS), read(context, StopList.TRAINS))
        }.also { loaded = it }
    }

    /** A file that cannot be read leaves its part of the list empty. */
    private fun read(context: Context, file: String): String = try {
        context.assets.open("stops/$file").bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (e: IOException) {
        ""
    }
}
