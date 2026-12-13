package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incident rules, sections 3.5 and 6: folding the reducer over the stored log gives back the stored derived tables. */
class RebuildTest {
    @Test
    fun rebuildFromTheLogEqualsTheStoredDerivedTables() = runBlocking {
        for (dir in ScenarioRunner.trackedScenarios()) {
            val scenario = ScenarioRunner.load(dir)
            StoreRun().use { run ->
                run.run(scenario.steps, reloadBetweenPolls = false)
                val before = TableDump.of(run.db)
                val replayed = run.store.rebuild()
                assertEquals(scenario.name, before.polls.size, replayed)
                val after = TableDump.of(run.db)
                assertEquals(scenario.name, before, after)
            }
        }
    }

    @Test
    fun newerRulesRebuildTheDerivedTablesOnTheFirstPoll() = runBlocking {
        val scenario = ScenarioRunner.load(java.io.File(ScenarioRunner.expected, "phone-11"))
        val db = TestDb.open()
        val old = StoreRun(db = db)
        old.run(scenario.steps.take(6), reloadBetweenPolls = false)
        assertFalse(old.store.needsRebuild())
        assertTrue(old.store.allIncidents().all { it.incident.rulesVersion == 1 })

        val newer = StoreRun(db = db, rules = Rules.V1.copy(version = 2))
        assertTrue(newer.store.needsRebuild())
        newer.run(scenario.steps.drop(6), reloadBetweenPolls = false)
        assertEquals(emptyList<String>(), newer.errors)
        assertFalse(newer.store.needsRebuild())
        assertEquals(2, newer.store.counters().rulesVersion)
        // Every incident the log covers was made again by the new rules; the files are those of the whole scenario.
        assertTrue(newer.store.allIncidents().all { it.incident.rulesVersion == 2 })
        val expected = ScenarioRunner.run(scenario, Rules.V1.copy(version = 2)).outputs
        val polls = (old.deltas + newer.deltas).map { it.poll.copy(rulesVersion = 2) }
        assertEquals(expected.getValue("events.json"), newer.outputs(scenario.asOf, polls).getValue("events.json"))
        assertEquals(expected.getValue("incidents.json"), newer.outputs(scenario.asOf, polls).getValue("incidents.json"))
        db.close()
    }
}
