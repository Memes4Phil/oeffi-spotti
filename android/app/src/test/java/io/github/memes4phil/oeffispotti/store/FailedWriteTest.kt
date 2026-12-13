package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.engine.PollSummary
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Incident rules, section 10 (b): a write that fails in the middle leaves the database unchanged, the
 * repository drops its engine, and the next poll works. The failed poll is then as if it had never
 * happened: the rest of the scenario gives the same files as a run without that step.
 */
class FailedWriteTest {
    private val scenario = ScenarioRunner.load(File(ScenarioRunner.expected, "phone-11"))

    /** Index of the step whose write fails: a healthy answer in the middle of the evening. */
    private val failing = 5

    @Test
    fun aWriteThatFailsAtAnyStepLeavesTheDatabaseUnchangedAndTheNextPollWorks() = runBlocking {
        assertEquals(ScenarioRunner.StepKind.ANSWER, scenario.steps[failing].kind)
        val without = ScenarioRunner.Scenario(scenario.name, scenario.dir, scenario.steps.filterIndexed { k, _ -> k != failing })
        val expected = ScenarioRunner.run(without).outputs
        for (step in listOf("poll", "log", "parts", "incidents", "events", "source", "health", "meta")) {
            var armed = false
            StoreRun(checkpoint = { if (armed && it == step) throw IllegalStateException("injected at $step") }).use { run ->
                run.run(scenario.steps.take(failing), reloadBetweenPolls = false)
                val before = TableDump.of(run.db)
                val commits = run.repository.committed.value

                armed = true
                val summary = run.repository.onPoll(scenario.steps[failing].input)
                armed = false
                assertEquals(step, PollSummary(0, 0), summary)
                assertEquals(step, 1, run.errors.size)
                assertTrue(step, run.errors.single().startsWith("store_write"))
                assertEquals("$step: the database is unchanged", before, TableDump.of(run.db))
                assertEquals("$step: nothing was committed", commits, run.repository.committed.value)

                // The next polls load the engine again and go on as if the failed poll had not been there.
                run.run(scenario.steps.drop(failing + 1), reloadBetweenPolls = false)
                assertEquals(step, 1, run.errors.size)
                val differences = ScenarioRunner.OUTPUT_FILES.mapNotNull { f ->
                    ScenarioRunner.firstDifference(f, expected.getValue(f), run.outputs(scenario.asOf).getValue(f))
                }
                assertTrue("$step:\n" + differences.joinToString("\n"), differences.isEmpty())
            }
        }
    }

    @Test
    fun aFailedLoadLosesOnePollAndIsTriedAgainAtTheNextOne() = runBlocking {
        var armed = false
        StoreRun(checkpoint = { if (armed && it == "load") throw IllegalStateException("injected at load") }).use { run ->
            run.run(scenario.steps.take(failing), reloadBetweenPolls = false)
            val before = TableDump.of(run.db)
            run.repository.dropEngine()
            armed = true
            assertEquals(PollSummary(0, 0), run.repository.onPoll(scenario.steps[failing].input))
            armed = false
            assertTrue(run.errors.single().startsWith("store_load"))
            assertEquals(before, TableDump.of(run.db))
            run.run(scenario.steps.drop(failing + 1), reloadBetweenPolls = false)
            assertEquals(1, run.errors.size)
            val without = ScenarioRunner.Scenario(scenario.name, scenario.dir, scenario.steps.filterIndexed { k, _ -> k != failing })
            assertEquals(ScenarioRunner.run(without).outputs, run.outputs(scenario.asOf))
        }
    }
}
