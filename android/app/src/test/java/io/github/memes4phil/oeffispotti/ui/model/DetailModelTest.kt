package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.engine.PartKeys
import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import io.github.memes4phil.oeffispotti.ui.StringsXml
import io.github.memes4phil.oeffispotti.ui.inBoth
import java.io.File
import java.time.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The timeline of the detail screen in words, in German and English, resolved against the real string files. */
class DetailModelTest {
    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(TimeFmt.VIENNA).toInstant().toEpochMilli()

    private val now = at("2026-12-13T16:30:00")
    private val t = at("2026-12-13T16:05:00")

    /** A run of two or more capitals is a type token, never a word of the timeline. */
    private val token = Regex("[A-Z]{2,}")

    private fun entry(type: String, n: Int? = null, facets: List<String>? = null, evidence: String? = null, sourceAt: Long? = null, text: SourceText? = null) =
        TimelineEntry(at = t, type = type, n = n, facets = facets, evidence = evidence, sourceAt = sourceAt, text = text)

    private fun event(type: FeedType, detail: JsonObject) = FeedEvent(
        id = 1, at = t, pollId = 1, type = type, source = SourceId.WL, incidentId = "wl:lang:T1@20261213T150400Z",
        kind = Kind.LINE, category = Category.DISRUPTION, severity = Severity.WARNING, audience = Audience.MAIN,
        catchUp = false, wouldNotify = false, notifiedAt = null, title = "Testmeldung", lines = listOf("18"), detail = detail,
    )

    /** The title and note of one entry, German first, each resolved with its own language. */
    private fun line(e: TimelineEntry, events: List<FeedEvent> = emptyList()): Pair<TimelineLine, TimelineLine> =
        DetailModel.timeline(listOf(e), events, now, Lang.DE).single() to DetailModel.timeline(listOf(e), events, now, Lang.EN).single()

    private fun notes(e: TimelineEntry, events: List<FeedEvent> = emptyList()): Pair<String?, String?> {
        val (de, en) = line(e, events)
        return de.note?.let { StringsXml.DE.resolve(it) } to en.note?.let { StringsXml.EN.resolve(it) }
    }

    @Test
    fun everyEntryTypeHasATitleInWords() {
        val expected = listOf(
            entry("FIRST_SEEN") to ("Hier zuerst gesehen" to "First seen here"),
            entry("ROOT") to ("Meldung der Leitstelle" to "Control-centre message"),
            entry("FOLLOW_UP", n = 2) to ("Folgemeldung 2" to "Follow-up 2"),
            entry("PART_JOINED") to ("Weiterer Teil dazugekommen" to "Another part joined"),
            entry("PART_ENDED") to ("Ein Teil ist beendet" to "A part ended"),
            entry("PART_BACK") to ("Ein Teil ist wieder da" to "A part is back"),
            entry("TEXT_CHANGED") to ("Text geändert" to "Text changed"),
            entry("SILENT_CHANGE") to ("Geändert ohne Eintrag" to "Changed without an entry"),
            entry("EVENT:NEW") to ("Neu" to "New"),
            entry("EVENT:UPDATED", facets = listOf("TEXT", "FOLLOW_UP")) to ("Geändert: Text, Folgemeldung" to "Changed: text, follow-up"),
            entry("EVENT:UPDATED") to ("Geändert" to "Changed"),
            entry("EVENT:ENDED") to ("Beendet" to "Ended"),
            entry("EVENT:REOPENED") to ("Wieder da" to "Back again"),
            entry("EVENT:STARTED") to ("Begonnen" to "Started"),
            entry("EVENT:MISSED") to ("Verpasst" to "Missed"),
            // No incident has these, and a type a later version may add is not shown by its token either.
            entry("EVENT:BASELINE") to ("Sonstiger Eintrag" to "Other entry"),
            entry("EVENT:SOURCE_DOWN") to ("Sonstiger Eintrag" to "Other entry"),
            entry("EVENT:SOURCE_BACK") to ("Sonstiger Eintrag" to "Other entry"),
            entry("EVENT:SOMETHING_ELSE") to ("Sonstiger Eintrag" to "Other entry"),
            entry("SOMETHING_ELSE") to ("Sonstiger Eintrag" to "Other entry"),
        )
        for ((e, words) in expected) {
            assertEquals(e.type, words, DetailModel.title(e).inBoth())
            val (de, en) = line(e)
            assertEquals(e.type, words, StringsXml.DE.resolve(de.title) to StringsXml.EN.resolve(en.title))
        }
    }

    /**
     * Every type the engine writes into a timeline, read from its source and from the golden files: a title of its
     * own, never "Sonstiger Eintrag", and no type token in either language.
     */
    @Test
    fun everyTypeTheEngineWritesHasItsOwnTitle() {
        val engine = File(mainJava(), "io/github/memes4phil/oeffispotti/core/engine/IncidentEngine.kt").readText()
        val literals = Regex("TimelineEntry\\([^)]*?type = \"([A-Z_]+)\"").findAll(engine).map { it.groupValues[1] }.toSet()
        assertTrue("timeline types found in the engine: $literals", literals.size >= 6)
        // ROOT and FOLLOW_UP are the roles of a control-centre item; "EVENT:" + the type of every event of an incident.
        assertTrue(engine.contains("type = p.ref.role") && engine.contains("type = \"EVENT:\" + p.type.name"))
        val roles = setOf(PartKeys.ROLE_ROOT, PartKeys.ROLE_FOLLOW_UP)
        val system = setOf(FeedType.BASELINE, FeedType.SOURCE_DOWN, FeedType.SOURCE_BACK)
        val events = FeedType.entries.filter { it !in system }.map { "EVENT:" + it.name }
        val golden = ScenarioRunner.trackedScenarios().flatMap { dir ->
            Json.parseToJsonElement(File(dir, "incidents.json").readText()).jsonArray.flatMap { incident ->
                incident.jsonObject["timeline"]?.jsonArray.orEmpty().map { it.jsonObject.getValue("type").jsonPrimitive.content }
            }
        }.toSet()
        assertTrue("timeline types in the golden files: $golden", golden.size >= 10)
        val other = UiText.res(R.string.tl_other).inBoth()
        for (type in literals + roles + events + golden) {
            val e = entry(type, n = 1, facets = listOf("TEXT", "SEVERITY", "EXPECTED_END", "LINES", "FOLLOW_UP", "CATEGORY", "PERIOD", "SCOPE", "EFFECT"))
            val (de, en) = DetailModel.title(e).inBoth()
            assertNotEquals(type, other, de to en)
            assertFalse("$type: $de", token.containsMatchIn(de))
            assertFalse("$type: $en", token.containsMatchIn(en))
        }
    }

    /** The case from the phone: line 18 got a follow-up, the update reads like its feed row. */
    @Test
    fun anUpdateReadsLikeTheFeed() {
        val facets = listOf("TEXT", "FOLLOW_UP")
        val update = event(
            FeedType.UPDATED,
            buildJsonObject {
                putJsonArray("facets") { add("TEXT"); add("FOLLOW_UP") }
                putJsonObject("from") { put("TEXT", "a1b2c3"); put("FOLLOW_UP", 0) }
                putJsonObject("to") { put("TEXT", "d4e5f6"); put("FOLLOW_UP", 1) }
            },
        )
        val e = entry("EVENT:UPDATED", facets = facets)
        val (de, en) = line(e, listOf(update))
        assertEquals("Geändert: Text, Folgemeldung", StringsXml.DE.resolve(de.title))
        assertEquals("Changed: text, follow-up", StringsXml.EN.resolve(en.title))
        // The same words as the feed row of the event.
        assertEquals(Labels.changed(facets).inBoth(), StringsXml.DE.resolve(de.title) to StringsXml.EN.resolve(en.title))
        // Below it the values that can be read; the text is a hash and is named in the title only.
        assertEquals("Folgemeldung: keine → 1" to "follow-up: none → 1", notes(e, listOf(update)))
        assertNull(de.text)

        // The whole timeline of those two polls, oldest first (entries of one poll keep their order), in English.
        val text = SourceText(title = "18: Testmeldung", body = "Linie 18: Fahrtbehinderung.", headRawId = "T1")
        val first = at("2026-12-13T16:04:26")
        val entries = listOf(
            TimelineEntry(at = t, type = "FOLLOW_UP", rawId = "T1-F01", n = 1, sourceAt = at("2026-12-13T16:05:00"), text = text),
            TimelineEntry(at = first, type = "FIRST_SEEN"),
            TimelineEntry(at = first, type = "ROOT", rawId = "T1", n = 0, sourceAt = at("2026-12-13T15:57:00"), text = text),
            TimelineEntry(at = first, type = "PART_JOINED", text = text),
            TimelineEntry(at = t, type = "EVENT:UPDATED", facets = facets),
        )
        val lines = DetailModel.timeline(entries, listOf(update), now, Lang.EN)
        assertEquals(
            listOf("First seen here", "Control-centre message", "Another part joined", "Follow-up 1", "Changed: text, follow-up"),
            lines.map { StringsXml.EN.resolve(it.title) },
        )
        assertEquals("created 15:57", StringsXml.EN.resolve(lines[1].note!!))
        assertEquals(text, lines[1].text)
        assertEquals("follow-up: none → 1", StringsXml.EN.resolve(lines[4].note!!))
        assertEquals("erstellt 16:05", StringsXml.DE.resolve(DetailModel.timeline(entries, listOf(update), now, Lang.DE)[3].note!!))
    }

    @Test
    fun updateValuesAreReadable() {
        val minutes = at("2026-12-13T22:11:00") / 60_000
        val facets = listOf("SEVERITY", "EXPECTED_END", "LINES", "TEXT")
        val update = event(
            FeedType.UPDATED,
            buildJsonObject {
                putJsonArray("facets") { facets.forEach { add(it) } }
                putJsonObject("from") { put("SEVERITY", "WARNING"); put("EXPECTED_END", "UNKNOWN"); put("LINES", "18"); put("TEXT", "a1") }
                putJsonObject("to") { put("SEVERITY", "SEVERE"); put("EXPECTED_END", "AT:$minutes"); put("LINES", "18,O"); put("TEXT", "b2") }
            },
        )
        val e = entry("EVENT:UPDATED", facets = facets)
        assertEquals(
            "Schwere: Warnung → Schwer\nerwartetes Ende: Ende unbekannt → 22:11\nLinien: 18 → 18, O" to
                "severity: Warning → Severe\nexpected end: End unknown → 22:11\nlines: 18 → 18, O",
            notes(e, listOf(update)),
        )
        assertEquals("Geändert: Schwere, erwartetes Ende, Linien, Text" to "Changed: severity, expected end, lines, text", DetailModel.title(e).inBoth())
        // A value missing on one side is a dash; without the event only the title is left.
        val half = event(FeedType.UPDATED, buildJsonObject { putJsonObject("to") { put("SEVERITY", "SEVERE") } })
        assertEquals("Schwere: – → Schwer" to "severity: – → Severe", notes(entry("EVENT:UPDATED", facets = listOf("SEVERITY")), listOf(half)))
        assertEquals(null to null, notes(e))
        // An update of another poll is not taken for this one.
        assertEquals(null to null, notes(e, listOf(update.copy(at = t - 30_000))))
    }

    @Test
    fun endsSayWhy() {
        val ended = event(FeedType.ENDED, buildJsonObject { put("evidence", "ABSENT_2") })
        assertEquals(
            "in zwei Antworten hintereinander nicht mehr enthalten" to "missing from two answers in a row",
            notes(entry("EVENT:ENDED"), listOf(ended)),
        )
        assertEquals(
            "von der Quelle als erledigt gemeldet" to "marked as resolved by the source",
            notes(entry("PART_ENDED", evidence = "SOURCE_STATUS")),
        )
        assertEquals(
            "Zwischen zwei Abrufen gemeldet und schon beendet" to "Reported and already ended between two checks",
            notes(entry("EVENT:MISSED")),
        )
        // Events without anything to add have no note and never carry a text.
        for (type in listOf("EVENT:NEW", "EVENT:REOPENED", "EVENT:STARTED", "FIRST_SEEN", "PART_BACK")) {
            val (de, en) = line(entry(type, text = SourceText(title = "x", body = "y", headRawId = "z")))
            assertNull(type, de.note)
            assertNull(type, en.note)
            assertNull(type, de.text)
        }
    }

    /** A silent change names the fields that have a word; a source field path is never shown. */
    @Test
    fun aSilentChangeNamesOnlyFieldsWithWords() {
        // The reason text of a lift or escalator changed: the most common silent change in the recordings.
        assertEquals("Grund" to "reason", notes(entry("SILENT_CHANGE", facets = listOf("attributes.reason"))))
        assertEquals("Grund" to "reason", notes(entry("SILENT_CHANGE", facets = listOf("attributes.reason", "time.lastUpdate"))))
        // ÖBB fields and every other path have no word: the title stands alone.
        for (fields in listOf(listOf("comp"), listOf("act"), listOf("prod"), listOf("time.lastUpdate"), emptyList(), null)) {
            assertEquals("$fields", null to null, notes(entry("SILENT_CHANGE", facets = fields)))
        }
    }

    /**
     * Every timeline of the scenarios (the tracked ones, and the local ÖBB ones where they exist), in both languages:
     * no title with a type token, no note with a source field path or a raw field or facet name.
     */
    @Test
    fun everyTimelineOfTheScenariosReadsAsWords() {
        val dirs = ScenarioRunner.trackedScenarios() + ScenarioRunner.localScenarios().filter { ScenarioRunner.missingBodies(it).isEmpty() }
        val path = Regex("[A-Za-z_]+\\.[A-Za-z_]+")
        var entries = 0
        var silent = 0
        for (dir in dirs) {
            val result = ScenarioRunner.run(ScenarioRunner.load(dir))
            val events = result.deltas.flatMap { it.events }
            for (incident in result.state.incidents().map { it.incident }) {
                val own = events.filter { it.incidentId == incident.id }
                for (e in incident.timeline) {
                    entries++
                    if (e.type == DetailModel.SILENT_CHANGE) silent++
                    val raw = e.facets.orEmpty().map { Regex("(?<![\\w.])" + Regex.escape(it) + "(?![\\w.])") }
                    for ((lang, strings) in listOf(Lang.DE to StringsXml.DE, Lang.EN to StringsXml.EN)) {
                        val line = DetailModel.timeline(listOf(e), own, now, lang).single()
                        val title = strings.resolve(line.title)
                        assertFalse("${dir.name} ${e.type}: $title", token.containsMatchIn(title))
                        val note = line.note?.let { strings.resolve(it) } ?: continue
                        assertFalse("${dir.name} ${e.type}: $note", path.containsMatchIn(note))
                        assertTrue("${dir.name} ${e.type}: $note", raw.none { it.containsMatchIn(note) })
                    }
                }
            }
        }
        assertTrue("timeline entries checked: $entries", entries > 500)
        assertTrue("silent changes checked: $silent", silent >= 20)
    }

    /** The main sources; Gradle runs unit tests in the module directory, the other two cover the repository layout. */
    private fun mainJava(): File =
        listOf(File("src/main/java"), File("app/src/main/java"), File("android/app/src/main/java")).first { it.isDirectory }
}
