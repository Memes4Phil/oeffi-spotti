package io.github.memes4phil.oeffispotti.golden

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The scenarios that read real ÖBB answers (incident rules, section 7.3). They and their expected files live
 * in fixtures/expected/oebb/, which is not part of the repository. Each runs like a tracked scenario: the
 * five files byte for byte, replay equals live, and no step without an answer changes anything. Without
 * the folder, or when a body is missing, the test is reported as skipped.
 */
@RunWith(Parameterized::class)
class OebbLocalScenarioTest(private val name: String, private val dir: File?) {
    @Test
    fun matchesItsExpectedFiles() {
        val result = runOrSkip()
        val differences = ScenarioRunner.compare(dir!!, result.outputs)
        assertTrue("oebb/$name:\n" + differences.joinToString("\n"), differences.isEmpty())
    }

    @Test
    fun replayEqualsLive() {
        val result = runOrSkip()
        val expected = ScenarioRunner.liveAsLogged(result)
        val replayed = ScenarioRunner.replay(result)
        val differences = ScenarioRunner.OUTPUT_FILES.mapNotNull { f -> ScenarioRunner.firstDifference(f, expected.getValue(f), replayed.getValue(f)) }
        assertTrue("oebb/$name, replay against live:\n" + differences.joinToString("\n"), differences.isEmpty())
    }

    @Test
    fun failedPollsChangeNothing() {
        val result = runOrSkip()
        assertTrue("oebb/$name:\n" + result.violations.joinToString("\n"), result.violations.isEmpty())
    }

    private fun runOrSkip(): ScenarioRunner.Result {
        assumeTrue("local ÖBB scenarios absent: ${ScenarioRunner.localExpected}", dir != null)
        val missing = ScenarioRunner.missingBodies(dir!!)
        assumeTrue("oebb/$name: bodies missing: $missing", missing.isEmpty())
        return ScenarioRunner.run(ScenarioRunner.load(dir))
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun scenarios(): List<Array<Any?>> {
            val local = ScenarioRunner.localScenarios()
            // Without the folder one placeholder runs, so that the skip is reported instead of nothing at all.
            return if (local.isEmpty()) listOf(arrayOf("absent", null)) else local.map { arrayOf(it.name, it) }
        }
    }
}
