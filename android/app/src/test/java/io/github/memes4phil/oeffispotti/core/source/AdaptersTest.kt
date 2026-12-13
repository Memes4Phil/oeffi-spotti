package io.github.memes4phil.oeffispotti.core.source

import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.Recorded
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.at
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.SourceId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Both adapters on healthy and unhealthy bodies, with the refusal tokens of the phase 0 sources. */
class AdaptersTest {
    private fun wlWhy(code: Int, body: String): String = (WlAdapter.read(code, body) as SourceAnswer.Refused).why

    private fun himWhy(code: Int, body: String): String = (HimAdapter.read(code, body, 100) as SourceAnswer.Refused).why

    // --- Wiener Linien --------------------------------------------------------------------------

    @Test
    fun recordedFourCategoryAnswerGives113ItemsWithTheirCategories() {
        val answer = WlAdapter.read(200, Recorded.pcAll4()) as SourceAnswer.Ok
        assertEquals(113, answer.items.size)
        assertEquals(
            mapOf("stoerunglang" to 4, "stoerungkurz" to 75, "aufzugsinfo" to 8, "fahrtreppeninfo" to 26),
            answer.items.groupingBy { it.category }.eachCount(),
        )
        assertEquals(113, answer.items.map { it.rawId }.toSet().size)
        assertTrue(answer.items.all { it.source == SourceId.WL && it.contentHash.length == 16 })
        assertFalse(answer.capped)
        assertTrue(answer.anomalies.isEmpty())
        assertEquals(at("2026-12-12T16:57:38"), answer.serverTime)
    }

    @Test
    fun recordedDefaultAnswerHasNoEscalators() {
        val answer = WlAdapter.read(200, Recorded.pcDefault()) as SourceAnswer.Ok
        assertEquals(87, answer.items.size)
        assertEquals(0, answer.items.count { it.category == "fahrtreppeninfo" })
    }

    @Test
    fun emptyListIsHealthy() {
        val body = """{"data":{"trafficInfos":[]},"message":{"value":"OK","messageCode":1,"serverTime":"2026-12-12T16:58:43.000+0100"}}"""
        val answer = WlAdapter.read(200, body) as SourceAnswer.Ok
        assertEquals(0, answer.items.size)
        assertEquals(at("2026-12-12T16:58:43"), answer.serverTime)
    }

    @Test
    fun errorEnvelopeIsRefusedWithItsMessageCode() {
        assertEquals("mc_316", wlWhy(200, """{"data":{},"message":{"value":"Error","messageCode":316,"serverTime":"2026-12-12T17:00:00.000+0100"}}"""))
        assertEquals("mc_none", wlWhy(200, """{"data":{"trafficInfos":[]}}"""))
        assertEquals("no_data", wlWhy(200, """{"message":{"value":"OK","messageCode":1}}"""))
    }

    @Test
    fun nonJsonAndHtmlBodiesAreRefused() {
        assertEquals("non_json", wlWhy(200, "<!DOCTYPE html><html><head><title>Wartung</title></head><body>Bitte später</body></html>"))
        assertEquals("non_json", wlWhy(200, ""))
        assertEquals("non_json", wlWhy(200, "[1,2,3]"))
        assertEquals("non_json", wlWhy(200, "{\"data\":"))
    }

    @Test
    fun anErrorStatusIsRefusedWhateverTheBody() {
        assertEquals("http_403", wlWhy(403, "<html><body>Forbidden</body></html>"))
        assertEquals("http_403", wlWhy(403, Recorded.pcAll4()))
        assertEquals("http_500", wlWhy(500, "{}"))
    }

    @Test
    fun itemsWithoutNameAreSkippedAndARepeatedNameKeepsTheFirst() {
        val first = Wl.display(1, 5, "Fahrtbehinderung\nFalschparker", at("2026-12-12T16:00:00"), line = "5")
        val second = Wl.display(1, 5, "Verkehrsunfall\nUmleitung", at("2026-12-12T16:00:00"), line = "5")
        val nameless = JsonObject(first - "name")
        val answer = WlAdapter.read(200, Wl.body(first, nameless, second)) as SourceAnswer.Ok
        assertEquals(1, answer.items.size)
        assertEquals("Fahrtbehinderung\nFalschparker", (answer.items[0].json["title"] as JsonPrimitive).content)
        assertEquals(listOf("item_without_name", "duplicate_name"), answer.anomalies.map { it.code })
        assertNull(answer.anomalies[0].rawId)
        assertEquals("R1-5", answer.anomalies[1].rawId)
    }

    @Test
    fun categoryComesFromTheListOfTheAnswerElseFromTheFallback() {
        val item = Wl.display(1, 5, "Fahrtbehinderung\nFalschparker", null)
        // No category list: id 3 is stoerungkurz.
        assertEquals("stoerungkurz", (WlAdapter.read(200, Wl.body(item)) as SourceAnswer.Ok).items[0].category)
        val renamed = """{"data":{"trafficInfoCategories":[{"id":3,"name":"kurzinfo"}],"trafficInfos":[$item]},"message":{"messageCode":1}}"""
        assertEquals("kurzinfo", (WlAdapter.read(200, renamed) as SourceAnswer.Ok).items[0].category)
        val unknown = JsonObject(item + ("refTrafficInfoCategoryId" to JsonPrimitive(9)))
        assertEquals("unknown", (WlAdapter.read(200, Wl.body(unknown)) as SourceAnswer.Ok).items[0].category)
    }

    // --- HimSearch (hand-written input only) ----------------------------------------------------

    private val works = Him.Msg(9000001, "Bauarbeiten Probestrecke", "Zwischen Mitte und Nord fahren keine Züge.", from = Him.INSIDE_A, to = Him.INSIDE_B)
    private val far = Him.Msg(9000002, "Umleitung im Westen", "Die Züge werden umgeleitet.", from = Him.OUTSIDE_A, to = Him.OUTSIDE_B)
    private val touching = Him.Msg(
        9000003, "Fernverkehr", "Geänderte Fahrzeiten.", from = Him.INSIDE_A, to = Him.OUTSIDE_A,
        edges = listOf(Him.INSIDE_A to Him.OUTSIDE_A),
    )
    private val nowhere = Him.Msg(9000004, "Hinweis", "Allgemeine Information.")

    private fun items(vararg messages: Him.Msg, maxNum: Int = 100): List<RawItem> = (HimAdapter.read(200, Him.body(*messages), maxNum) as SourceAnswer.Ok).items

    @Test
    fun healthyAnswerGivesOneItemPerMessage() {
        val answer = HimAdapter.read(200, Him.body(works, far), 100) as SourceAnswer.Ok
        assertEquals(listOf("HIM_FREETEXT_9000001", "HIM_FREETEXT_9000002"), answer.items.map { it.rawId })
        assertTrue(answer.items.all { it.source == SourceId.OEBB && it.category == "him" })
        assertFalse(answer.capped)
        assertTrue(answer.anomalies.isEmpty())
    }

    @Test
    fun himErrorsMapToRefusals() {
        assertEquals("http_403", himWhy(403, ""))
        assertEquals("http_500", himWhy(500, "{}"))
        assertEquals("non_json", himWhy(200, "<html><body>Wartung</body></html>"))
        assertEquals("err_AUTH", himWhy(200, """{"ver":"1.88","err":"AUTH","errTxt":"x"}"""))
        assertEquals("err_none", himWhy(200, """{"ver":"1.88"}"""))
        assertEquals("no_svc", himWhy(200, """{"err":"OK","svcResL":[]}"""))
        assertEquals("svc_H890", himWhy(200, """{"err":"OK","svcResL":[{"meth":"HimSearch","err":"H890"}]}"""))
    }

    @Test
    fun answerWithoutMessagesIsHealthyAndEmpty() {
        val answer = HimAdapter.read(200, """{"err":"OK","svcResL":[{"meth":"HimSearch","err":"OK","res":{}}]}""", 100) as SourceAnswer.Ok
        assertEquals(0, answer.items.size)
        assertFalse(answer.capped)
    }

    @Test
    fun asManyMessagesAsAskedForIsCapped() {
        assertTrue((HimAdapter.read(200, Him.body(works, far), 2) as SourceAnswer.Ok).capped)
        assertFalse((HimAdapter.read(200, Him.body(works, far), 3) as SourceAnswer.Ok).capped)
    }

    @Test
    fun indicesAreReplacedByWhatTheyPointTo() {
        val json = items(touching).single().json
        for (gone in listOf("fLocX", "tLocX", "edgeRefL", "eventRefL", "catRefL", "icoX")) assertFalse(gone, json.containsKey(gone))
        assertEquals("9900001", ((json.getValue("fLoc") as JsonObject).getValue("extId") as JsonPrimitive).content)
        assertEquals("9900003", ((json.getValue("tLoc") as JsonObject).getValue("extId") as JsonPrimitive).content)
        val edge = (json.getValue("edges") as JsonArray).single() as JsonObject
        assertEquals("9900003", ((edge.getValue("tLoc") as JsonObject).getValue("extId") as JsonPrimitive).content)
        assertFalse(edge.containsKey("fLocX"))
        assertEquals("[1]", json.getValue("cats").toString())
        val channel = (json.getValue("pubChL") as JsonArray).single() as JsonObject
        assertFalse(channel.containsKey("uRefL"))
        assertEquals("20261120", (channel.getValue("fDate") as JsonPrimitive).content)
    }

    @Test
    fun anUnrelatedMessageEnteringTheListDoesNotChangeTheOtherHashes() {
        val before = items(works, touching).associate { it.rawId to it.contentHash }
        // The new message stands first and brings its own locations, so every index of the others moves.
        val after = items(far, works, touching).associate { it.rawId to it.contentHash }
        assertEquals(before.getValue("HIM_FREETEXT_9000001"), after.getValue("HIM_FREETEXT_9000001"))
        assertEquals(before.getValue("HIM_FREETEXT_9000003"), after.getValue("HIM_FREETEXT_9000003"))
        // A real change of one message changes its hash and only its hash.
        val changed = items(far, Him.Msg(9000001, works.head, works.text, from = Him.INSIDE_A, to = Him.INSIDE_B, prod = 2), touching)
            .associate { it.rawId to it.contentHash }
        assertNotEquals(after.getValue("HIM_FREETEXT_9000001"), changed.getValue("HIM_FREETEXT_9000001"))
        assertEquals(after.getValue("HIM_FREETEXT_9000003"), changed.getValue("HIM_FREETEXT_9000003"))
    }

    @Test
    fun scopeClassesFromTheCoordinateBox() {
        fun scope(message: Him.Msg): Scope = HimAdapter.scope(items(message).single().json)
        assertEquals(Scope.LOCAL, scope(works))
        assertEquals(Scope.TOUCHES, scope(touching))
        assertEquals(Scope.ELSEWHERE, scope(far))
        assertEquals(Scope.UNKNOWN, scope(nowhere))
        // An edge outside the box turns a local message into one that only touches Vienna.
        assertEquals(
            Scope.TOUCHES,
            scope(Him.Msg(9000005, "Strecke", "Text", from = Him.INSIDE_A, to = Him.INSIDE_B, edges = listOf(Him.INSIDE_B to Him.OUTSIDE_B))),
        )
        // The borders of the box belong to it.
        val corner = Him.Loc("9900009", "Eckpunkt", 16_180_000, 48_330_000)
        assertEquals(Scope.LOCAL, scope(Him.Msg(9000006, "Ecke", "Text", from = corner)))
        val justOutside = Him.Loc("9900010", "Knapp daneben", 16_179_999, 48_200_000)
        assertEquals(Scope.ELSEWHERE, scope(Him.Msg(9000007, "Daneben", "Text", from = justOutside)))
    }

    @Test
    fun locationsOfAMessageAreListedOnce() {
        val json = items(touching).single().json
        assertEquals(listOf("9900001", "9900003"), HimAdapter.locations(json).map { it.extId })
    }

    @Test
    fun messagesWithoutIdAndRepeatedIdsAreSkipped() {
        val body = Him.body(works, Him.Msg(9000001, "Doppelt", "Text"), Him.Msg(9000008, "Ohne", "Text", hid = ""))
        val answer = HimAdapter.read(200, body, 100) as SourceAnswer.Ok
        assertEquals(listOf("HIM_FREETEXT_9000001"), answer.items.map { it.rawId })
        assertEquals(listOf("duplicate_hid", "msg_without_hid"), answer.anomalies.map { it.code })
    }
}
