package io.github.memes4phil.oeffispotti.golden

import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.json.GoldenJson
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.RawChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Incident rules, sections 3.1 and 7.2: a step without an answer (error), a skipped or cancelled step and
 * a refused answer write no log row and touch no part and no incident. Only source health may change.
 */
class FailedPollsChangeNothingTest {
    @Test
    fun noStepWithoutAnAnswerChangesTheLogOrAnIncident() {
        val problems = ArrayList<String>()
        val quietSteps = HashMap<ScenarioRunner.StepKind, Int>()
        for (dir in ScenarioRunner.trackedScenarios()) {
            val scenario = ScenarioRunner.load(dir)
            for (step in scenario.steps) if (step.kind != ScenarioRunner.StepKind.ANSWER) quietSteps.merge(step.kind, 1, Int::plus)
            val result = ScenarioRunner.run(scenario)
            result.violations.mapTo(problems) { "${scenario.name} $it" }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
        // The tracked scenarios contain every kind of step without an answer, so the check above means something.
        for (kind in listOf(ScenarioRunner.StepKind.NO_ANSWER, ScenarioRunner.StepKind.REFUSED, ScenarioRunner.StepKind.SKIPPED)) {
            assertTrue("no tracked step of kind $kind", (quietSteps[kind] ?: 0) > 0)
        }
    }

    @Test
    fun cancelledAndRefusedStepsAreClassifiedAsSuch() {
        val results = ScenarioRunner.trackedScenarios().flatMap { ScenarioRunner.load(it).steps }.map { it.input.result }
        assertTrue("no cancelled step", results.any { it is PollResult.Cancelled })
        assertTrue("no refused step with an HTTP status", results.any { it is PollResult.Refused && it.why.startsWith("http_") })
        assertTrue("no refused step with a message code", results.any { it is PollResult.Refused && it.why.startsWith("mc_") })
    }

    /**
     * Run A2 (section 3.1): a failed, a refused and a skipped poll before each of the 11 recorded answers
     * give the same incidents, the same incident events and the same log as run A.
     */
    @Test
    fun failedPollsBetweenTheAnswersGiveRunA() {
        val a = ScenarioRunner.run(ScenarioRunner.load(ScenarioRunner.expected.resolve("phone-11")))
        val a2 = ScenarioRunner.run(ScenarioRunner.load(ScenarioRunner.expected.resolve("phone-11-failed-polls")))
        assertEquals(a.outputs.getValue("incidents.json"), a2.outputs.getValue("incidents.json"))
        assertEquals(a.outputs.getValue("board.json"), a2.outputs.getValue("board.json"))
        assertEquals(incidentEvents(a.deltas.flatMap { it.events }), incidentEvents(a2.deltas.flatMap { it.events }))
        assertEquals(logByTime(a), logByTime(a2))
    }

    /** Incident events without their sequence and poll numbers. */
    private fun incidentEvents(events: List<FeedEvent>): String =
        GoldenJson.events(events.filter { it.incidentId != null }.map { it.copy(id = 0, pollId = 0) })

    /** Log rows keyed by the time of their poll instead of the poll number. */
    private fun logByTime(result: ScenarioRunner.Result): List<String> {
        val times = result.deltas.associate { it.poll.id to it.poll.at }
        return result.deltas.flatMap { it.rawChanges }.sortedWith(compareBy<RawChange> { it.pollId }.thenBy { it.rawId })
            .map { "${times[it.pollId]} ${it.source.token} ${it.rawId} ${it.change}" }
    }
}
