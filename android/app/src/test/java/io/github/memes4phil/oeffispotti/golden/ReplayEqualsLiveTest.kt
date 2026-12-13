package io.github.memes4phil.oeffispotti.golden

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * For every tracked scenario: discard the derived state, fold the reducer again over the log (poll rows,
 * raw changes and payloads) and get the same incidents, events, log, health and board as the live run
 * (incident rules, sections 6 and 7.2). Health of a replay lists only the polls that were really sent.
 */
@RunWith(Parameterized::class)
class ReplayEqualsLiveTest(private val name: String, private val dir: File) {
    @Test
    fun replayGivesTheSameFiles() {
        val live = ScenarioRunner.run(ScenarioRunner.load(dir))
        val expected = ScenarioRunner.liveAsLogged(live)
        val replayed = ScenarioRunner.replay(live)
        val differences = ScenarioRunner.OUTPUT_FILES.mapNotNull { f ->
            ScenarioRunner.firstDifference(f, expected.getValue(f), replayed.getValue(f))
        }
        assertTrue("$name, replay against live:\n" + differences.joinToString("\n"), differences.isEmpty())
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun scenarios(): List<Array<Any>> = ScenarioRunner.trackedScenarios().map { arrayOf<Any>(it.name, it) }
    }
}
