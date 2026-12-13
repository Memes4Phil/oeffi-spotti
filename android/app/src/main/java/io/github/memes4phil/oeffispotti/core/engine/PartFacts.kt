package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.StationRef
import io.github.memes4phil.oeffispotti.core.source.HimAdapter
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.core.source.bool
import io.github.memes4phil.oeffispotti.core.source.int
import io.github.memes4phil.oeffispotti.core.source.list
import io.github.memes4phil.oeffispotti.core.source.obj
import io.github.memes4phil.oeffispotti.core.source.path
import io.github.memes4phil.oeffispotti.core.source.text
import io.github.memes4phil.oeffispotti.core.text.CauseWords
import io.github.memes4phil.oeffispotti.core.text.EffectMatch
import io.github.memes4phil.oeffispotti.core.text.EffectTable
import io.github.memes4phil.oeffispotti.core.text.ExpectedEndParser
import io.github.memes4phil.oeffispotti.core.text.Normalize
import io.github.memes4phil.oeffispotti.core.text.Rx
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The derived facts of one part, computed from the members that were present in the last poll that saw
 * it (incident rules, sections 2.2, 2.4 and 5). Stored with the part, so that a part that is merely held over an absence
 * keeps what was known about it.
 */
@Serializable
data class PartFacts(
    /** MESSAGE: at least one present member is not "resolved". Always true for the other types. */
    val live: Boolean = true,
    /**
     * MESSAGE: raw ids of the present members that are not "resolved", sorted. An end by source status needs
     * every one of them present and resolved (section 3.2, step 4).
     */
    val liveMembers: List<String> = emptyList(),
    /** DEVICE and HIM: LIFT, ESCALATOR or RAIL. */
    val kind: Kind? = null,
    val category: Category,
    val effect: Effect,
    val effectRule: String?,
    /** Position of the deciding row in the effect table; breaks ties between parts of equal severity. */
    val effectRow: Int,
    val severity: Severity,
    val cause: Cause,
    val causeRaw: JsonObject? = null,
    /** The member that decides text, severity and expected end. */
    val headRawId: String,
    val headN: Int = 0,
    /** MESSAGE, HIM, DEVICE: the source's title (for a device the station). */
    val title: String? = null,
    /** MESSAGE, HIM: the description; DISPLAY: the text as shown; DEVICE: the location. */
    val body: String? = null,
    /** MESSAGE, HIM: hash of the head text, compared as facet TEXT. */
    val textHash: String? = null,
    val reasonName: String? = null,
    /** MESSAGE: the part of the title after ": ". */
    val titleTail: String? = null,
    val lines: List<LineRef> = emptyList(),
    val stops: List<Int> = emptyList(),
    /** Members present in the last poll that saw the part. */
    val copies: Int = 1,
    val statedStart: Long? = null,
    val sourceCreated: Long? = null,
    /** MESSAGE: highest follow-up number among all members ever seen. */
    val followUp: Int = 0,
    /** MESSAGE with all present members resolved: their largest time.end. */
    val statedEnd: Long? = null,
    /**
     * The end the source states in a field, for the evidence of an end by absence: time.end of the head of an
     * active message, eDate + eTime of an ÖBB message, or displayUntil of a display text.
     */
    val fieldEnd: Long? = null,
    /** HIM: eDate + eTime. */
    val periodEnd: Long? = null,
    /** Length of the stated period, 0 when unknown. */
    val periodMs: Long = 0,
    val expectedEnd: ExpectedEnd = ExpectedEnd.UNKNOWN,
    /** DISPLAY: N1 of the text. */
    val normText: String? = null,
    /** DISPLAY: the line id in the item names (0 = none). */
    val lineId: Int? = null,
    /** DISPLAY: the line label used for linking. */
    val label: String? = null,
    /** DISPLAY: relatedLines | lineTable | id | headline. */
    val labelFrom: String? = null,
    val causeText: String? = null,
    val causeSlug: String? = null,
    /** DISPLAY: the text names no cause of its own. */
    val generic: Boolean = false,
    val displayUntil: Long? = null,
    /** DEVICE: the station name. */
    val station: String? = null,
    /** DEVICE: attributes.reason. */
    val reason: String? = null,
    /** DEVICE: the reason names construction or renewal. */
    val construction: Boolean = false,
    val scope: Scope = Scope.LOCAL,
    val stations: List<StationRef> = emptyList(),
    /** HIM: extId to station name, for the local database only. */
    val stationNames: Map<String, String> = emptyMap(),
    /** HIM: "sDate sTime eDate eTime sDaily eDaily", compared as facet PERIOD. */
    val periodSig: String? = null,
    /** HIM: "fromExtId|toExtId|scope", compared as facet SCOPE. */
    val scopeSig: String? = null,
    /** Kind-specific raw values for Incident.extra. */
    val extra: JsonObject = JsonObject(emptyMap()),
    /** Codes worth logging: comp_unknown, act_false. */
    val notes: List<String> = emptyList(),
)

/** A raw item of the current poll together with its part reference. */
class PresentItem(val item: RawItem, val ref: PartRef)

/** Computes [PartFacts]. Pure: everything comes in as arguments. */
object PartFactsBuilder {
    private val LIFT = Rx.ofIgnoreCase("personenlift|aufzug|${Rx.B}lift${Rx.B}")
    private val ESCALATOR = Rx.ofIgnoreCase("rolltreppe|fahrtreppe")
    private val CONSTRUCTION = Rx.ofIgnoreCase("bauarbeiten|erneuerung")
    private val TAG = Regex("<[^>]+>")

    class Result(val facts: PartFacts, val minStart: Long?)

    /**
     * @param present the members present in this poll (never empty)
     * @param previous the facts of the last poll that saw the part, null for a new part
     * @param minStart DISPLAY: smallest time.start ever seen on a copy; HIM: earliest publication ever seen
     * @param rootSeen MESSAGE: the root item is or was a member
     * @param maxN MESSAGE: highest follow-up number among all members ever seen
     * @param heldOver MESSAGE: members that were live in the previous successful poll and are missing for the first
     * time, as they were then; they keep their lines for this poll (section 2.2, W1)
     */
    fun describe(
        type: PartType,
        ref: PartRef,
        present: List<PresentItem>,
        previous: PartFacts?,
        minStart: Long?,
        rootSeen: Boolean,
        maxN: Int,
        lineTable: Map<Int, LineRef>,
        rules: Rules,
        heldOver: List<PresentItem> = emptyList(),
    ): Result {
        val zone = SourceTime.zone(rules)
        return when (type) {
            PartType.MESSAGE -> Result(message(present, previous, rootSeen, maxN, rules, zone, heldOver), null)
            PartType.DISPLAY -> display(ref, present, minStart, lineTable, rules, zone)
            PartType.DEVICE -> Result(device(ref, present.first().item, zone), null)
            PartType.HIM -> him(present.first().item, previous, minStart, rules, zone)
        }
    }

    private fun message(
        present: List<PresentItem>,
        previous: PartFacts?,
        rootSeen: Boolean,
        maxN: Int,
        rules: Rules,
        zone: ZoneId,
        heldOver: List<PresentItem>,
    ): PartFacts {
        val liveMembers = present.filter { it.item.json["status"].text() != "resolved" }
        val pool = liveMembers.ifEmpty { present }
        // The head member: the highest follow-up number among the members that are not resolved.
        val order = compareByDescending<PresentItem> { it.ref.n }.thenBy { it.item.rawId }
        val head = pool.sortedWith(order).first()
        val r = head.item.json
        val live = liveMembers.isNotEmpty()
        val title = r["title"].text()
        val body = r["description"].text()
        val reasonName = r["reasonName"].text()?.takeIf { it.isNotEmpty() && it != "undefined" }
        val titleTail = title?.takeIf { it.contains(": ") }?.substringAfter(": ")
        // The lines are the union over the live members, held-over ones included, the head's first: a follow-up adds
        // lines and never narrows them (decision 2026-12-13, build 7).
        val lines = LinkedHashMap<String, LineRef>()
        for (m in listOf(head) + (pool + heldOver).filter { it !== head }.sortedWith(order)) {
            for (l in linesOf(m.item.json)) lines.putIfAbsent(l.name, l)
        }
        val start = SourceTime.wl(r.path("time", "start").text())
        val endRaw = r.path("time", "end").text()
        val end = SourceTime.wl(endRaw)
        val period = if (start != null && end != null) end - start else 0L
        val category = if (CauseWords.isPlannedCause(reasonName) || CauseWords.isPlannedCause(titleTail) || (live && period >= rules.messageWorksMs)) {
            Category.WORKS
        } else {
            Category.DISRUPTION
        }
        val effect = EffectTable.of(body?.takeIf { it.isNotEmpty() } ?: title, category)
        val expectedEnd = if (live) ExpectedEndParser.ofMessage(body, start, endRaw, zone) else ExpectedEnd.UNKNOWN
        val root = present.firstOrNull { it.ref.n == 0 }
        val sourceCreated = when {
            root != null -> SourceTime.wl(root.item.json.path("time", "created").text())
            rootSeen -> previous?.sourceCreated
            else -> null
        }
        return PartFacts(
            live = live,
            liveMembers = liveMembers.map { it.item.rawId }.sorted(),
            category = category,
            effect = effect.effect, effectRule = effect.rule, effectRow = effect.row, severity = effect.severity,
            cause = CauseWords.ofAlertCause(r["alertCause"].text()),
            causeRaw = JsonObject(
                linkedMapOf(
                    "alertCauseId" to (r["alertCauseId"] ?: JsonNull),
                    "alertCause" to (r["alertCause"] ?: JsonNull),
                    "reasonId" to (r["reasonId"] ?: JsonNull),
                    "reasonName" to (r["reasonName"] ?: JsonNull),
                ),
            ),
            headRawId = head.item.rawId, headN = head.ref.n,
            title = title, body = body,
            textHash = Normalize.headHash(title, body),
            reasonName = reasonName, titleTail = titleTail,
            lines = lines.values.toList(),
            stops = stops(present),
            copies = present.size,
            statedStart = start,
            sourceCreated = sourceCreated,
            followUp = maxN,
            statedEnd = if (live) null else present.mapNotNull { SourceTime.wl(it.item.json.path("time", "end").text()) }.maxOrNull(),
            // time.end of the head while it is active, also when the text states an estimate or no end (section 3.2, step 3).
            fieldEnd = if (live) end else null,
            periodMs = period,
            expectedEnd = expectedEnd,
        )
    }

    /** The lines one control-centre item names: relatedLinesDetails, else relatedLines. */
    private fun linesOf(r: JsonObject): List<LineRef> {
        val details = r["relatedLinesDetails"].list().mapNotNull { entry ->
            val o = entry.obj() ?: return@mapNotNull null
            val name = o["lineName"].text() ?: return@mapNotNull null
            LineRef(o["lineId"].int(), name, o["vehicleType"].text())
        }
        return details.ifEmpty { r["relatedLines"].list().mapNotNull { it.text() }.map { LineRef(null, it, null) } }
    }

    private fun display(
        ref: PartRef,
        present: List<PresentItem>,
        minBefore: Long?,
        lineTable: Map<Int, LineRef>,
        rules: Rules,
        zone: ZoneId,
    ): Result {
        val sorted = present.sortedBy { it.item.rawId }
        // Shown text: the title of the present copy with the smallest name.
        val first = sorted.first()
        val text = first.item.json["title"].text().orEmpty()
        val norm = Normalize.n1(text)
        val cause = CauseWords.ofDisplay(norm)
        val fromFields = sorted.firstNotNullOfOrNull { it.item.json["relatedLines"].list().firstOrNull().text()?.takeIf { l -> l.isNotEmpty() } }
        val lineId = ref.lineId
        val label: String?
        val labelFrom: String?
        when {
            fromFields != null -> { label = fromFields; labelFrom = "relatedLines" }
            lineId != null && lineId != 0 && lineTable.containsKey(lineId) -> { label = lineTable.getValue(lineId).name; labelFrom = "lineTable" }
            lineId != null && lineId != 0 -> { label = "#$lineId"; labelFrom = "id" }
            lineId == 0 && cause.headlineLine != null -> { label = cause.headlineLine; labelFrom = "headline" }
            else -> { label = null; labelFrom = null }
        }
        val starts = present.mapNotNull { SourceTime.wl(it.item.json.path("time", "start").text()) }
        val minStart = (starts + listOfNotNull(minBefore)).minOrNull()
        // The end of a copy says something only when its lifetime is not the default of about 59 minutes.
        val stated = present.mapNotNull { p ->
            val s = SourceTime.wl(p.item.json.path("time", "start").text())
            val e = SourceTime.wl(p.item.json.path("time", "end").text()) ?: return@mapNotNull null
            if (s != null && e - s >= rules.displayDefaultLifetimeMinMs && e - s <= rules.displayDefaultLifetimeMaxMs) null else e
        }
        val displayUntil = stated.maxOrNull()
        val maxEnd = present.mapNotNull { SourceTime.wl(it.item.json.path("time", "end").text()) }.maxOrNull()
        // The stated period for long-running (section 2.5): the earliest start ever seen to the latest present end.
        val period = if (maxEnd != null && minStart != null) maxEnd - minStart else 0L
        // The duration branch of the category measures this sighting only: the earliest start to the latest end of
        // the present copies, so that copies re-stamped for hours never add up to planned works. A demonstration
        // stays DISRUPTION however long its copies run.
        val presentMinStart = starts.minOrNull()
        val sighting = if (maxEnd != null && presentMinStart != null) maxEnd - presentMinStart else 0L
        val textCause = CauseWords.ofDisplayText(norm)
        val byDuration = textCause != Cause.DEMONSTRATION && sighting >= rules.displayWorksMs
        val planned = CauseWords.isPlannedCause(cause.cause) || CauseWords.isPlannedNotice(norm) || byDuration
        val category = if (planned) Category.WORKS else Category.DISRUPTION
        val effect = EffectTable.of(norm, category)
        val facts = PartFacts(
            category = category,
            effect = effect.effect, effectRule = effect.rule, effectRow = effect.row, severity = effect.severity,
            cause = textCause,
            headRawId = first.item.rawId,
            body = text,
            stops = stops(present),
            copies = present.size,
            statedStart = minStart,
            fieldEnd = displayUntil,
            periodMs = period,
            expectedEnd = ExpectedEndParser.ofDisplay(norm, minStart, zone),
            normText = norm,
            lineId = lineId,
            label = label, labelFrom = labelFrom,
            causeText = cause.cause, causeSlug = Normalize.slug(cause.cause), generic = cause.generic,
            displayUntil = displayUntil,
        )
        return Result(facts, minStart)
    }

    private fun device(ref: PartRef, item: RawItem, zone: ZoneId): PartFacts {
        val r = item.json
        val attributes = r["attributes"].obj()
        val reason = attributes?.get("reason").text().orEmpty()
        val station = attributes?.get("station").text() ?: r["title"].text()
        val lines = r["relatedLines"].list().mapNotNull { it.text() }
            .filter { CauseWords.LINE_LABEL.matches(it) }.distinct().map { LineRef(null, it, null) }
        // The outage window is kept as written and used for nothing.
        val window = attributes?.get("ausVon")?.takeIf { !it.text().isNullOrEmpty() }?.let { from ->
            JsonObject(linkedMapOf("ausVon" to from, "ausBis" to (attributes["ausBis"] ?: JsonNull)))
        }
        val extra = linkedMapOf<String, JsonElement>(
            "window" to (window ?: JsonNull),
            "deviceId" to (r["elevatorId"] ?: JsonNull),
            "station" to (station?.let { JsonPrimitive(it) } ?: JsonNull),
        )
        return PartFacts(
            kind = ref.kind,
            category = Category.FACILITY,
            effect = EffectTable.FACILITY.effect, effectRule = EffectTable.FACILITY.rule, effectRow = EffectTable.FACILITY.row,
            severity = EffectTable.FACILITY.severity,
            cause = CauseWords.ofDeviceReason(reason),
            causeRaw = attributes?.get("reason")?.takeIf { it !is JsonNull }?.let { JsonObject(mapOf("reason" to it)) },
            headRawId = item.rawId,
            title = r["title"].text(), body = r["description"].text(),
            lines = lines,
            stops = stops(listOf(PresentItem(item, ref))),
            expectedEnd = ExpectedEndParser.ofDevice(reason, zone),
            station = station,
            reason = reason,
            construction = CONSTRUCTION.containsMatchIn(reason),
            extra = JsonObject(extra),
        )
    }

    private fun him(item: RawItem, previous: PartFacts?, minBefore: Long?, rules: Rules, zone: ZoneId): Result {
        val r = item.json
        val head = r["head"].text()
        val text = r["text"].text()
        val plainHead = stripTags(head)
        val plainText = stripTags(text)
        val flat = "$plainHead $plainText"
        val comp = r["comp"].text().orEmpty()
        val scope = HimAdapter.scope(r, rules.viennaBox)
        val kind = when {
            LIFT.containsMatchIn(head.orEmpty()) -> Kind.LIFT
            ESCALATOR.containsMatchIn(head.orEmpty()) -> Kind.ESCALATOR
            else -> Kind.RAIL
        }
        val category = when {
            comp.contains("BAU") -> Category.WORKS
            kind != Kind.RAIL -> Category.FACILITY
            else -> Category.DISRUPTION
        }
        val effect: EffectMatch = if (category == Category.FACILITY) EffectTable.FACILITY else EffectTable.of(flat, category)
        val start = SourceTime.him(r["sDate"].text(), r["sTime"].text(), zone)
        val end = SourceTime.him(r["eDate"].text(), r["eTime"].text(), zone)
        val channels = r["pubChL"].list().mapNotNull { it.obj() }
        val published = channels.mapNotNull { SourceTime.him(it["fDate"].text(), it["fTime"].text(), zone) }
        val minPublished = (published + listOfNotNull(minBefore)).minOrNull()
        // Earliest publication ever observed; without one the first modification time that was seen.
        val sourceCreated = minPublished ?: previous?.sourceCreated ?: SourceTime.him(r["lModDate"].text(), r["lModTime"].text(), zone)
        val expectedEnd = ExpectedEndParser.ofHim(flat, end, listOfNotNull(r["eDate"].text(), r["eTime"].text()).joinToString(" "))
        val locations = HimAdapter.locations(r)
        val notes = ArrayList<String>()
        if (!comp.contains("BAU") && !comp.contains("ADHOC")) notes += "comp_unknown"
        if (r["act"].bool() == false) notes += "act_false"
        val facts = PartFacts(
            kind = kind,
            category = category,
            effect = effect.effect, effectRule = effect.rule, effectRow = effect.row, severity = effect.severity,
            cause = when (category) {
                Category.WORKS -> Cause.CONSTRUCTION
                Category.FACILITY -> Cause.TECHNICAL_PROBLEM
                else -> Cause.UNKNOWN_CAUSE
            },
            causeRaw = JsonObject(
                linkedMapOf(
                    "comp" to JsonPrimitive(comp),
                    "cat" to (r["cats"] ?: JsonNull),
                    "prio" to (r["prio"] ?: JsonNull),
                ),
            ),
            headRawId = item.rawId,
            title = head, body = text,
            textHash = Normalize.headHash(plainHead, plainText),
            statedStart = start,
            sourceCreated = sourceCreated,
            // eDate + eTime as stated, also when the text says no end can be given.
            fieldEnd = end,
            periodEnd = end,
            periodMs = if (start != null && end != null) end - start else 0L,
            expectedEnd = expectedEnd,
            scope = scope,
            stations = locations.map { StationRef(it.extId ?: "name:${it.name.orEmpty()}", it.inside(rules.viennaBox)) },
            stationNames = locations.filter { it.extId != null && it.name != null }.associate { it.extId!! to it.name!! },
            periodSig = listOf("sDate", "sTime", "eDate", "eTime", "sDaily", "eDaily").joinToString(" ") { r[it].text().orEmpty() },
            scopeSig = listOf(r.path("fLoc", "extId").text().orEmpty(), r.path("tLoc", "extId").text().orEmpty(), scope.name).joinToString("|"),
            notes = notes,
        )
        return Result(facts, minPublished)
    }

    private fun stripTags(text: String?): String = text.orEmpty().replace(TAG, " ")

    private fun stops(present: List<PresentItem>): List<Int> =
        present.flatMap { it.item.json["relatedStops"].list().mapNotNull { stop -> stop.int() } }.distinct().sorted()
}
