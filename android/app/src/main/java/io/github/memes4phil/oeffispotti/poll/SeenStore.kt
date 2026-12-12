package io.github.memes4phil.oeffispotti.poll

import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** The ids a source has already shown, per source name. Ids only, never text. */
interface SeenStore {
    /** False until the first successful poll of [src] has been stored. */
    fun seeded(src: String): Boolean

    fun ids(src: String): Set<String>

    /**
     * Adds [fresh] and marks [src] as seeded. [current] are the ids in the feed right now;
     * they are never dropped when the store trims itself.
     */
    fun add(src: String, fresh: Collection<String>, current: Set<String>)
}

/** Seen ids as one JSON array per source, oldest first, trimmed to [max] entries. */
class PrefsSeenStore(private val prefs: SharedPreferences, private val max: Int = 3_000) : SeenStore {
    private val cache = HashMap<String, LinkedHashSet<String>>()

    @Synchronized
    override fun seeded(src: String): Boolean = prefs.getBoolean("seeded:$src", false)

    @Synchronized
    override fun ids(src: String): Set<String> = HashSet(load(src))

    @Synchronized
    override fun add(src: String, fresh: Collection<String>, current: Set<String>) {
        val all = load(src)
        all.addAll(fresh)
        if (all.size > max) {
            val oldest = all.iterator()
            while (all.size > max && oldest.hasNext()) {
                if (oldest.next() !in current) oldest.remove()
            }
        }
        prefs.edit()
            .putString("ids:$src", JsonArray(all.map { JsonPrimitive(it) }).toString())
            .putBoolean("seeded:$src", true)
            .commit()
    }

    private fun load(src: String): LinkedHashSet<String> = cache.getOrPut(src) {
        val stored = prefs.getString("ids:$src", null) ?: return@getOrPut LinkedHashSet()
        try {
            (Json.parseToJsonElement(stored) as JsonArray).mapNotNullTo(LinkedHashSet()) { it.text() }
        } catch (e: Exception) {
            LinkedHashSet()
        }
    }
}
