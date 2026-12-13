package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Incident rules, section 10 (b), state round trip: every golden scenario, run through the store with the
 * engine dropped and loaded from the database before every poll, gives the same five files as the
 * uninterrupted run, byte for byte, and they are built from what the database holds. The local ÖBB
 * scenarios run too when their folder exists.
 */
@RunWith(Parameterized::class)
class StateRoundTripTest(private val name: String, private val dir: File?) {
    @Test
    fun reloadBetweenEveryTwoPollsGivesTheExpectedFiles() = runBlocking {
        assumeTrue("local ÖBB scenarios absent", dir != null)
        val missing = ScenarioRunner.missingBodies(dir!!)
        assumeTrue("$name: bodies missing: $missing", missing.isEmpty())
        val scenario = ScenarioRunner.load(dir)
        StoreRun().use { run ->
            run.run(scenario.steps, reloadBetweenPolls = true)
            assertEquals("store errors", emptyList<String>(), run.errors)
            assertEquals("every poll committed", scenario.steps.size, run.deltas.size)
            val differences = ScenarioRunner.compare(dir, run.outputs(scenario.asOf))
            assertTrue("$name through the store:\n" + differences.joinToString("\n"), differences.isEmpty())
            // The same as the run without reloads, also in what the engine numbered.
            val live = ScenarioRunner.run(scenario)
            assertEquals(live.deltas.map { it.poll }, run.deltas.map { it.poll })
            assertEquals(live.deltas.flatMap { it.events }, run.store.allEvents())
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun scenarios(): List<Array<Any?>> {
            val tracked = ScenarioRunner.trackedScenarios().map { arrayOf<Any?>(it.name, it) }
            val local = ScenarioRunner.localScenarios().map { arrayOf<Any?>("oebb-" + it.name, it) }
            return tracked + local.ifEmpty { listOf(arrayOf<Any?>("oebb-absent", null)) }
        }
    }
}
