package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One message of a source. [id] is its identity for change detection; [title] is source text. */
data class Item(val id: String, val title: String)

/**
 * A healthy response. [body] is kept so that a changed response can be recorded.
 * [answer] is the same response as raw items for the incident engine; [items] stays for the alert text.
 */
class Fetched(val items: List<Item>, val body: String, val code: Int, val bytes: Int, val answer: SourceAnswer.Ok)

interface Source {
    /** "wl" or "oebb": evidence, seen set and raw folder use it. */
    val name: String

    /** Gate key of the request, see [Gates]. */
    val gateKey: String

    /** Alert text of an item, in the source's own words. */
    fun alertText(item: Item): String

    /** Wall-clock time at which the gate allows the next request. */
    fun nextAllowedWall(): Long

    /**
     * One request at most. [peerOk] tells whether the other source answered in the same poll;
     * a source may read its own timeout differently then.
     */
    suspend fun fetch(maxWaitMs: Long, peerOk: Boolean): Gated<Fetched>
}

internal fun parseObject(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (e: Exception) {
    null
}

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

internal fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray).orEmpty()

/** String content of a primitive; null for JSON null, objects and arrays. */
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content

/** Keeps a code from a response short and free of text: letters, digits and underscore only. */
internal fun token(code: String?): String = code.orEmpty().filter { it.isLetterOrDigit() || it == '_' }.take(24).ifEmpty { "none" }
