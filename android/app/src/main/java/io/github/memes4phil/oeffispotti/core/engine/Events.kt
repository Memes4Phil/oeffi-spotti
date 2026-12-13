package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An event of an incident that this poll will write. */
internal class Pending(
    val inc: IncRec,
    val type: FeedType,
    val facets: List<String> = emptyList(),
    val from: Map<String, String> = emptyMap(),
    val to: Map<String, String> = emptyMap(),
)

/** Incident rules, section 4: order, audience and "would notify" of feed events. */
object Events {
    /** Events of one poll are written in this order of type, then kind, then incident id. */
    val TYPE_ORDER: List<FeedType> = listOf(
        FeedType.SOURCE_BACK, FeedType.STARTED, FeedType.UPDATED, FeedType.REOPENED, FeedType.NEW, FeedType.MISSED,
        FeedType.ENDED, FeedType.BASELINE,
    )
    val KIND_ORDER: List<Kind> = listOf(Kind.LINE, Kind.RAIL, Kind.STOP, Kind.LIFT, Kind.ESCALATOR)

    internal val ORDER: Comparator<Pending> =
        compareBy<Pending> { TYPE_ORDER.indexOf(it.type) }.thenBy { KIND_ORDER.indexOf(it.inc.kind) }.thenBy { it.inc.id }

    /**
     * HIDDEN for scope ELSEWHERE. MAIN for category DISRUPTION (except MISSED and STARTED), and for NEW,
     * ENDED, REOPENED of a long-running WORKS incident with scope LOCAL. Everything else QUIET.
     * BASELINE, SOURCE_DOWN and SOURCE_BACK have no incident and are SYSTEM.
     */
    fun audience(type: FeedType, category: Category, scope: Scope, longRunning: Boolean): Audience = when {
        type == FeedType.BASELINE || type == FeedType.SOURCE_DOWN || type == FeedType.SOURCE_BACK -> Audience.SYSTEM
        scope == Scope.ELSEWHERE -> Audience.HIDDEN
        category == Category.DISRUPTION && type != FeedType.MISSED && type != FeedType.STARTED -> Audience.MAIN
        category == Category.WORKS && longRunning && scope == Scope.LOCAL &&
            (type == FeedType.NEW || type == FeedType.ENDED || type == FeedType.REOPENED) -> Audience.MAIN
        else -> Audience.QUIET
    }

    /** NEW and REOPENED: a disruption for the main audience, unless it is catch-up and not severe. */
    fun wouldNotifyNew(category: Category, audience: Audience, catchUp: Boolean, severity: Severity): Boolean =
        category == Category.DISRUPTION && audience == Audience.MAIN && (!catchUp || severity == Severity.SEVERE)

    /** UPDATED: only for an announced incident whose severity rose or whose effect became NO_SERVICE. */
    fun wouldNotifyUpdate(announced: Boolean, facets: List<String>, from: Map<String, String>, to: Map<String, String>): Boolean {
        if (!announced) return false
        val rose = Facets.SEVERITY in facets && rank(to[Facets.SEVERITY]) > rank(from[Facets.SEVERITY])
        val stopped = Facets.EFFECT in facets && to[Facets.EFFECT] == Effect.NO_SERVICE.name
        return rose || stopped
    }

    private fun rank(severity: String?): Int = Severity.entries.firstOrNull { it.name == severity }?.ordinal ?: -1

    /** from and to of an UPDATED event: facet name to value; the follow-up number is written as a number. */
    internal fun facetValues(keys: List<String>, values: Map<String, String>?): JsonObject = JsonObject(
        keys.associateWithTo(LinkedHashMap<String, JsonElement>()) { key ->
            val value = values?.get(key)
            when {
                value == null -> JsonNull
                key == Facets.FOLLOW_UP -> value.toIntOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
                else -> JsonPrimitive(value)
            }
        },
    )

    internal fun strings(values: List<String>): JsonArray = JsonArray(values.map { JsonPrimitive(it) })

    internal fun obj(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(linkedMapOf(*pairs))

    internal fun num(value: Long?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

    internal fun str(value: String?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)
}
