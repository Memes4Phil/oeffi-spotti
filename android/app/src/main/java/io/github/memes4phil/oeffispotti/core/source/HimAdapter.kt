package io.github.memes4phil.oeffispotti.core.source

import io.github.memes4phil.oeffispotti.core.Box
import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.text.Normalize
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** A location an ÖBB message refers to. Coordinates are degrees times one million. */
data class HimLocation(val extId: String?, val name: String?, val x: Long?, val y: Long?) {
    fun inside(box: Box): Boolean = x != null && y != null && box.contains(x, y)
}

/**
 * Reads an ÖBB HimSearch answer (rule O0).
 * Healthy: HTTP 200, top-level err "OK" and svcResL[0].err "OK".
 *
 * Each message is denormalized before anything else: fLocX, tLocX, edgeRefL, eventRefL and catRefL are
 * indices into lists that are rebuilt for every answer. They are replaced by what they point to
 * (fLoc, tLoc, edges, events, cats); icoX and pubChL[].uRefL are dropped. The content hash is taken
 * over the denormalized message, so it does not change when another message enters or leaves the list.
 */
object HimAdapter {
    const val FEED = "oebb.HimSearch"

    /** Refused tokens: http_<status>, non_json, err_<code>, no_svc, svc_<code>. Only codes are kept, never errTxt. */
    fun read(httpCode: Int, body: String, maxNum: Int): SourceAnswer {
        if (httpCode != 200) return SourceAnswer.Refused("http_$httpCode")
        val root = parseJsonObject(body) ?: return SourceAnswer.Refused("non_json")
        val err = root["err"].text()
        if (err != "OK") return SourceAnswer.Refused("err_${token(err)}")
        val service = root["svcResL"].list().firstOrNull().obj() ?: return SourceAnswer.Refused("no_svc")
        val serviceErr = service["err"].text()
        if (serviceErr != "OK") return SourceAnswer.Refused("svc_${token(serviceErr)}")

        val res = service["res"].obj()
        val common = res?.get("common").obj()
        val messages = res?.get("msgL").list()
        val items = ArrayList<RawItem>()
        val seen = HashSet<String>()
        val anomalies = ArrayList<Anomaly>()
        for (entry in messages) {
            val message = entry.obj()
            val hid = message?.get("hid").text()?.takeIf { it.isNotEmpty() }
            if (message == null || hid == null) {
                anomalies += Anomaly(SourceId.OEBB, null, "msg_without_hid")
                continue
            }
            if (!seen.add(hid)) {
                anomalies += Anomaly(SourceId.OEBB, hid, "duplicate_hid")
                continue
            }
            val flat = denormalize(message, common)
            items += RawItem(SourceId.OEBB, hid, RawCategory.HIM, Normalize.contentHash(flat), flat)
        }
        // As many messages as were asked for: the list may be cut off. It proves presence, never absence.
        val capped = maxNum > 0 && messages.size >= maxNum
        return SourceAnswer.Ok(items, capped = capped, serverTime = null, anomalies = anomalies)
    }

    internal fun denormalize(message: JsonObject, common: JsonObject?): JsonObject {
        val locations = common?.get("locL").list()
        val edges = common?.get("himMsgEdgeL").list()
        val events = common?.get("himMsgEventL").list()
        val categories = common?.get("himMsgCatL").list()

        fun location(index: JsonElement?): JsonElement {
            val l = index.int()?.let { locations.getOrNull(it) }.obj() ?: return JsonNull
            val crd = l["crd"].obj()
            return JsonObject(
                linkedMapOf(
                    "extId" to (l["extId"] ?: JsonNull),
                    "name" to (l["name"] ?: JsonNull),
                    "crd" to if (crd == null) JsonNull else JsonObject(linkedMapOf("x" to (crd["x"] ?: JsonNull), "y" to (crd["y"] ?: JsonNull))),
                ),
            )
        }

        fun withLocations(source: JsonObject): LinkedHashMap<String, JsonElement> {
            val out = LinkedHashMap<String, JsonElement>(source)
            source["fLocX"]?.takeIf { it !is JsonNull }?.let { out["fLoc"] = location(it) }
            source["tLocX"]?.takeIf { it !is JsonNull }?.let { out["tLoc"] = location(it) }
            out.remove("fLocX")
            out.remove("tLocX")
            return out
        }

        fun referenced(refs: JsonElement?, list: List<JsonElement>): JsonArray =
            JsonArray(refs.list().map { ref -> JsonObject(withLocations(ref.int()?.let { list.getOrNull(it) }.obj() ?: JsonObject(emptyMap()))) })

        val out = withLocations(message)
        out["edges"] = referenced(message["edgeRefL"], edges)
        out["events"] = referenced(message["eventRefL"], events)
        out["cats"] = JsonArray(message["catRefL"].list().map { ref -> ref.int()?.let { categories.getOrNull(it) }.obj()?.get("id") ?: JsonNull })
        out.remove("edgeRefL")
        out.remove("eventRefL")
        out.remove("catRefL")
        out.remove("icoX")
        message["pubChL"]?.takeIf { it is JsonArray }?.let { channels ->
            out["pubChL"] = JsonArray(
                channels.list().map { channel ->
                    val c = channel.obj() ?: return@map channel
                    JsonObject(LinkedHashMap(c).also { it.remove("uRefL") })
                },
            )
        }
        return JsonObject(out)
    }

    /**
     * The locations of a denormalized message (rule O2): fLoc, tLoc and the from and to locations of its
     * edges and events, each once.
     */
    fun locations(message: JsonObject): List<HimLocation> {
        val byId = LinkedHashMap<String, HimLocation>()
        fun add(element: JsonElement?) {
            val l = element.obj() ?: return
            val crd = l["crd"].obj()
            val location = HimLocation(l["extId"].text(), l["name"].text(), crd?.get("x").long(), crd?.get("y").long())
            byId[location.extId ?: location.name ?: ""] = location
        }
        add(message["fLoc"])
        add(message["tLoc"])
        for (edge in message["edges"].list()) {
            add(edge.obj()?.get("fLoc"))
            add(edge.obj()?.get("tLoc"))
        }
        for (event in message["events"].list()) {
            add(event.obj()?.get("fLoc"))
            add(event.obj()?.get("tLoc"))
        }
        return byId.values.toList()
    }

    /** LOCAL if all locations are inside the box, TOUCHES if some, ELSEWHERE if none, UNKNOWN without a location. */
    fun scope(message: JsonObject, box: Box = Rules.VIENNA_BOX): Scope {
        val all = locations(message)
        if (all.isEmpty()) return Scope.UNKNOWN
        val inside = all.count { it.inside(box) }
        return when (inside) {
            all.size -> Scope.LOCAL
            0 -> Scope.ELSEWHERE
            else -> Scope.TOUCHES
        }
    }
}
