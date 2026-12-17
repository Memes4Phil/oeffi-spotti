package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.FeedFilter
import io.github.memes4phil.oeffispotti.core.display.FeedRow
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incident rules, section 10 (b): the read flows emit after the commit of a poll, never before, and show what was committed. */
class FlowsAfterCommitTest {
    private val scenario = ScenarioRunner.load(File(ScenarioRunner.expected, "phone-11"))

    @Test
    fun boardAndFeedEmitAfterTheCommitAndNotForAFailedWrite() = runBlocking {
        val boards = Channel<BoardModel>(Channel.UNLIMITED)
        val feeds = Channel<List<FeedRow>>(Channel.UNLIMITED)
        val received = java.util.concurrent.atomic.AtomicInteger()
        // At the last step inside each write transaction: how many emissions had arrived by then.
        val atCommit = Collections.synchronizedList(ArrayList<Int>())
        var fail = false
        StoreRun(checkpoint = { step ->
            if (step == "meta") {
                atCommit += received.get()
                if (fail) throw IllegalStateException("injected")
            }
        }).use { run ->
            val repo = run.repository
            val jobs = listOf(
                launch(Dispatchers.Default) { repo.board.collect { received.incrementAndGet(); boards.send(it) } },
                launch(Dispatchers.Default) { repo.feed(FeedFilter.ALL).collect { received.incrementAndGet(); feeds.send(it) } },
            )
            // Once when collected: the empty database.
            val empty = withTimeout(TIMEOUT) { boards.receive() }
            assertEquals(0, empty.sections.sumOf { it.incidentCount } + empty.hiddenCount)
            assertEquals(emptyList<FeedRow>(), withTimeout(TIMEOUT) { feeds.receive() })

            for ((k, step) in scenario.steps.take(4).withIndex()) {
                val before = received.get()
                repo.onPoll(step.input)
                assertEquals("poll $k: no emission before its commit", before, atCommit.last())
                val board = withTimeout(TIMEOUT) { boards.receive() }
                val feed = withTimeout(TIMEOUT) { feeds.receive() }
                val open = run.store.openIncidentIds()
                // The answer of 21:35 no longer lists a lift last seen at 21:24: still open in the store, not on the board.
                val gone = if (k == 3) 1 else 0
                assertEquals("poll $k: the board shows what was committed", open.size - gone, board.sections.sumOf { it.incidentCount } + board.hiddenCount)
                val events = run.store.allEvents()
                assertTrue(feed.flatMap { it.eventIds }.all { id -> events.any { it.id == id } })
                if (k == 0) assertEquals(FeedType.BASELINE, feed.single().type)
            }

            // A write that fails: no emission at all.
            fail = true
            val before = received.get()
            repo.onPoll(scenario.steps[4].input)
            fail = false
            delay(QUIET)
            assertEquals(before, received.get())
            assertTrue(boards.isEmpty && feeds.isEmpty)
            jobs.forEach { it.cancel() }
        }
    }

    @Test
    fun healthAndDetailFollowTheCommits() = runBlocking {
        StoreRun().use { run ->
            val repo = run.repository
            val health = repo.health.first()
            assertEquals(listOf("NONE", "NONE"), health.map { it.outcome })
            run.run(scenario.steps.take(2), reloadBetweenPolls = false)
            val after = repo.health.first()
            val wl = after.first { it.source == SourceId.WL }
            assertEquals("OK", wl.outcome)
            assertEquals(scenario.steps[1].at, wl.lastOkAt)
            assertEquals(2, wl.lastHours.sumOf { it.ok })
            val id = run.store.openIncidentIds().first()
            val detail = repo.incident(id).first()
            assertNotNull(detail)
            assertEquals(id, detail!!.incident.id)
            assertTrue(detail.incident.timeline.isNotEmpty())
            assertEquals(null, repo.incident("nope").first())
        }
    }

    private companion object {
        const val TIMEOUT = 10_000L
        const val QUIET = 300L
    }
}
