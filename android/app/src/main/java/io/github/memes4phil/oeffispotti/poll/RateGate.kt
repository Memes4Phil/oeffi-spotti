package io.github.memes4phil.oeffispotti.poll

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Persisted gate state. [nextElapsed] is valid only while [boot] is the current boot; [nextWall] survives a reboot. */
data class GateStamp(val boot: Int, val nextElapsed: Long, val nextWall: Long, val fails: Int)

interface GateStore {
    /** Null when nothing usable is stored for [key]. */
    fun load(key: String): GateStamp?

    /** Must be on disk when it returns. False (or an exception) means the write failed. */
    fun commit(key: String, stamp: GateStamp): Boolean
}

/**
 * Rate gate for one key. Every request of that key in this process runs inside [call].
 *
 * Guarantees, with [gapMs] as the minimum distance:
 * - [fromEnd] = true: the next block starts at least [gapMs] after the previous one ended.
 * - [fromEnd] = false: the next block starts at least [gapMs] after the previous one started.
 * - A failure pauses the key for the matching ladder step ([transport] for "no answer", [refused] for
 *   "answered but refused"); the last step is the cap. Success resets the ladder.
 * - The next allowed time is written to [store] before the block runs, assuming the block takes the
 *   full [timeoutMs], and again when it ends. A process that dies mid-call therefore restarts closed.
 * - Restore: same boot count -> the stored elapsed stamp. Otherwise the stored wall-clock remainder,
 *   clamped to [[floorMs], cap]. Nothing stored -> closed for [floorMs].
 * - The block is cut off after [timeoutMs], so the write-ahead stamp is always late enough.
 *
 * One process only: the manifest must not declare android:process anywhere.
 */
class Gate(
    val key: String,
    val gapMs: Long,
    private val fromEnd: Boolean,
    private val transport: LongArray,
    private val refused: LongArray,
    private val store: GateStore,
    private val clock: Clock,
    private val timeoutMs: Long = CALL_TIMEOUT_MS,
    floorMs: Long = gapMs,
    /** Called for a call that was cancelled after the gate opened; the only way such a call gets logged. */
    private val onCancelled: (key: String, call: Gated<Nothing>) -> Unit = { _, _ -> },
) {
    private val mutex = Mutex()
    private val capMs = maxOf(gapMs, transport.last(), refused.last())

    @Volatile
    private var fails = 0

    @Volatile
    private var nextAt = 0L

    init {
        val now = clock.elapsed()
        val boot = clock.boot()
        val stored = try { store.load(key) } catch (e: Exception) { null }
        val sameBoot = stored != null && boot > 0 && stored.boot == boot
        if (stored != null) fails = stored.fails.coerceIn(0, MAX_FAILS)
        nextAt = when {
            stored == null -> now + floorMs
            sameBoot -> minOf(stored.nextElapsed, now + capMs + timeoutMs)
            else -> now + (stored.nextWall - clock.wall()).coerceIn(floorMs, capMs)
        }
        // Rebase the stamp onto this boot. Otherwise every new process would pay the floor again,
        // and a short-lived process (the 15-minute worker) would never get through.
        if (!sameBoot) persist(now)
    }

    /** Consecutive failures so far. */
    val failures: Int get() = fails

    /** Earliest start of the next call as a [Clock.elapsed] value. */
    val nextAllowedUp: Long get() = nextAt

    /** Earliest start of the next call as wall-clock epoch milliseconds. */
    fun nextAllowedWall(): Long = clock.wall() + (nextAt - clock.elapsed()).coerceAtLeast(0)

    /**
     * Runs [block] when the gate opens within [maxWaitMs]; otherwise returns [Outcome.Skipped] at once.
     * Calls on one gate run one after the other. Cancellation is passed on after the gate has settled.
     */
    suspend fun <T> call(maxWaitMs: Long, block: suspend () -> Outcome<T>): Gated<T> = mutex.withLock {
        val asked = clock.elapsed()
        var wait = nextAt - asked
        if (wait > maxWaitMs) return@withLock skipped(wait, "gate")
        var rounds = 0
        while (wait > 0) {
            // delay() and the clock may disagree; the clock decides, and the gate stays closed on doubt.
            if (rounds++ == 2) return@withLock skipped(wait, "clock")
            delay(wait)
            wait = nextAt - clock.elapsed()
        }

        val start = clock.elapsed()
        val before = nextAt
        nextAt = start + timeoutMs + gapMs
        if (!persist(start)) {
            nextAt = before
            return@withLock skipped(0, "store")
        }

        var result: Outcome<T> = Outcome.Cancelled
        var end = start
        try {
            result = withTimeoutOrNull(timeoutMs) { block() } ?: Outcome.Failed("gate_timeout", timeout = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result = Outcome.Failed(e.javaClass.simpleName)
        } finally {
            end = settle(result, start)
            if (result is Outcome.Cancelled) {
                onCancelled(key, Gated(Outcome.Cancelled, start - asked, start, end, fails, nextAt))
            }
        }
        Gated(result, start - asked, start, end, fails, nextAt)
    }

    /** Not suspending on purpose: it runs to the end even when the caller is cancelled. */
    private fun settle(result: Outcome<*>, start: Long): Long {
        val end = clock.elapsed()
        fails = when (result) {
            is Outcome.Ok -> 0
            is Outcome.Refused, is Outcome.Failed -> minOf(fails + 1, MAX_FAILS)
            else -> fails
        }
        val pause = when (result) {
            is Outcome.Refused -> refused[minOf(fails, refused.size) - 1]
            is Outcome.Failed -> transport[minOf(fails, transport.size) - 1]
            else -> gapMs
        }
        val base = if (fromEnd || result !is Outcome.Ok) end else start
        nextAt = base + maxOf(gapMs, pause)
        persist(end)
        return end
    }

    private fun persist(now: Long): Boolean = try {
        store.commit(key, GateStamp(clock.boot(), nextAt, clock.wall() + (nextAt - now), fails))
    } catch (e: Exception) {
        false
    }

    private fun skipped(waitMs: Long, why: String): Gated<Nothing> =
        Gated(Outcome.Skipped(waitMs, why), waitMs, 0, 0, fails, nextAt)

    companion object {
        /** Hard limit for one guarded block; the HTTP client's own call timeout is shorter. */
        const val CALL_TIMEOUT_MS = 12_000L
        private const val MAX_FAILS = 1_000
    }
}
