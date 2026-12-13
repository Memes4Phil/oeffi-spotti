package io.github.memes4phil.oeffispotti.core.json

import io.github.memes4phil.oeffispotti.core.Recorded
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.model.SourceId
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixed serialization of the golden files. */
class GoldenJsonTest {
    @Test
    fun theFormatIsTwoSpacesLineFeedsAndNullsWritten() {
        val value = Json.parseToJsonElement("""{"b":[1,{"x":null,"y":"Zeile 1\nZeile \"2\""}],"a":{},"c":[],"d":true,"e":"Störung"}""")
        val expected = listOf(
            "{",
            "  \"b\": [",
            "    1,",
            "    {",
            "      \"x\": null,",
            "      \"y\": \"Zeile 1\\nZeile \\\"2\\\"\"",
            "    }",
            "  ],",
            "  \"a\": {},",
            "  \"c\": [],",
            "  \"d\": true,",
            "  \"e\": \"Störung\"",
            "}",
            "",
        ).joinToString("\n")
        assertEquals(expected, GoldenJson.encode(value))
        assertEquals("[]\n", GoldenJson.encode(JsonArray(emptyList())))
        assertFalse(GoldenJson.encode(value).contains('\r'))
    }

    @Test
    fun instantsCarryMillisecondsAndTheLocalOffset() {
        assertEquals("\"2026-12-12T21:23:18.482+01:00\"", GoldenJson.instant(at("2026-12-12T21:23:18.482")).toString())
        assertEquals("\"2026-07-13T13:56:00.000+02:00\"", GoldenJson.instant(at("2026-07-13T13:56:00")).toString())
        assertEquals(JsonNull, GoldenJson.instant(null))
        assertEquals("\"2026-12-12T20:23:18.482+00:00\"", GoldenJson(ZoneId.of("UTC")).instant(at("2026-12-12T21:23:18.482")).toString())
    }

    @Test
    fun line31At1657InTheFormOfTheSpec() {
        val run = Run().also { it.wl(Recorded.pcAt, Recorded.pcAll4()) }
        val incident = run.incident("wl:lang:I20261212-0029")
        val text = GoldenJson.incidents(listOf(incident))
        val json = Json.parseToJsonElement(text).jsonArray.single().jsonObject
        // Keys in model order.
        assertEquals(
            listOf(
                "id", "key", "rulesVersion", "operator", "kind", "category", "status", "longRunning", "scope", "cause", "causeRaw", "effect",
                "effectRule", "severity", "title", "lines", "stops", "stations", "activePeriod", "expectedEnd", "displayUntil", "followUp",
                "text", "parts", "sources", "times", "firstSeenDetail", "end", "extra", "timeline",
            ),
            json.keys.toList(),
        )
        fun field(name: String) = json.getValue(name).toString()
        assertEquals("\"wl:lang:I20261212-0029@20261212T155738Z\"", field("id"))
        assertEquals("1", field("rulesVersion"))
        assertEquals("""{"alertCauseId":71,"alertCause":"vehicle on the line","reasonId":25,"reasonName":"Falschparker"}""", field("causeRaw"))
        assertEquals("""[{"id":131,"name":"31","type":"ptTram"}]""", field("lines"))
        assertEquals("[2160,2161,2162,2193,2195,2196,2198]", field("stops"))
        assertEquals("[]", field("stations"))
        assertEquals("""{"start":"2026-12-12T16:15:00.000+01:00","end":null}""", field("activePeriod"))
        assertEquals(
            """{"kind":"AT","at":"2026-12-12T17:09:00.000+01:00","precision":"MINUTE","from":"field:time.end","raw":"2026-12-12T17:09:00.000+0100"}""",
            field("expectedEnd"),
        )
        assertEquals("null", field("displayUntil"))
        assertEquals(
            """{"lang":"de","title":"31: Falschparker","body":"Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.","headRawId":"I20261212-0029-F01"}""",
            field("text"),
        )
        assertEquals(
            """{"statedStart":"2026-12-12T16:15:00.000+01:00","sourceCreated":null,"firstSeen":"2026-12-12T16:57:38.000+01:00","notified":null}""",
            field("times"),
        )
        assertEquals("""{"kind":"BASELINE","previousOkPoll":null,"pollGapMs":null}""", field("firstSeenDetail"))
        assertEquals("null", field("end"))
        assertEquals("{}", field("extra"))

        val part = json.getValue("parts").jsonArray.map { it.jsonObject }.single { it.getValue("key").toString() == "\"wl:kurz:131:a6cfad5728e1\"" }
        assertEquals(
            listOf(
                "id", "key", "type", "link", "open", "line", "text", "category", "effect", "effectRule", "severity", "stops", "copies",
                "statedStart", "displayUntil", "firstSeen", "lastSeen", "firstAbsent", "end",
            ),
            part.keys.toList(),
        )
        assertEquals("\"wl:kurz:131:a6cfad5728e1@20261212T155738Z\"", part.getValue("id").toString())
        assertEquals("""{"rule":"L1","pollAt":"2026-12-12T16:57:38.000+01:00","evidence":{"line":"31","by":"reason"}}""", part.getValue("link").toString())
        assertEquals("""{"lang":"de","title":null,"body":"Fahrtbehinderung\nFalschparker","headRawId":"R2160-131"}""", part.getValue("text").toString())
        assertEquals("[2160,2161,2162,2198]", part.getValue("stops").toString())
        assertEquals("\"2026-12-12T16:09:17.000+01:00\"", part.getValue("statedStart").toString())
        // Parts sorted by key, sources by raw id.
        val keys = json.getValue("parts").jsonArray.map { (it.jsonObject.getValue("key") as JsonPrimitive).content }
        assertEquals(keys.sorted(), keys)
        val sources = json.getValue("sources").jsonArray.map { it.jsonObject }
        assertEquals(8, sources.size)
        assertEquals(sources.map { (it.getValue("rawId") as JsonPrimitive).content }.sorted(), sources.map { (it.getValue("rawId") as JsonPrimitive).content })
        // The content hash is not written; it only has to be stable inside one implementation.
        assertEquals(listOf("feed", "category", "rawId", "part", "role", "n", "firstSeen", "lastSeen", "present"), sources[0].keys.toList())
        assertEquals(
            """{"feed":"wl.trafficInfoList","category":"stoerunglang","rawId":"I20261212-0029-F01","part":"wl:lang:I20261212-0029","role":"FOLLOW_UP","n":1,""" +
                """"firstSeen":"2026-12-12T16:57:38.000+01:00","lastSeen":"2026-12-12T16:57:38.000+01:00","present":true}""",
            sources[0].toString(),
        )
        assertFalse(text.contains("contentHash"))

        // Timeline entries have every field, nulls written.
        val timeline = json.getValue("timeline").jsonArray.map { it.jsonObject }
        val fields = listOf("at", "type", "rawId", "part", "n", "sourceAt", "rule", "evidence", "facets", "text")
        assertTrue(timeline.all { it.keys.toList() == fields })
        assertEquals(
            """{"at":"2026-12-12T16:57:38.000+01:00","type":"FIRST_SEEN","rawId":null,"part":null,"n":null,"sourceAt":null,"rule":null,"evidence":null,"facets":null,"text":null}""",
            timeline[0].toString(),
        )
        assertEquals(listOf("\"FOLLOW_UP\"", "\"I20261212-0029-F01\"", "1"), listOf("type", "rawId", "n").map { timeline[1].getValue(it).toString() })
        assertEquals("\"2026-12-12T16:20:00.000+01:00\"", timeline[1].getValue("sourceAt").toString())
        assertEquals("\"L1\"", timeline[2].getValue("rule").toString())
        assertEquals("\"wl:kurz:131:6d1fe5215ae8\"", timeline[2].getValue("part").toString())
        assertTrue(text.endsWith("]\n"))
        assertTrue(text.startsWith("[\n  {\n    \"id\": \"wl:lang:I20261212-0029@20261212T155738Z\",\n    \"key\": \"wl:lang:I20261212-0029\",\n"))
    }

    @Test
    fun eventsLogHealthAndBoard() {
        val t0 = at("2026-12-12T21:54:31.422")
        val run = Run()
        run.wlItems(t0)
        run.skipped(SourceId.WL, t0 + 10_000)
        val created = at("2026-12-12T21:54:00")
        val message = Wl.message("I20261212-0043", "95A", "Schadhaftes Fahrzeug", "Linie 95A: Unregelmäßige Intervalle in beiden Richtungen.", created, created = created, lineId = 495)
        run.wlItems(t0 + 30_113, message)

        val events = Json.parseToJsonElement(GoldenJson.events(run.events)).jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("id", "at", "pollId", "type", "source", "incidentId", "kind", "category", "severity", "audience", "catchUp", "wouldNotify", "notifiedAt", "title", "lines", "detail"),
            events[1].keys.toList(),
        )
        assertEquals(
            """{"id":2,"at":"2026-12-12T21:55:01.535+01:00","pollId":3,"type":"NEW","source":"wl","incidentId":"wl:lang:I20261212-0043@20261212T205501Z",""" +
                """"kind":"LINE","category":"DISRUPTION","severity":"INFO","audience":"MAIN","catchUp":false,"wouldNotify":true,"notifiedAt":null,""" +
                """"title":"95A: Schadhaftes Fahrzeug","lines":["95A"],"detail":{"lagMs":61535,"pollGapMs":30113}}""",
            events[1].toString(),
        )
        assertEquals("""{"incidents":0,"rawItems":0}""", events[0].getValue("detail").toString())
        assertEquals("null", events[0].getValue("incidentId").toString())

        assertEquals(
            """[{"poll":3,"source":"wl","rawId":"I20261212-0043","change":"APPEARED"}]""",
            Json.parseToJsonElement(GoldenJson.log(run.deltas.flatMap { it.rawChanges })).toString(),
        )

        val health = Json.parseToJsonElement(GoldenJson.health(run.deltas.map { it.poll }, run.engine.state().sourceStates())).jsonObject
        assertEquals(
            """{"pollId":2,"at":"2026-12-12T21:54:41.422+01:00","source":"wl","outcome":"SKIPPED","why":"gate","itemCount":null,"changed":false}""",
            health.getValue("polls").jsonArray[1].toString(),
        )
        // Only the sources that were polled at all.
        assertEquals(
            """[{"source":"wl","seeded":true,"lastAttemptAt":"2026-12-12T21:55:01.535+01:00","lastOkAt":"2026-12-12T21:55:01.535+01:00","outcome":"OK","why":"",""" +
                """"consecutiveFails":0,"down":false,"lastItemCount":1,"prevCounts":{"stoerunglang":1},"holds":{"stoerunglang":0}}]""",
            health.getValue("sources").toString(),
        )

        val board = Json.parseToJsonElement(GoldenJson.board(Board.build(run.open(), emptyList(), 0, t0 + 30_113))).jsonObject
        assertEquals(listOf("asOf", "sections", "lineStatus", "hiddenCount"), board.keys.toList())
        val now = board.getValue("sections").jsonArray[0].jsonObject
        assertEquals(listOf("id", "incidentCount", "rows", "stations"), now.keys.toList())
        val row = now.getValue("rows").jsonArray.single() as JsonObject
        assertEquals(
            listOf(
                "rowId", "incidentIds", "operator", "kind", "lines", "title", "severity", "effect", "effectRule", "status", "scope", "since",
                "expectedEnd", "displayUntil", "stopCount", "firstSeenKind",
            ),
            row.keys.toList(),
        )
        assertEquals("\"2026-12-12T21:54:00.000+01:00\"", row.getValue("since").toString())
        assertEquals("""[{"line":{"id":495,"name":"95A","type":"ptTram"},"worst":"INFO","incidentIds":["wl:lang:I20261212-0043@20261212T205501Z"]}]""", board.getValue("lineStatus").toString())
    }
}
