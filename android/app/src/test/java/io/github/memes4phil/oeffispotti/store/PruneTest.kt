package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import io.github.memes4phil.oeffispotti.store.db.AnomalyRow
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Incident rules, section 6: pruning drops poll rows that changed nothing and that nothing refers to, old
 * payloads and old anomalies, and keeps every row that something refers to, every payload of an open part
 * and every payload of an item that is still listed. The derived tables and what the engine loads stay
 * the same.
 */
class PruneTest {
    @Test
    fun pruneKeepsWhatIsReferredToAndThePayloadsOfOpenParts() = runBlocking {
        val scenario = ScenarioRunner.load(File(ScenarioRunner.expected, "evening-20261212"))
        StoreRun().use { run ->
            run.run(scenario.steps, reloadBetweenPolls = false)
            // One anomaly on an unchanged poll, so that the anomaly rule has something to do.
            val quietPoll = run.db.read().allPolls().first { !it.changed }
            run.db.write().insertAnomalies(listOf(AnomalyRow(pollId = quietPoll.id, source = "wl", rawId = null, code = "test")))

            val before = TableDump.of(run.db)
            val currentBefore = run.store.currentItems()
            val loadedBefore = run.store.load(scenario.asOf)

            // Nothing is older than 30 days yet: nothing goes.
            assertEquals(EngineStore.Pruned(0, 0, 0), run.store.prune(scenario.asOf))

            val later = scenario.asOf + 91 * Rules.DAY
            val pruned = run.store.prune(later)
            val after = TableDump.of(run.db)
            assertEquals(1, pruned.anomalies)
            assertTrue("unchanged polls go", pruned.polls > 0)
            assertTrue("old payloads go", pruned.payloads > 0)

            // Every poll row that something refers to stays.
            val referenced = (after.rawChanges.map { it.pollId } + after.derived.events.map { it.pollId } +
                after.derived.timeline.values.flatten().map { it.pollId } + after.derived.parts.map { it.linkPollId } +
                after.anomalies.map { it.pollId }).toSet()
            val kept = after.polls.map { it.id }.toSet()
            assertTrue("referenced polls are kept: ${referenced - kept}", kept.containsAll(referenced))
            // Only unchanged, unreferenced rows went.
            val gone = before.polls.filter { it.id !in kept }
            assertEquals(pruned.polls, gone.size)
            assertTrue(gone.all { !it.changed && it.id !in referenced })

            // Every payload of a member of an open part, and of every item still listed, stays.
            val payloads = after.payloads.map { it.contentHash }.toSet()
            val openParts = after.derived.parts.filter { it.open }.map { it.id }.toSet()
            val openContent = after.derived.members.filter { it.partId in openParts }.map { it.contentHash }.toSet()
            assertTrue(openContent.isNotEmpty())
            assertTrue("payloads of open parts: ${openContent - payloads}", payloads.containsAll(openContent))
            assertEquals(currentBefore, run.store.currentItems())

            // The log and the derived tables are kept for ever.
            assertEquals(before.rawChanges, after.rawChanges)
            assertEquals(before.derived.copy(meta = null), after.derived.copy(meta = null))
            assertEquals(later, after.derived.meta?.prunedAt)

            // The engine gets the same state as before.
            val loadedAfter = run.store.load(scenario.asOf)
            assertEquals(loadedBefore.incidents(), loadedAfter.incidents())
            assertEquals(loadedBefore.parts().sortedBy { it.part.id }, loadedAfter.parts().sortedBy { it.part.id })
            assertEquals(SourceId.entries.map { loadedBefore.currentItems(it) }, SourceId.entries.map { loadedAfter.currentItems(it) })
            assertEquals(loadedBefore.sourceStates(), loadedAfter.sourceStates())
        }
    }

    @Test
    fun loadGivesTheEngineWhatPruneWouldKeep() = runBlocking {
        val scenario = ScenarioRunner.load(File(ScenarioRunner.expected, "evening-20261212"))
        StoreRun().use { run ->
            run.run(scenario.steps, reloadBetweenPolls = false)
            val live = ScenarioRunner.run(scenario).state
            for (later in listOf(0L, 31 * Rules.MINUTE, 25 * Rules.HOUR)) {
                val at = scenario.asOf + later
                val expected = live.copy().also { it.prune(at) }
                val loaded = run.store.load(at)
                assertEquals("at +$later ms", expected.incidents().map { it.incident.id }, loaded.incidents().map { it.incident.id })
                assertEquals("at +$later ms", expected.incidents(), loaded.incidents())
            }
            // Resolved incidents leave memory as their windows run out, but stay in the database.
            assertTrue(run.store.load(scenario.asOf + 25 * Rules.HOUR).incidents().size < run.store.allIncidentIds().size)
        }
    }
}
