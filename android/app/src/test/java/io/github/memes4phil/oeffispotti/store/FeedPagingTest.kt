package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.display.FeedFilter
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The feed is read in pages by key, so a poll committed between two pages never shows an event twice. */
class FeedPagingTest {
    private val scenario = ScenarioRunner.load(File(ScenarioRunner.expected, "phone-11"))

    @Test
    fun aPollCommittedBetweenTwoPagesRepeatsNoEvent() = runBlocking {
        StoreRun().use { run ->
            val steps = scenario.steps
            var k = 0
            while (k < steps.size && run.store.allEvents().size < 3) run.run(listOf(steps[k++]), reloadBetweenPolls = false)
            val before = run.store.allEvents().size
            val first = run.store.eventsBefore(Long.MAX_VALUE, 2)
            // A poll is committed between the two pages and writes new events.
            run.run(steps.drop(k), reloadBetweenPolls = false)
            assertTrue("the later polls write events", run.store.allEvents().size > before)
            val second = run.store.eventsBefore(first.last().id, 2)
            val ids = (first + second).map { it.id }
            assertEquals(ids.distinct(), ids)
            assertEquals(ids.sortedDescending(), ids)
        }
    }

    @Test
    fun smallPagesGiveTheSameFeedAsOnePage() = runBlocking {
        StoreRun().use { run ->
            run.run(scenario.steps, reloadBetweenPolls = false)
            for (filter in FeedFilter.entries) {
                val whole = run.repository.loadFeed(filter, 200)
                assertEquals(filter.name, whole, run.repository.loadFeed(filter, 200, pageSize = 2))
                val keys = whole.map { it.eventIds.first() }
                assertEquals(keys.distinct(), keys)
            }
        }
    }
}
