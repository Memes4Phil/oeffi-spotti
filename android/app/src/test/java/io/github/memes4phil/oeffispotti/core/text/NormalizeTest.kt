package io.github.memes4phil.oeffispotti.core.text

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Vectors that a second implementation must reproduce: the text hash is part of display keys. */
class NormalizeTest {
    @Test
    fun n1CollapsesBlanksTrimsLinesAndDropsEmptyOnes() {
        // The recorded copy with a trailing space.
        assertEquals("Einkaufssamstag\nBetrieb ab Neubaugasse", Normalize.n1("Einkaufssamstag\nBetrieb ab Neubaugasse "))
        assertEquals("a b\nc", Normalize.n1("  a \t b  \r\n\r\n  c\u00A0"))
        assertEquals("a\nb\nc", Normalize.n1("a\rb\r\nc\n"))
        assertEquals("a b", Normalize.n1("a\u00A0\u00A0 \tb"))
        assertEquals("", Normalize.n1(null))
        assertEquals("", Normalize.n1(" \n\t\n"))
    }

    @Test
    fun n1ComposesToNfcAndKeepsCase() {
        // "A" followed by a combining diaeresis is the same text as the precomposed letter.
        assertEquals("\u00C4rger", Normalize.n1("A\u0308rger"))
        assertEquals(Normalize.textHash("St\u00F6rung"), Normalize.textHash("Sto\u0308rung"))
        assertEquals("Kein Halt", Normalize.n1("Kein Halt"))
        assertNotEquals(Normalize.textHash("Kein Halt"), Normalize.textHash("kein halt"))
    }

    @Test
    fun n1TrimsWhatEcmaScriptTrims() {
        assertEquals("x", Normalize.n1("\uFEFFx\u2003"))
        assertEquals("x", Normalize.trim("\u000Bx\u000C"))
    }

    @Test
    fun slugWritesUmlautsOutAndJoinsWithHyphens() {
        assertEquals("falschparker", Normalize.slug("Falschparker"))
        assertEquals("kein-halt", Normalize.slug("Kein Halt"))
        assertEquals("verkehrsueberlastung", Normalize.slug("Verkehrsüberlastung"))
        assertEquals("strassenfest-oe-ae", Normalize.slug("Straßenfest Ö/Ä"))
        assertEquals("sperre-bahnsteig-richtung-floridsdorf", Normalize.slug("Sperre Bahnsteig Richtung Floridsdorf"))
        assertEquals("u2-stoerung", Normalize.slug("  U2: Störung! "))
        assertEquals("", Normalize.slug("---"))
    }

    @Test
    fun sha256IsOverUtf8AndLowerCaseHex() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Normalize.sha256Hex(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Normalize.sha256Hex("abc"))
        assertEquals("2fe5ca1c1a3d", Normalize.sha256Hex("Ä").take(12))
    }

    @Test
    fun textHashOfRecordedDisplayTextsMatchesTheirKeys() {
        assertEquals("a6cfad5728e1", Normalize.textHash("Fahrtbehinderung\nFalschparker"))
        assertEquals("36fca34a0dc6", Normalize.textHash("Einkaufssamstag\nKein Betrieb"))
        // Trailing space and CR LF do not change the hash.
        assertEquals("7b1b81833096", Normalize.textHash("Einkaufssamstag\nBetrieb ab Neubaugasse "))
        assertEquals("7b1b81833096", Normalize.textHash("Einkaufssamstag\r\nBetrieb ab Neubaugasse"))
        assertEquals(12, Normalize.textHash("x").length)
    }

    @Test
    fun canonicalJsonSortsKeysKeepsArrayOrderAndHasNoWhitespace() {
        val a = Json.parseToJsonElement("""{ "b": 1, "a": [2, {"d": null, "c": "x\ny"}], "ä": true }""")
        assertEquals("""{"a":[2,{"c":"x\ny","d":null}],"b":1,"ä":true}""", Normalize.canonicalJson(a))
    }

    @Test
    fun contentHashDoesNotDependOnKeyOrderButOnArrayOrder() {
        val one = Json.parseToJsonElement("""{"name":"R1-2","title":"x","relatedStops":[1,2]}""").jsonObject
        val two = Json.parseToJsonElement("""{"relatedStops":[1,2],"title":"x","name":"R1-2"}""").jsonObject
        val three = Json.parseToJsonElement("""{"name":"R1-2","title":"x","relatedStops":[2,1]}""").jsonObject
        assertEquals(Normalize.contentHash(one), Normalize.contentHash(two))
        assertNotEquals(Normalize.contentHash(one), Normalize.contentHash(three))
        assertEquals(16, Normalize.contentHash(one).length)
    }

    @Test
    fun quoteEscapesLikeJsonStringify() {
        assertEquals("\"a\\\"b\\\\c\\n\\t\\r\\b\\f\"", Normalize.quote("a\"b\\c\n\t\r\b\u000C"))
        assertEquals("\"\\u0001\\u001f\"", Normalize.quote("\u0001\u001F"))
        // Non-ASCII stays as it is; a lone surrogate is escaped.
        assertEquals("\"Störung \uD83D\uDE8B\"", Normalize.quote("Störung \uD83D\uDE8B"))
        assertEquals("\"\\ud83d\"", Normalize.quote("\uD83D"))
    }
}
