package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer

/**
 * One stored poll: the poll row, its raw changes, and the payloads of its APPEARED and CHANGED rows
 * (the raw item whose content hash the row names).
 */
data class LoggedPoll(val poll: PollRecord, val rawChanges: List<RawChange>, val payloads: List<RawItem>) {
    companion object {
        /** The log entry a delta leaves behind; null for a poll that is not stored (skipped, cancelled). */
        fun of(delta: PollDelta): LoggedPoll? = if (delta.poll.sent) LoggedPoll(delta.poll, delta.rawChanges, delta.payloads) else null
    }
}

/**
 * Rebuilds the derived state from the log alone: the item list of every poll is put together again from
 * the raw changes, and the reducer is folded over the polls in the order they are given (poll id order).
 * A held category is replayed from the "held:" token of its poll row, a capped answer from "cap".
 */
object Replay {
    class Result(val state: EngineState, val deltas: List<PollDelta>)

    fun fold(polls: Sequence<LoggedPoll>, rules: Rules = Rules.V1): EngineState = run(polls, rules).state

    /** Like [fold], and also returns what every poll changed, so that derived tables can be written again. */
    fun run(polls: Sequence<LoggedPoll>, rules: Rules = Rules.V1): Result {
        val state = EngineState.empty()
        val engine = IncidentEngine(state, rules)
        val current = HashMap<SourceId, LinkedHashMap<String, RawItem>>()
        val deltas = ArrayList<PollDelta>()
        for (logged in polls) {
            val poll = logged.poll
            if (!poll.sent) continue
            state.nextPollId = poll.id
            deltas += engine.apply(input(logged, current.getOrPut(poll.source) { LinkedHashMap() }))
        }
        return Result(state, deltas)
    }

    /** The poll as the reducer saw it. [current] is the item list of the source so far; it is updated. */
    fun input(logged: LoggedPoll, current: MutableMap<String, RawItem>): PollInput {
        val poll = logged.poll
        val result: PollResult = when (poll.outcome) {
            PollOutcomeKind.REFUSED -> PollResult.Refused(poll.why)
            PollOutcomeKind.NO_ANSWER -> PollResult.NoAnswer(poll.why)
            PollOutcomeKind.SKIPPED -> PollResult.Skipped(poll.why)
            PollOutcomeKind.CANCELLED -> PollResult.Cancelled
            PollOutcomeKind.OK, PollOutcomeKind.PARTIAL -> {
                val payloads = logged.payloads.associateBy { it.rawId to it.contentHash }
                for (change in logged.rawChanges) {
                    when (change.change) {
                        ChangeKind.GONE -> current.remove(change.rawId)
                        ChangeKind.APPEARED, ChangeKind.CHANGED ->
                            payloads[change.rawId to change.contentHash]?.let { current[change.rawId] = it }
                        ChangeKind.SEEN -> Unit
                    }
                }
                val held = if (poll.why.startsWith("held:")) poll.why.removePrefix("held:").split(',').toSet() else emptySet()
                val capped = poll.why == "cap"
                var items = current.values.filter { it.category !in held }
                if (capped) {
                    // A capped answer proved presence of exactly the items it has a row for.
                    val seen = logged.rawChanges.filter { it.change != ChangeKind.GONE }.mapTo(HashSet()) { it.rawId }
                    items = items.filter { it.rawId in seen }
                }
                PollResult.Ok(SourceAnswer.Ok(items, capped = capped, serverTime = poll.serverTime, anomalies = emptyList()))
            }
        }
        return PollInput(
            source = poll.source, startedAt = poll.startedAt, at = poll.at, trigger = poll.trigger, result = result,
            httpCode = poll.httpCode, bytes = poll.bytes, durationMs = poll.durationMs, appVersion = poll.appVersion,
        )
    }
}
