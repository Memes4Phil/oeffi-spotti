package io.github.memes4phil.oeffispotti.poll

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The only caller of the sources. One poll asks Wiener Linien first, then ÖBB, each through its gate.
 *
 * Change detection is naive on purpose (phase 0): an id that the seen set does not hold is new.
 * The first healthy answer of a source only seeds the set. A failed poll never touches it.
 */
class Poller(
    private val wl: Source,
    private val oebb: Source,
    private val seen: SeenStore,
    private val clock: Clock,
    /** False means "no validated network": the poll is skipped without any penalty. */
    private val online: () -> Boolean = { true },
    private val events: PollEvents = object : PollEvents {},
    private val oebbConfig: OebbConfigSource? = null,
) {
    private val mutex = Mutex()
    private val lastIds = HashMap<String, Set<String>>()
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
     * Polls never overlap: a second caller waits for the first.
     */
    suspend fun pollOnce(maxGateWaitMs: Long): TickResult = mutex.withLock {
        if (!online()) return@withLock snapshot(online = false)
        val at = clock.wall()

        val wlCall = wl.fetch(maxGateWaitMs, peerOk = false)
        val (wlStatus, wlNew) = digest(wl, wlCall, state.value.wl)
        state.update { it.copy(wl = wlStatus) }

        if (oebbConfig != null && oebb.nextAllowedWall() - clock.wall() <= maxGateWaitMs) {
            val configCall = oebbConfig.refresh()
            if (configCall.outcome !is Outcome.Skipped) events.http(HttpLine.of(Gates.OEBB_CONFIG, configCall, clock))
        }
        val oebbCall = oebb.fetch(maxGateWaitMs, peerOk = wlCall.outcome is Outcome.Ok)
        val (oebbStatus, oebbNew) = digest(oebb, oebbCall, state.value.oebb)
        state.update { it.copy(oebb = oebbStatus) }

        TickResult(at, online = true, wlStatus, oebbStatus, wlNew + oebbNew)
    }

    /** Not suspending: a result that has arrived is always processed to the end. */
    private fun digest(src: Source, call: Gated<Fetched>, prev: SourceStatus): Pair<SourceStatus, Int> {
        val now = clock.wall()
        val next = now + (call.nextUp - clock.elapsed()).coerceAtLeast(0)
        return when (val o = call.outcome) {
            is Outcome.Ok -> {
                val diff = diff(src, o.value)
                events.http(HttpLine.of(src.gateKey, call, clock, o.value.items.size, diff.alerts.size))
                try {
                    apply(src, o.value, diff)
                } catch (e: Exception) {
                    events.error("digest_${src.name}", e)
                }
                lastRefusal.remove(src.name)
                SourceStatus(now, PollOutcome.OK, "", o.value.items.size, lastOkAt = now, nextAllowedAt = next) to diff.alerts.size
            }
            is Outcome.Refused -> {
                events.http(HttpLine.of(src.gateKey, call, clock))
                // The first body of each kind of refusal is kept: nobody has seen these answers yet.
                if (o.body != null && lastRefusal.put(src.name, o.why) != o.why) {
                    events.raw(src.name, "refused_${o.why}", o.body)
                }
                prev.copy(at = now, outcome = PollOutcome.REFUSED, why = o.why, nextAllowedAt = next) to 0
            }
            is Outcome.Failed -> {
                events.http(HttpLine.of(src.gateKey, call, clock))
                prev.copy(at = now, outcome = PollOutcome.NO_ANSWER, why = o.why, nextAllowedAt = next) to 0
            }
            is Outcome.Skipped -> {
                events.http(HttpLine.of(src.gateKey, call, clock))
                prev.copy(nextAllowedAt = next) to 0
            }
            Outcome.Cancelled -> prev.copy(nextAllowedAt = next) to 0
        }
    }

    private class Diff(val ids: Set<String>, val seed: Boolean, val alerts: List<Item>, val gone: Int)

    private fun diff(src: Source, fetched: Fetched): Diff {
        val ids = fetched.items.mapTo(LinkedHashSet()) { it.id }
        val gone = lastIds[src.name]?.count { it !in ids } ?: 0
        if (!seen.seeded(src.name)) return Diff(ids, seed = true, alerts = emptyList(), gone = gone)
        val known = seen.ids(src.name)
        return Diff(ids, seed = false, alerts = fetched.items.filter { it.id !in known }, gone = gone)
    }

    private fun apply(src: Source, fetched: Fetched, diff: Diff) {
        lastIds[src.name] = diff.ids
        when {
            diff.seed -> {
                seen.add(src.name, diff.ids, diff.ids)
                events.raw(src.name, "seed", fetched.body)
                events.change(src.name, emptyList(), diff.ids.size, gone = 0, seed = true, notifiedAt = 0)
            }
            diff.alerts.isNotEmpty() -> {
                // Alert first, store second: a crash in between repeats an alert instead of losing it.
                val notifiedAt = try {
                    events.alert(src, diff.alerts)
                } catch (e: Exception) {
                    events.error("alert_${src.name}", e)
                    0L
                }
                val ids = diff.alerts.map { it.id }
                seen.add(src.name, ids, diff.ids)
                events.raw(src.name, "change", fetched.body)
                events.change(src.name, ids, ids.size, diff.gone, seed = false, notifiedAt = notifiedAt)
            }
            diff.gone > 0 -> {
                events.raw(src.name, "gone", fetched.body)
                events.change(src.name, emptyList(), 0, diff.gone, seed = false, notifiedAt = 0)
            }
        }
    }
}
