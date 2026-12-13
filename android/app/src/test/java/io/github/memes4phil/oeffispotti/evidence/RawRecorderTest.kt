package io.github.memes4phil.oeffispotti.evidence

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Incident rules, section 11: bodies are kept when the content changed, refusals once per kind, for 7 days. */
class RawRecorderTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("raw").toFile()
        RawRecorder.initForTest(dir)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun names(src: String): List<String> = File(dir, src).listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun keepsABodyOnlyWhenTheContentChanged() {
        val t = DAY * 20_000
        assertNotNull(RawRecorder.saveIfChanged("wl", "aaaa", "{\"a\":1}", t))
        assertNull(RawRecorder.saveIfChanged("wl", "aaaa", "{\"a\":1}", t + 30_000))
        assertNotNull(RawRecorder.saveIfChanged("wl", "bbbb", "{\"a\":2}", t + 60_000))
        assertNull(RawRecorder.saveIfChanged("wl", "bbbb", "{\"a\":2}", t + 90_000))
        // The other source has its own last content.
        assertNotNull(RawRecorder.saveIfChanged("oebb", "aaaa", "{}", t + 90_000))
        val wl = names("wl")
        assertEquals(2, wl.size)
        assertTrue(wl[0].endsWith("-first.json") && wl[1].endsWith("-change.json"))
        // A new process (the same folder) remembers the last content.
        RawRecorder.initForTest(dir)
        assertNull(RawRecorder.saveIfChanged("wl", "bbbb", "{\"a\":2}", t + 120_000))
    }

    @Test
    fun keepsTheFirstRefusalOfEachKind() {
        val t = DAY * 20_000
        assertNotNull(RawRecorder.saveFirst("wl", "refused_http_403", "Forbidden", t))
        assertNull(RawRecorder.saveFirst("wl", "refused_http_403", "Forbidden", t + 1_000))
        assertNotNull(RawRecorder.saveFirst("wl", "refused_non_json", "<html/>", t + 2_000))
        assertEquals(2, names("wl").size)
    }

    @Test
    fun deletesFilesOlderThanSevenDays() {
        val t = DAY * 20_000
        RawRecorder.saveIfChanged("wl", "a", "1", t)
        RawRecorder.saveIfChanged("wl", "b", "2", t + 6 * DAY)
        assertEquals(2, names("wl").size)
        RawRecorder.saveIfChanged("wl", "c", "3", t + 7 * DAY + 1)
        val left = names("wl")
        assertEquals(2, left.size)
        assertTrue(left.none { it.endsWith("-first.json") })
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}
