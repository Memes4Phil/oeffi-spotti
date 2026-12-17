package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.engine.PollSink
import io.github.memes4phil.oeffispotti.core.engine.PollSummary
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import io.github.memes4phil.oeffispotti.core.text.Normalize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The only caller of the sources. One poll asks Wiener Linien first, then ÖBB, each through its gate; while the app
 * is visible the two go their own ways ([pollWl], [pollOebb]).
 *
 * Every outcome of every source (ok, refused, no answer, skipped, cancelled, and both sources skipped
 * while offline) goes to the [sink] as a [PollInput]; what changed is decided there. Two polls of one source never
 * overlap, and the sink gets one after the other.
 */
class Poller(
    private val wl: Source,
    private val oebb: Source,
    private val sink: PollSink,
    private val clock: Clock,
    /** False means "no validated network": the poll is skipped without any penalty. */
    private val online: () -> Boolean = { true },
    private val events: PollEvents = object : PollEvents {},
    private val oebbConfig: OebbConfigSource? = null,
    /** ui, watch or work: who polls when the caller names no trigger. */
    private val trigger: () -> String = { "work" },
    /** versionCode of the app, stored with every poll. */
    private val appVersion: Int = 0,
) {
    private val mutex = Mutex()
    private val wlTurn = Mutex()
    private val oebbTurn = Mutex()
    private val digesting = Mutex()
    private val lastRefusal = HashMap<String, String>()
    private val state = MutableStateFlow(
        PollStatus(
            wl = SourceStatus(nextAllowedAt = wl.nextAllowedWall()),
            oebb = SourceStatus(nextAllowedAt = oebb.nextAllowedWall()),
        ),
    )

    /** Last known state of both sources. */
    val status: StateFlow<PollStatus> = state

    /** The current state as a tick result, for callers that could not poll. */
    fun snapshot(online: Boolean = true): TickResult =
        state.value.let { TickResult(clock.wall(), online, it.wl, it.oebb, newIds = 0) }

    /**
     * One poll of both sources. A source whose gate does not open within [maxGateWaitMs] is skipped.
     * A second caller waits for the first. [trigger] is ui, watch or work; null asks the trigger function
     * given to the constructor.
     */
    suspend fun pollOnce(maxGateWaitMs: Long, trigger: String? = null): TickResult = mutex.withLock {
        val who = trigger ?: this.trigger()
        if (!online()) return@withLock offline(who)
        val at = clock.wall()
        val (wlOk, wlNew) = askWl(maxGateWaitMs, who)
        val oebbNew = askOebb(maxGateWaitMs, peerOk = wlOk, who)
        result(at, wlNew + oebbNew)
    }

    /** One poll of the disruption list alone. Offline it counts a skip for both sources, as [pollOnce] does. */
    suspend fun pollWl(maxGateWaitMs: Long): TickResult {
        val who = trigger()
        if (!online()) return offline(who)
        val at = clock.wall()
        return result(at, askWl(maxGateWaitMs, who).second)
    }

    /** One poll of ÖBB alone, not even counted while offline; [peerOk] tells whether Wiener Linien answered a moment ago. */
    suspend fun pollOebb(maxGateWaitMs: Long, peerOk: Boolean): TickResult {
        if (!online()) return snapshot(online = false)
        val at = clock.wall()
        return result(at, askOebb(maxGateWaitMs, peerOk, trigger()))
    }

    private fun result(at: Long, newIds: Int): TickResult = state.value.let { TickResult(at, online = true, it.wl, it.oebb, newIds) }

    /** Nothing is sent; the store only counts the skip. */
    private suspend fun offline(who: String): TickResult {
        withContext(NonCancellable) {
            digesting.withLock {
                val now = clock.wall()
                for (id in SourceId.entries) hand(id.token, PollInput(id, now, now, who, PollResult.Skipped(OFFLINE), appVersion = appVersion))
            }
        }
        return snapshot(online = false)
    }

    /** Whether the answer was healthy, and the number of new incidents. */
    private suspend fun askWl(maxGateWaitMs: Long, who: String): Pair<Boolean, Int> = wlTurn.withLock {
        val call = fetch(wl, SourceId.WL, maxGateWaitMs, peerOk = false, who)
        (call.outcome is Outcome.Ok) to digest(wl, SourceId.WL, call, who)
    }

    private suspend fun askOebb(maxGateWaitMs: Long, peerOk: Boolean, who: String): Int = oebbTurn.withLock {
        if (oebbConfig != null && oebb.nextAllowedWall() - clock.wall() <= maxGateWaitMs) {
            val configCall = oebbConfig.refresh()
            if (configCall.outcome !is Outcome.Skipped) events.http(HttpLine.of(Gates.OEBB_CONFIG, configCall, clock))
        }
        val call = fetch(oebb, SourceId.OEBB, maxGateWaitMs, peerOk, who)
        digest(oebb, SourceId.OEBB, call, who)
    }

    /**
     * One request through the gate. When the caller is cancelled meanwhile (the gate rethrows the
     * cancellation; a request may have left), the sink is told before the cancellation goes on.
     */
    private suspend fun fetch(src: Source, id: SourceId, maxGateWaitMs: Long, peerOk: Boolean, trigger: String): Gated<Fetched> = try {
        src.fetch(maxGateWaitMs, peerOk)
    } catch (e: CancellationException) {
        withContext(NonCancellable) {
            digesting.withLock {
                val now = clock.wall()
                hand(src.name, PollInput(id, now, now, trigger, PollResult.Cancelled, appVersion = appVersion))
            }
        }
        throw e
    }

    /**
     * Status, evidence and the hand-over to the sink. A result that has arrived is processed to the end,
     * also when the caller is cancelled meanwhile. Returns the number of new incidents.
     */
    private suspend fun digest(src: Source, id: SourceId, call: Gated<Fetched>, trigger: String): Int = withContext(NonCancellable) {
        digesting.withLock { digestNow(src, id, call, trigger) }
    }

    private suspend fun digestNow(src: Source, id: SourceId, call: Gated<Fetched>, trigger: String): Int {
        val now = clock.wall()
        val elapsed = clock.elapsed()
        val next = now + (call.nextUp - elapsed).coerceAtLeast(0)
        val startedAt = if (call.startUp > 0) now - (elapsed - call.startUp).coerceAtLeast(0) else now
        val durationMs = (call.endUp - call.startUp).coerceAtLeast(0).toInt()
        fun input(result: PollResult, code: Int = 0, bytes: Int = 0) =
            PollInput(id, startedAt, now, trigger, result, httpCode = code, bytes = bytes, durationMs = durationMs, appVersion = appVersion)
        val prev = if (id == SourceId.WL) state.value.wl else state.value.oebb
        val status: SourceStatus
        val newIncidents: Int
        when (val o = call.outcome) {
            is Outcome.Ok -> {
                val fetched = o.value
                lastRefusal.remove(src.name)
                status = SourceStatus(now, PollOutcome.OK, "", fetched.items.size, lastOkAt = now, nextAllowedAt = next)
                setStatus(id, status)
                // The body is kept when its content differs from the last kept one (decided by the recorder).
                events.answer(src.name, contentKey(fetched.answer), fetched.body)
                newIncidents = hand(src.name, input(PollResult.Ok(fetched.answer), fetched.code, fetched.bytes)).newIncidents
                events.http(HttpLine.of(src.gateKey, call, clock, fetched.items.size, newIncidents))
            }
            is Outcome.Refused -> {
                status = prev.copy(at = now, outcome = PollOutcome.REFUSED, why = o.why, nextAllowedAt = next)
                setStatus(id, status)
                events.http(HttpLine.of(src.gateKey, call, clock))
                // The first body of each kind of refusal is kept: nobody has seen these answers yet.
                if (o.body != null && lastRefusal.put(src.name, o.why) != o.why) {
                    events.raw(src.name, "refused_${o.why}", o.body)
                }
                newIncidents = hand(src.name, input(PollResult.Refused(o.why), o.code, o.bytes)).newIncidents
            }
            is Outcome.Failed -> {
                status = prev.copy(at = now, outcome = PollOutcome.NO_ANSWER, why = o.why, nextAllowedAt = next)
                setStatus(id, status)
                events.http(HttpLine.of(src.gateKey, call, clock))
                newIncidents = hand(src.name, input(PollResult.NoAnswer(o.why))).newIncidents
            }
            is Outcome.Skipped -> {
                setStatus(id, prev.copy(nextAllowedAt = next))
                events.http(HttpLine.of(src.gateKey, call, clock))
                newIncidents = hand(src.name, input(PollResult.Skipped(o.why))).newIncidents
            }
            Outcome.Cancelled -> {
                setStatus(id, prev.copy(nextAllowedAt = next))
                newIncidents = hand(src.name, input(PollResult.Cancelled)).newIncidents
            }
        }
        return newIncidents
    }

    private fun setStatus(id: SourceId, status: SourceStatus) {
        state.update { if (id == SourceId.WL) it.copy(wl = status) else it.copy(oebb = status) }
    }

    /** The sink never throws by contract; if it does anyway, the poll goes on without it. */
    private suspend fun hand(src: String, input: PollInput): PollSummary = try {
        sink.onPoll(input)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        events.error("sink_$src", e)
        PollSummary(newIncidents = 0, events = 0)
    }

    companion object {
        /** Reason token of a poll that was skipped because no validated network was available. */
        const val OFFLINE = "offline"

        /** Hash over the sorted content hashes of the items: equal for equal content, whatever the order of the answer. */
        fun contentKey(answer: SourceAnswer.Ok): String =
            Normalize.sha256Hex(answer.items.map { it.contentHash }.sorted().joinToString("\n")).take(Rules.CONTENT_HASH_HEX)
    }
}
