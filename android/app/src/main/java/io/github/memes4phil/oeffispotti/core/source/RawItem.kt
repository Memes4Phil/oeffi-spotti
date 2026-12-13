package io.github.memes4phil.oeffispotti.core.source

import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.SourceId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One item of an answer as the source wrote it. [rawId] is the Wiener Linien name or the ÖBB hid,
 * [category] one of stoerunglang, stoerungkurz, aufzugsinfo, fahrtreppeninfo, him. For ÖBB [json] is the
 * denormalized message, so that [contentHash] does not depend on the other messages of the answer.
 */
data class RawItem(
    val source: SourceId,
    val rawId: String,
    val category: String,
    val contentHash: String,
    val json: JsonObject,
)

/** What an adapter makes of one HTTP answer. */
sealed interface SourceAnswer {
    /**
     * A healthy answer. [capped] means the answer may be cut off: it proves presence, never absence.
     * [anomalies] are items the adapter had to skip, by id and code.
     */
    data class Ok(
        val items: List<RawItem>,
        val capped: Boolean,
        val serverTime: Long?,
        val anomalies: List<Anomaly>,
    ) : SourceAnswer

    /** The source answered without usable data. Tokens: http_<n>, non_json, mc_<n>, no_data, err_<c>, no_svc, svc_<c>. */
    data class Refused(val why: String) : SourceAnswer
}

/** Category names of the items. */
object RawCategory {
    const val MESSAGE = "stoerunglang"
    const val DISPLAY = "stoerungkurz"
    const val LIFT = "aufzugsinfo"
    const val ESCALATOR = "fahrtreppeninfo"
    const val HIM = "him"
    const val UNKNOWN = "unknown"
}

// Small readers for JSON of unknown shape. A wrong type reads as absent.

internal fun parseJsonObject(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (e: Exception) {
    null
}

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

internal fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray).orEmpty()

/** String content of a primitive; null for JSON null, objects and arrays. */
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content

/** A whole number written as a number or as a string of digits. */
internal fun JsonElement?.long(): Long? = text()?.toLongOrNull()

internal fun JsonElement?.int(): Int? = text()?.toIntOrNull()

/** True and false only when written as JSON booleans. */
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let {
    when (it) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

internal fun JsonObject.path(vararg keys: String): JsonElement? {
    var current: JsonElement? = this
    for (key in keys) current = (current as? JsonObject)?.get(key)
    return current
}

/** Keeps a code from a response short and free of text: letters, digits and underscore only. */
internal fun token(code: String?): String = code.orEmpty().filter { it.isLetterOrDigit() || it == '_' }.take(24).ifEmpty { "none" }
