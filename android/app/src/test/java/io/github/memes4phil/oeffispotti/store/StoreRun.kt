package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.engine.EngineState
import io.github.memes4phil.oeffispotti.core.engine.PollDelta
import io.github.memes4phil.oeffispotti.core.engine.PollSummary
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import io.github.memes4phil.oeffispotti.store.db.AppDb

/** Runs golden scenarios through the real store: [IncidentRepository] over an in-memory database. */
class StoreRun(
    val db: AppDb = TestDb.open(),
    rules: Rules = Rules.V1,
    checkpoint: (String) -> Unit = {},
) : AutoCloseable {
    val store = EngineStore(db, rules, checkpoint)

    /** Every delta that was committed, in order (skipped and cancelled polls included). */
    val deltas = ArrayList<PollDelta>()
    val errors = ArrayList<String>()

    /** Time of the last poll handed in: the repository's clock, so that board and health hours follow the scenario. */
    @Volatile
    var now: Long = 0

    val repository = IncidentRepository(
        store, rules,
        clock = { now },
        listener = object : IncidentRepository.Listener {
            override fun committed(delta: PollDelta) {
                deltas += delta
            }

            override fun error(where: String, e: Throwable) {
                errors += "$where " + e.stackTraceToString().lines().take(STACK_LINES).joinToString("\n")
            }
        },
    )

    /**
     * Hands every step to the repository. With [reloadBetweenPolls] the engine is dropped before every
     * poll, so that each poll starts from what [EngineStore.load] gives back.
     */
    suspend fun run(steps: List<ScenarioRunner.Step>, reloadBetweenPolls: Boolean): List<PollSummary> = steps.map { step ->
        if (reloadBetweenPolls) repository.dropEngine()
        now = step.at
        repository.onPoll(step.input)
    }

    /** Everything the database holds, as one engine state (all incidents, nothing pruned). */
    suspend fun storedState(): EngineState = EngineState.of(
        sources = store.sourceStates(),
        currentItems = store.currentItems(),
        parts = store.allParts(),
        incidents = store.allIncidents(),
        lineTable = store.lineTable(),
    )

    /**
     * The five golden files from what the database holds. The poll list of health.json also names skipped
     * and cancelled polls, which are not stored: they come from the committed deltas.
     */
    suspend fun outputs(asOf: Long, polls: List<PollRecord> = deltas.map { it.poll }): Map<String, String> =
        ScenarioRunner.outputs(storedState(), store.allEvents(), store.allRawChanges(), polls, asOf)

    override fun close() = db.close()

    private companion object {
        const val STACK_LINES = 12
    }
}
