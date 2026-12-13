package io.github.memes4phil.oeffispotti.golden

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Incident rules, section 7.3: ÖBB content is not licensed for republishing. No tracked file under
 * fixtures/ may contain a real ÖBB message id (HIM_FREETEXT_ followed by a number below 9000000; the
 * hand-written answers use 9000001 and up) or the host name of the ÖBB timetable server.
 *
 * Tracked means: not excluded by the repository's ignore rules, which leave out every folder named oebb
 * (raw/<stamp>/oebb/ and expected/oebb/), *.jsonl, *-refused_* and *.last files.
 */
class FixtureGuardTest {
    @Test
    fun noTrackedFixtureHoldsOebbContent() {
        val files = trackedFiles(ScenarioRunner.fixtures)
        val findings = files.flatMap { file ->
            findings(file.readText(Charsets.UTF_8)).map { "${file.relativeTo(ScenarioRunner.fixtures).invariantSeparatorsPath}: $it" }
        }
        assertTrue("ÖBB content in tracked fixtures:\n" + findings.joinToString("\n"), findings.isEmpty())
        // The guard looked where it matters.
        val paths = files.map { it.relativeTo(ScenarioRunner.fixtures).invariantSeparatorsPath }
        assertTrue("no expected file scanned", paths.any { it.startsWith("expected/") && it.endsWith("/incidents.json") })
        assertTrue("no synthetic ÖBB answer scanned", paths.any { it.startsWith("synthetic/him/") })
        assertTrue("an ignored folder was scanned", paths.none { "/oebb/" in "/$it" })
    }

    @Test
    fun theMatcherFindsWhatItShould() {
        assertEquals(1, findings("\"hid\": \"HIM_FREETEXT_123456\"").size)
        assertEquals(1, findings("HIM_FREETEXT_8999999").size)
        assertEquals(0, findings("HIM_FREETEXT_9000000 HIM_FREETEXT_9000001 HIM_FREETEXT_9000008").size)
        assertEquals(1, findings("https://FAHRPLAN.oebb.at/bin/mgate.exe").size)
        // The operator's public web site is linked from Wiener Linien texts; it is not the timetable server.
        assertEquals(0, findings("https://www.oebb.at/").size)
    }

    @Test
    fun ignoredPathsAreLeftOut() {
        assertTrue(ignored("raw/20261212T1657/oebb/01.json"))
        assertTrue(ignored("expected/oebb/pc-1657/incidents.json"))
        assertTrue(ignored("raw/x/wl/answer.jsonl"))
        assertTrue(ignored("raw/x/wl/20261212-refused_mc316.json"))
        // The recorder's marker next to its folders holds a key computed from ÖBB content.
        assertTrue(ignored("raw/20261214T0900-phone/oebb.last"))
        assertTrue(!ignored("expected/pc-1657/incidents.json"))
        assertTrue(!ignored("synthetic/him/base.json"))
    }

    private companion object {
        val FREETEXT = Regex("HIM_FREETEXT_([0-9]+)")
        val TIMETABLE_HOST = Regex("fahrplan\\.oebb\\.at", RegexOption.IGNORE_CASE)
        const val FIRST_SYNTHETIC_ID = 9_000_000L

        fun findings(text: String): List<String> {
            val out = ArrayList<String>()
            for (m in FREETEXT.findAll(text)) {
                val number = m.groupValues[1].toBigInteger()
                if (number < FIRST_SYNTHETIC_ID.toBigInteger()) out += "real message id ${m.value}"
            }
            if (TIMETABLE_HOST.containsMatchIn(text)) out += "timetable host name"
            return out
        }

        fun ignored(relative: String): Boolean {
            val segments = relative.split('/')
            val name = segments.last()
            return segments.dropLast(1).any { it == "oebb" } || name.endsWith(".jsonl") || "-refused_" in name || name.endsWith(".last")
        }

        fun trackedFiles(root: File): List<File> =
            root.walkTopDown().onEnter { dir -> dir == root || dir.name != "oebb" }
                .filter { it.isFile && !ignored(it.relativeTo(root).invariantSeparatorsPath) }
                .toList()
    }
}
