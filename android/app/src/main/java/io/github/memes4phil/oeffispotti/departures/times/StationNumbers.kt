package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.poll.parseObject
import io.github.memes4phil.oeffispotti.poll.text
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The ÖBB number of every train station looked up so far: the only thing the departures screen stores. */
interface StationNumbers {
    fun load(station: TrainStation): String?
    fun save(station: TrainStation, number: String)
}

/**
 * A small JSON file, name to number. The names show where somebody lives, so the file belongs into
 * Context.noBackupFilesDir. A file that cannot be read or written only costs another lookup.
 */
class FileStationNumbers(private val file: File) : StationNumbers {
    private val known: MutableMap<String, String> by lazy {
        val stored = try { parseObject(file.readText()) } catch (e: IOException) { null }
        stored.orEmpty().mapNotNull { (name, number) -> number.text()?.let { name to it } }.toMap(HashMap())
    }

    @Synchronized
    override fun load(station: TrainStation): String? = known[station.name]

    @Synchronized
    override fun save(station: TrainStation, number: String) {
        known[station.name] = number
        try {
            file.writeText(JsonObject(known.mapValues { JsonPrimitive(it.value) }).toString())
        } catch (e: IOException) {
            // Kept in memory until the process ends.
        }
    }
}
