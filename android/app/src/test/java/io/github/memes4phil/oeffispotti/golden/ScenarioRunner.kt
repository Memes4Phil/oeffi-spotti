package io.github.memes4phil.oeffispotti.golden

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.engine.EngineState
import io.github.memes4phil.oeffispotti.core.engine.IncidentEngine
import io.github.memes4phil.oeffispotti.core.engine.LoggedPoll
import io.github.memes4phil.oeffispotti.core.engine.PollDelta
import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.engine.Replay
import io.github.memes4phil.oeffispotti.core.json.GoldenJson
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceState
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.source.HimAdapter
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import io.github.memes4phil.oeffispotti.core.source.WlAdapter
import java.io.File
import java.time.OffsetDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Runs the golden scenarios of fixtures/expected (incident rules, section 7) through the Kotlin core, the
 * same way tools/golden/scenario.mjs runs them through the reference reducer: every step is classified by
 * the source adapter, handed to one [IncidentEngine], and the final state is written with [GoldenJson].
 */
object ScenarioRunner {
    val OUTPUT_FILES = listOf("incidents.json", "events.json", "log.json", "health.json", "board.json")

    /** The fixtures folder of the repository, passed in by Gradle as the system property fixtures.dir. */
    val fixtures: File by lazy {
        val dir = System.getProperty("fixtures.dir")
        check(!dir.isNullOrBlank()) { "system property fixtures.dir is not set" }
        File(dir)
    }

    val expected: File get() = File(fixtures, "expected")

    /** Scenarios that read real ÖBB answers; the folder exists only on a machine that has them. */
    val localExpected: File get() = File(expected, "oebb")

    /** Folders of the tracked scenarios, sorted by name. */
    fun trackedScenarios(): List<File> = scenarioDirs(expected)

    /** Folders of the local ÖBB scenarios, sorted by name; empty when the folder is absent. */
    fun localScenarios(): List<File> = scenarioDirs(localExpected)

    private fun scenarioDirs(base: File): List<File> =
        base.listFiles().orEmpty().filter { File(it, "scenario.json").isFile }.sortedBy { it.name }

    /** What the transport delivered in one step. */
    enum class StepKind { ANSWER, REFUSED, NO_ANSWER, SKIPPED }

    class Step(val number: Int, val at: Long, val source: SourceId, val kind: StepKind, val input: PollInput)

    class Scenario(val name: String, val dir: File, val steps: List<Step>) {
        /** Time of the last step: the board is built as of then. */
        val asOf: Long get() = steps.last().at
    }

    /** Bodies a scenario names that do not exist on this machine (relative paths as written). */
    fun missingBodies(dir: File): List<String> {
        val root = Json.parseToJsonElement(File(dir, "scenario.json").readText(Charsets.UTF_8)).jsonObject
        val names = LinkedHashSet<String>()
        for (poll in root.getValue("polls").jsonArray) {
            val p = poll.jsonObject
            p.str("body")?.takeIf { it != SAME }?.let { names += it }
            for (op in p["patch"]?.jsonArray.orEmpty()) op.jsonObject.str("body")?.let { names += it }
        }
        return names.filter { !File(dir, it).isFile }
    }

    /** Reads a scenario folder: the polls of scenario.json with their patches applied and classified. */
    fun load(dir: File): Scenario {
        val root = Json.parseToJsonElement(File(dir, "scenario.json").readText(Charsets.UTF_8)).jsonObject
        val name = root.str("name") ?: dir.name
        val defaultMaxNum = root["sources"]?.jsonObject?.get("oebb")?.jsonObject?.get("maxNum")?.jsonPrimitive?.int ?: 100
        val cache = HashMap<String, String>()
        fun file(rel: String): String = cache.getOrPut(File(dir, rel).canonicalPath) { File(dir, rel).readText(Charsets.UTF_8) }
        val last = HashMap<SourceId, String>()
        val steps = root.getValue("polls").jsonArray.mapIndexed { index, element ->
            val number = index + 1
            val poll = element.jsonObject
            fun fail(why: String): Nothing = throw IllegalArgumentException("$name poll $number: $why")
            val forms = listOf("body" in poll || "status" in poll, "error" in poll, "skip" in poll).count { it }
            if (forms != 1) fail("exactly one of status+body, error, skip")
            if (poll["patch"] != null && poll["synthetic"] == null) fail("a patched step needs \"synthetic\"")
            val source = SourceId.ofToken(poll.str("source") ?: fail("no source")) ?: fail("unknown source")
            val at = OffsetDateTime.parse(poll.str("at") ?: fail("no time")).toInstant().toEpochMilli()
            fun step(kind: StepKind, result: PollResult, httpCode: Int = 0, bytes: Int = 0) =
                Step(number, at, source, kind, PollInput(source, at, at, "test", result, httpCode = httpCode, bytes = bytes))

            poll.str("error")?.let { return@mapIndexed step(StepKind.NO_ANSWER, PollResult.NoAnswer(it)) }
            poll.str("skip")?.let {
                return@mapIndexed step(StepKind.SKIPPED, if (it == "cancelled") PollResult.Cancelled else PollResult.Skipped(it))
            }
            var body: String = when (val ref = poll.str("body")) {
                SAME -> last[source] ?: fail("\"@same\" without a previous body")
                null -> ""
                else -> file(ref)
            }
            val patch = poll["patch"]?.jsonArray.orEmpty()
            if (patch.isNotEmpty()) body = applyPatch(body, source, patch.map { it.jsonObject }, ::file).toString()
            last[source] = body
            val status = poll["status"]?.jsonPrimitive?.int ?: 200
            val maxNum = poll["maxNum"]?.jsonPrimitive?.int ?: defaultMaxNum
            val answer = if (source == SourceId.OEBB) HimAdapter.read(status, body, maxNum) else WlAdapter.read(status, body)
            val bytes = body.toByteArray(Charsets.UTF_8).size
            when (answer) {
                is SourceAnswer.Ok -> step(StepKind.ANSWER, PollResult.Ok(answer), status, bytes)
                is SourceAnswer.Refused -> step(StepKind.REFUSED, PollResult.Refused(answer.why), status, bytes)
            }
        }
        require(steps.isNotEmpty()) { "$name has no polls" }
        return Scenario(name, dir, steps)
    }

    // ---------- patches: removeItems, addItemsFrom, setField ----------

    private const val SAME = "@same"

    private fun itemKey(source: SourceId) = if (source == SourceId.OEBB) "hid" else "name"

    private fun items(root: JsonObject, source: SourceId): JsonArray = if (source == SourceId.OEBB) {
        root.getValue("svcResL").jsonArray[0].jsonObject.getValue("res").jsonObject.getValue("msgL").jsonArray
    } else {
        root.getValue("data").jsonObject.getValue("trafficInfos").jsonArray
    }

    private fun withItems(root: JsonObject, source: SourceId, list: List<JsonElement>): JsonObject = if (source == SourceId.OEBB) {
        val services = root.getValue("svcResL").jsonArray
        val service = services[0].jsonObject
        val res = service.getValue("res").jsonObject
        val newService = JsonObject(service + ("res" to JsonObject(res + ("msgL" to JsonArray(list)))))
        JsonObject(root + ("svcResL" to JsonArray(listOf(newService) + services.drop(1))))
    } else {
        val data = root.getValue("data").jsonObject
        JsonObject(root + ("data" to JsonObject(data + ("trafficInfos" to JsonArray(list)))))
    }

    private fun JsonElement.id(key: String): String? = (this as? JsonObject)?.str(key)

    private fun applyPatch(body: String, source: SourceId, ops: List<JsonObject>, file: (String) -> String): JsonObject {
        var root = Json.parseToJsonElement(body).jsonObject
        val key = itemKey(source)
        val list = items(root, source).toMutableList()
        for (op in ops) {
            when (val kind = op.str("op")) {
                "removeItems" -> for (n in op.strings("names")) {
                    val k = list.indexOfFirst { it.id(key) == n }
                    require(k >= 0) { "removeItems: $n not found" }
                    list.removeAt(k)
                }
                "addItemsFrom" -> {
                    val ref = op.str("body") ?: error("addItemsFrom without body")
                    val other = items(Json.parseToJsonElement(file(ref)).jsonObject, source)
                    for (n in op.strings("names")) {
                        val item = other.firstOrNull { it.id(key) == n } ?: error("addItemsFrom: $n not in $ref")
                        val k = list.indexOfFirst { it.id(key) == n }
                        if (k >= 0) list[k] = item else list += item
                    }
                }
                "setField" -> {
                    val n = op.str("name") ?: error("setField without name")
                    val k = list.indexOfFirst { it.id(key) == n }
                    require(k >= 0) { "setField: $n not found" }
                    val path = (op.str("path") ?: error("setField without path")).split('.')
                    list[k] = setPath(list[k].jsonObject, path, op.getValue("value"))
                }
                else -> error("unknown patch op $kind")
            }
        }
        root = withItems(root, source, list)
        return root
    }

    private fun setPath(obj: JsonObject, path: List<String>, value: JsonElement): JsonObject {
        val head = path.first()
        if (path.size == 1) return JsonObject(obj + (head to value))
        val inner = obj[head] as? JsonObject ?: JsonObject(emptyMap())
        return JsonObject(obj + (head to setPath(inner, path.drop(1), value)))
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.strings(key: String): List<String> = this[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    // ---------- running ----------

    /** One step that should have left everything alone, and what it touched anyway. */
    class Violation(val step: Int, val what: String) {
        override fun toString() = "step $step: $what"
    }

    class Result(val scenario: Scenario, val state: EngineState, val deltas: List<PollDelta>, val violations: List<Violation>) {
        /** The five expected files of the live run. */
        val outputs: Map<String, String> by lazy {
            outputs(state, deltas.flatMap { it.events }, deltas.flatMap { it.rawChanges }, deltas.map { it.poll }, scenario.asOf)
        }

        /** The log a store would keep: every poll that was really sent, with its changes and payloads. */
        fun logged(): List<LoggedPoll> = deltas.mapNotNull { LoggedPoll.of(it) }
    }

    /**
     * Runs every step through one engine. With [reloadBetweenPolls] the state goes through its stored
     * form ([EngineState.copy]) between every two polls, as a store reload would do it.
     */
    fun run(scenario: Scenario, rules: Rules = Rules.V1, reloadBetweenPolls: Boolean = false): Result {
        var engine = IncidentEngine(EngineState.empty(), rules)
        val deltas = ArrayList<PollDelta>()
        val violations = ArrayList<Violation>()
        for (step in scenario.steps) {
            if (reloadBetweenPolls) engine = IncidentEngine(engine.state().copy(), rules)
            val quiet = step.kind != StepKind.ANSWER
            val before = if (quiet) snapshot(engine.state()) else null
            val delta = engine.apply(step.input)
            deltas += delta
            if (quiet) {
                if (delta.rawChanges.isNotEmpty()) violations += Violation(step.number, "${delta.rawChanges.size} log rows")
                if (delta.payloads.isNotEmpty()) violations += Violation(step.number, "${delta.payloads.size} payloads")
                if (delta.parts.isNotEmpty()) violations += Violation(step.number, "${delta.parts.size} parts in the delta")
                if (delta.incidents.isNotEmpty()) violations += Violation(step.number, "${delta.incidents.size} incidents in the delta")
                val touched = delta.events.filter { it.incidentId != null }
                if (touched.isNotEmpty()) violations += Violation(step.number, "events ${touched.map { "${it.type} ${it.incidentId}" }}")
                if (snapshot(engine.state()) != before) violations += Violation(step.number, "incidents or parts changed in the state")
            }
        }
        return Result(scenario, engine.state(), deltas, violations)
    }

    private fun snapshot(state: EngineState): Pair<List<Incident>, Any> =
        state.incidents().map { it.incident } to state.parts().sortedBy { it.part.id }

    /** Discards the derived state and folds the reducer again over the log of [live] (section 6, Replay). */
    fun replay(live: Result, rules: Rules = Rules.V1): Map<String, String> {
        val replayed = Replay.run(live.logged().asSequence(), rules)
        return outputs(
            replayed.state,
            replayed.deltas.flatMap { it.events },
            replayed.deltas.flatMap { it.rawChanges },
            replayed.deltas.map { it.poll },
            live.scenario.asOf,
        )
    }

    /**
     * The same five files for the live run restricted to what a log can give back: health lists only the
     * polls that were really sent.
     */
    fun liveAsLogged(live: Result): Map<String, String> = outputs(
        live.state,
        live.deltas.flatMap { it.events },
        live.deltas.flatMap { it.rawChanges },
        live.deltas.map { it.poll }.filter { it.sent },
        live.scenario.asOf,
    )

    fun outputs(state: EngineState, events: List<FeedEvent>, changes: List<RawChange>, polls: List<PollRecord>, asOf: Long): Map<String, String> {
        val incidents = state.incidents().map { it.incident }
        val open = incidents.filter { it.status != Status.RESOLVED }
        val hidden = open.count { it.scope == Scope.ELSEWHERE }
        val sources: List<SourceState> = state.sourceStates()
        return linkedMapOf(
            "incidents.json" to GoldenJson.incidents(incidents),
            "events.json" to GoldenJson.events(events),
            "log.json" to GoldenJson.log(changes),
            "health.json" to GoldenJson.health(polls, sources),
            "board.json" to GoldenJson.board(Board.build(open, emptyList(), hidden, asOf)),
        )
    }

    // ---------- comparing ----------

    /** Null when equal; otherwise the first differing line of [file] with both sides. */
    fun firstDifference(file: String, expected: String, actual: String): String? {
        if (expected == actual) return null
        val a = expected.split('\n')
        val b = actual.split('\n')
        var k = 0
        while (k < a.size && k < b.size && a[k] == b[k]) k++
        return "$file differs at line ${k + 1}: expected ${a.getOrNull(k) ?: "<end>"} | actual ${b.getOrNull(k) ?: "<end>"}"
    }

    /** Every difference between the expected files in [dir] and [outputs]; empty when all five are equal byte for byte. */
    fun compare(dir: File, outputs: Map<String, String>): List<String> = OUTPUT_FILES.mapNotNull { name ->
        val f = File(dir, name)
        if (!f.isFile) "$name missing" else firstDifference(name, f.readText(Charsets.UTF_8), outputs.getValue(name))
    }
}
