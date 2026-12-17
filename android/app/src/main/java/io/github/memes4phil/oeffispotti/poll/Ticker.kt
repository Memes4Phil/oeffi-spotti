package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.evidence.Probe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One pass of the loop. [lateMs] is how far behind its slot it started; [missed] slots were skipped before it. */
data class Tick(val seq: Long, val lateMs: Long, val missed: Long)

/**
 * The tick grid, free of Android so that it runs on virtual time.
 * Slots lie [periodMs] apart on the [Clock.elapsed] axis, which counts deep sleep: a sleeping CPU
 * shows up as lateness. A late tick runs once and the slots it slept through are dropped, never replayed.
 */
class TickLoop(
    private val clock: Clock,
    private val periodMs: Long,
    private val body: suspend (Tick) -> Unit,
) {
    suspend fun run(): Nothing {
        var due = clock.elapsed()
        var seq = 0L
        while (true) {
            val late = (clock.elapsed() - due).coerceAtLeast(0)
            val missed = late / periodMs
            body(Tick(seq++, late, missed))
            due += periodMs * (missed + 1)
            delay((due - clock.elapsed()).coerceAtLeast(0))
        }
    }
}

/** Departures somebody looks at. They share the Wiener Linien gate with the disruption list, so they set the pace of both. */
interface DepartureWatch {
    /** True while a screen shows departures. */
    val watching: StateFlow<Boolean>

    /**
     * Asks for departures and lets the disruption list have its turns through [list], which returns when that poll is
     * over. Called only while the app is visible and [watching] is true; cancelled when either ends.
     */
    suspend fun run(list: suspend (tick: Tick, maxGateWaitMs: Long) -> Unit): Nothing
}

/**
 * Who polls when, free of Android so that it runs on virtual time.
 * - The watch service alone: every [Ticker.PERIOD_MS] one poll of both sources, Wiener Linien first.
 * - While the app is visible ÖBB goes its own way: HimSearch is asked whenever its gate opens, the first time at once.
 *   The disruption list keeps the rhythm of [Ticker.PERIOD_MS]; while somebody looks at departures,
 *   [DepartureWatch.run] hands out its turns instead.
 */
class PollLoop(
    private val clock: Clock,
    private val holders: StateFlow<Set<String>>,
    private val departures: DepartureWatch,
    private val poller: Poller,
    /** The gates of [Gates], read for their times only. */
    private val gate: (key: String) -> Gate,
    /** False means "no validated network". */
    private val online: () -> Boolean = { true },
    private val onTick: (Tick) -> Unit = {},
    /** After every poll. */
    private val onResult: (TickResult) -> Unit = {},
    private val onError: (Exception) -> Unit = {},
) {
    suspend fun run() {
        holders.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { on ->
            // A poll that is under way outlives a change of pace, but not the last holder.
            if (on) coroutineScope {
                val polls = this
                launch { holders.map { Ticker.UI in it }.distinctUntilChanged().collectLatest { if (it) oebbLoop(polls) } }
                listLoop(polls)
            }
        }
    }

    private suspend fun CoroutineScope.poll(tick: Tick? = null, ask: suspend () -> TickResult) = launch {
        if (tick != null) onTick(tick)
        val result = try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
            poller.snapshot()
        }
        onResult(result)
    }.join()

    private suspend fun oebbLoop(polls: CoroutineScope): Nothing {
        val wl = gate(Gates.WL)
        while (true) {
            val closed = gate(Gates.OEBB_HIM).nextAllowedUp - clock.elapsed()
            if (closed <= 0 && online()) {
                val peerOk = wl.lastOkUp?.let { clock.elapsed() - it <= PEER_MS } ?: false
                polls.poll { poller.pollOebb(Ticker.MAX_GATE_WAIT_MS, peerOk) }
            }
            // In short steps: another caller can move the gate, and the network comes and goes.
            delay(if (closed > 0) minOf(closed, LOOK_MS) else LOOK_MS)
        }
    }

    private suspend fun listLoop(polls: CoroutineScope) {
        val beganUp = clock.elapsed()
        var opening = true
        val visible = holders.map { Ticker.UI in it }
        combine(visible, departures.watching) { seen, watched -> seen && watched }.distinctUntilChanged().collectLatest { watched ->
            val first = opening
            opening = false
            if (watched) {
                departures.run { tick, maxGateWaitMs -> polls.poll(tick) { poller.pollWl(maxGateWaitMs) } }
            } else {
                lineUp(first, beganUp)
                TickLoop(clock, Ticker.PERIOD_MS) { tick ->
                    val alone = Ticker.UI !in holders.value
                    polls.poll(tick) { if (alone) poller.pollOnce(Ticker.MAX_GATE_WAIT_MS) else poller.pollWl(Ticker.MAX_GATE_WAIT_MS) }
                }.run()
            }
        }
    }

    /**
     * Holds the list back before its first tick. The watch service starts at once. The app has just become visible and
     * no departures were asked for yet: a departures screen that opens, or comes back after a rotation, says so within a
     * moment and goes first. After the departures the list is due [Ticker.PERIOD_MS] after it was polled last, by
     * whomever. Then it lines up here and not inside the gate, so that the departures can still come first.
     */
    private suspend fun lineUp(opening: Boolean, beganUp: Long) {
        if (opening && holders.value != setOf(Ticker.UI)) return
        val wl = gate(Gates.WL)
        if ((gate(Gates.WL_DEPARTURES).lastStartUp ?: Long.MIN_VALUE) < beganUp) delay(OPENING_MS)
        if (!opening) wl.lastStartUp?.let { delay(it + Ticker.PERIOD_MS - clock.elapsed()) }
        while (true) {
            val closed = wl.nextAllowedUp - clock.elapsed()
            // Closed for longer than a call with its gap can last is a pause: the ticks go on and only count it.
            if (closed <= 0 || closed > Gate.CALL_TIMEOUT_MS + wl.gapMs) return
            delay(minOf(closed, LOOK_MS))
        }
    }

    companion object {
        /** Long enough for the first screen to appear. */
        const val OPENING_MS = 500L

        /** For so long an answer of Wiener Linien proves that the network is fine. */
        const val PEER_MS = 60_000L
        private const val LOOK_MS = 1_000L
    }
}

/**
 * The only loop of the process. It runs while at least one holder exists:
 * "watch" (the foreground service) or "ui" (the app is visible).
 */
object Ticker {
    const val PERIOD_MS = 30_000L
    const val MAX_GATE_WAIT_MS = 20_000L
    const val UI = "ui"

    private val holders = MutableStateFlow(emptySet<String>())
    private val results = MutableSharedFlow<TickResult>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** One result per poll, after it has finished. No replay. */
    val ticks: SharedFlow<TickResult> = results

    val active: Boolean get() = holders.value.isNotEmpty()

    fun holds(tag: String): Boolean = tag in holders.value

    fun hold(tag: String) = holders.update { it + tag }

    fun drop(tag: String) = holders.update { it - tag }

    /** Called once, from Application.onCreate. */
    fun start(scope: CoroutineScope, clock: Clock, poller: Poller, departures: DepartureWatch = Graph.departures): Job = scope.launch {
        PollLoop(
            clock, holders, departures, poller, Graph::gate, Probe::online,
            onTick = { Evidence.tick(it, holders.value, Probe.sample("tick")) },
            onResult = { results.tryEmit(it) },
            onError = { Evidence.err("tick", it) },
        ).run()
    }
}
