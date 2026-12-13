package io.github.memes4phil.oeffispotti.core.source

import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.text.Normalize
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import kotlinx.serialization.json.JsonObject

/**
 * Reads a Wiener Linien trafficInfoList answer (rule W0).
 * Healthy: HTTP 200, a JSON object, message.messageCode == 1 and a data object.
 */
object WlAdapter {
    const val FEED = "wl.trafficInfoList"

    private val FALLBACK_CATEGORIES = mapOf(
        1 to RawCategory.LIFT,
        2 to RawCategory.MESSAGE,
        3 to RawCategory.DISPLAY,
        4 to RawCategory.ESCALATOR,
    )

    /** Refused tokens: http_<status>, non_json, mc_<messageCode>, no_data. */
    fun read(httpCode: Int, body: String): SourceAnswer {
        if (httpCode != 200) return SourceAnswer.Refused("http_$httpCode")
        val root = parseJsonObject(body) ?: return SourceAnswer.Refused("non_json")
        val message = root["message"].obj()
        val code = message?.get("messageCode").text()
        if (code?.toIntOrNull() != 1) return SourceAnswer.Refused("mc_${token(code)}")
        val data = root["data"].obj() ?: return SourceAnswer.Refused("no_data")

        val categories = HashMap(FALLBACK_CATEGORIES)
        for (entry in data["trafficInfoCategories"].list()) {
            val category = entry.obj() ?: continue
            val id = category["id"].int() ?: continue
            val name = category["name"].text()?.takeIf { it.isNotEmpty() } ?: continue
            categories[id] = name
        }

        val items = ArrayList<RawItem>()
        val seen = HashSet<String>()
        val anomalies = ArrayList<Anomaly>()
        for (entry in data["trafficInfos"].list()) {
            val info = entry.obj()
            val name = info?.get("name").text()?.takeIf { it.isNotEmpty() }
            if (info == null || name == null) {
                anomalies += Anomaly(SourceId.WL, null, "item_without_name")
                continue
            }
            if (!seen.add(name)) {
                // A repeated name keeps the first.
                anomalies += Anomaly(SourceId.WL, name, "duplicate_name")
                continue
            }
            val categoryId = info["refTrafficInfoCategoryId"].int()
            val category = categoryId?.let { categories[it] } ?: RawCategory.UNKNOWN
            items += RawItem(SourceId.WL, name, category, contentHash(info, category, categoryId), info)
        }
        return SourceAnswer.Ok(items, capped = false, serverTime = SourceTime.wl(message?.get("serverTime").text()), anomalies = anomalies)
    }

    /**
     * The category name comes from the answer's category list, not from the item. When it is not the usual name
     * of its id, it is part of the hash, so that a renamed category is a changed item in the log and the replay
     * reads the item with the category it had. Items in the usual categories keep the plain hash of section 2.
     */
    private fun contentHash(info: JsonObject, category: String, categoryId: Int?): String {
        val plain = Normalize.contentHash(info)
        if (categoryId != null && FALLBACK_CATEGORIES[categoryId] == category) return plain
        return Normalize.sha256Hex("$plain\n$category").take(plain.length)
    }
}
