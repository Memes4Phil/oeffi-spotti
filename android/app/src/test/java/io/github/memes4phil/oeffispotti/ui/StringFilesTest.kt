package io.github.memes4phil.oeffispotti.ui

import io.github.memes4phil.oeffispotti.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The user interface exists in German and English: both string files are complete and agree on their arguments. */
class StringFilesTest {
    private val en = StringsXml.EN
    private val de = StringsXml.DE_ONLY
    private val placeholder = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[sdfx]")

    private fun args(s: String) = placeholder.findAll(s).map { it.value }.sorted().toList()

    @Test
    fun everyTranslatableStringExistsInBothLanguages() {
        val translatable = en.strings.keys - en.untranslatable
        assertEquals("missing in values-de", emptySet<String>(), translatable - de.strings.keys)
        assertEquals("only in values-de", emptySet<String>(), de.strings.keys - en.strings.keys)
        assertEquals("untranslatable strings repeated in values-de", emptySet<String>(), de.strings.keys.intersect(en.untranslatable))
        assertEquals(en.plurals.keys, de.plurals.keys)
    }

    @Test
    fun argumentsAgree() {
        for ((name, text) in de.strings) assertEquals(name, args(en.strings.getValue(name)), args(text))
        for ((name, forms) in de.plurals) {
            assertEquals(name, setOf("one", "other"), forms.keys)
            assertEquals(name, en.plurals.getValue(name).keys, forms.keys)
            for ((q, text) in forms) assertEquals("$name/$q", args(en.plurals.getValue(name).getValue(q)), args(text))
        }
    }

    @Test
    fun everyStringOfTheAppIsInTheFiles() {
        val ids = R.string::class.java.fields.map { it.name }.toSet()
        val plurals = R.plurals::class.java.fields.map { it.name }.toSet()
        assertTrue(en.strings.keys.containsAll(ids))
        assertTrue(en.plurals.keys.containsAll(plurals))
    }

    @Test
    fun fixedWordingStaysGerman() {
        assertEquals("Datenquelle: Stadt Wien – data.wien.gv.at", en.strings["ui_attribution_wl"])
        assertTrue("ui_attribution_wl" in en.untranslatable)
        assertEquals("ÖBB-Meldungen: Quelle ÖBB", de.strings["ui_attribution_oebb"])
        assertEquals("Keine Störungen gemeldet", de.strings["board_all_clear"])
    }
}
