package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.Him
import io.github.memes4phil.oeffispotti.core.MIN
import io.github.memes4phil.oeffispotti.core.Recorded
import io.github.memes4phil.oeffispotti.core.Wl
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.himInput
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.wlInput
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import io.github.memes4phil.oeffispotti.ui.model.SourceFreshness
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The board as the screen reads it, from the stored state, when the app is opened again after a pause. */
class BoardAfterPauseTest {
    private suspend fun StoreRun.linesNow(): List<String> =
        repository.loadBoard().sections.single { it.id == SectionId.NOW }.rows.flatMap { row -> row.lines.map { it.name } }.sorted()

    /** Recorded answers of 16:57 and, the next time the app was open, 21:23. */
    @Test
    fun theFirstAnswerOf2123AlreadyGivesTheBoardThatTheSecondConfirms() = runBlocking {
        val steps = ScenarioRunner.load(File(ScenarioRunner.expected, "gap-1657-2123")).steps
        val first = steps.indexOfFirst { it.at > steps.first().at + 60 * MIN }
        StoreRun().use { run ->
            run.run(steps.take(first), reloadBetweenPolls = true)
            val before = run.linesNow()
            assertTrue(before.containsAll(listOf("1", "12", "31", "60", "O")))
            run.run(steps.subList(first, first + 1), reloadBetweenPolls = true)
            val reopened = run.linesNow()
            run.run(steps.subList(first + 1, first + 2), reloadBetweenPolls = true)
            println("NOW lines: 16:57 $before | first answer of 21:23 $reopened | second answer ${run.linesNow()}")
            assertEquals(run.linesNow(), reopened)
        }
    }

    /** Polls without a connection are handed in too and build the board again: its time must not look like new data. */
    @Test
    fun theTimeOnTheScreenStandsStillWhileOffline() = runBlocking {
        val t0 = Recorded.pcAt
        StoreRun().use { run ->
            run.now = t0
            run.repository.onPoll(wlInput(t0, Wl.body(Wl.device("ftazS1", "Probeplatz", "Störung"))))
            run.repository.onPoll(himInput(t0, Him.body()))
            assertEquals(t0, SourceFreshness.asOf(run.repository.loadHealth()))
            for (k in 1..10) {
                run.now = t0 + k * 30_000L
                for (id in SourceId.entries) run.repository.onPoll(PollInput(id, run.now, run.now, "ui", PollResult.Skipped("offline")))
            }
            assertEquals("the board was built again", t0 + 300_000, run.repository.loadBoard().asOf)
            assertEquals(t0, SourceFreshness.asOf(run.repository.loadHealth()))
        }
    }

    /** The stored time of the last sight moves with every poll, also when the answer does not change. */
    @Test
    fun oneMissingAnswerAfterManyEqualOnesHidesNothing() = runBlocking {
        val t0 = Recorded.pcAt
        val item = Wl.message("I20261212-0001", "12", "Verkehrsunfall", "Linie 12: Fahrtbehinderung.", t0 - 20 * MIN)
        val other = Wl.device("ftazS1", "Probeplatz", "Störung")
        StoreRun().use { run ->
            for (k in 0..20) {
                run.now = t0 + k * 30_000L
                run.repository.onPoll(wlInput(run.now, Wl.body(item, other)))
            }
            run.now += 30_000
            run.repository.onPoll(wlInput(run.now, Wl.body(other)))
            assertEquals(listOf("12"), run.linesNow())
            run.now += 30_000
            run.repository.onPoll(wlInput(run.now, Wl.body(other)))
            assertEquals(emptyList<String>(), run.linesNow())
        }
    }
}
