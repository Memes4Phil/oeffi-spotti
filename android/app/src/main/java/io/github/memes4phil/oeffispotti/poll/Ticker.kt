package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.evidence.Probe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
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

/**
 * The only loop of the process. It runs while at least one holder exists:
 * "watch" (the foreground service) or "ui" (the app is visible).
 */
object Ticker {
    const val PERIOD_MS = 30_000L
    const val MAX_GATE_WAIT_MS = 20_000L

    private val holders = MutableStateFlow(emptySet<String>())
    private val results = MutableSharedFlow<TickResult>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** One result per tick, after the poll of that tick has finished. No replay. */
    val ticks: SharedFlow<TickResult> = results

    val active: Boolean get() = holders.value.isNotEmpty()

    fun holds(tag: String): Boolean = tag in holders.value

    fun hold(tag: String) = holders.update { it + tag }

    fun drop(tag: String) = holders.update { it - tag }

    /** Called once, from Application.onCreate. */
    fun start(scope: CoroutineScope, clock: Clock, poller: Poller): Job = scope.launch {
        val loop = TickLoop(clock, PERIOD_MS) { tick ->
            Evidence.tick(tick, holders.value, Probe.sample("tick"))
            val result = try {
                poller.pollOnce(MAX_GATE_WAIT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Evidence.err("tick", e)
                poller.snapshot()
            }
            results.tryEmit(result)
        }
        holders.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { on -> if (on) loop.run() }
    }
}
