package io.github.memes4phil.oeffispotti

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class FixturesDirTest {
    @Test
    fun fixturesDirIsPassedAndReadable() {
        val path = System.getProperty("fixtures.dir")
        assertTrue("system property fixtures.dir is not set", !path.isNullOrBlank())
        val raw = File(path!!, "raw")
        assertTrue("missing fixtures folder: $raw", raw.isDirectory)
    }
}
