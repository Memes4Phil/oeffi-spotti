package io.github.memes4phil.oeffispotti.poll

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Persisted gate state. [nextElapsed] is valid only while [boot] is the current boot; [nextWall] survives a reboot.
 * [fails] counts the consecutive failures of everything behind the gate; [services] those of each service alone and is
 * empty for a gate that has only one.
 */
data class GateStamp(val boot: Int, val nextElapsed: Long, val nextWall: Long, val fails: Int, val services: Map<String, Int> = emptyMap())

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
 * - Several services of one operator can share a gate ([service]): one mutex, one next time, and a pause closes it for
 *   all of them. Each has a ladder of its own on top of the common one, and the longer pause counts: the success of one
 *   service does not shorten the pauses of another that is refused every time.
 * - The next allowed time is written to [store] before the block runs, assuming the block takes the
 *   full [timeoutMs], and again when it ends. A process that dies mid-call therefore restarts closed.
 * - Restore: same boot count -> the stored elapsed stamp. Otherwise the stored wall-clock remainder,
 *   clamped to [[floorMs], cap]. Nothing stored -> closed for [floorMs].
 * - The block is cut off [timeoutMs] after that write began, so the write-ahead stamp is always late enough. It starts
 *   only when the write is done, and that is the start the next call is measured from.
 *
 * One process only: the manifest must not declare android:process anywhere.
 */
class Gate private constructor(
    val key: String,
    val gapMs: Long,
    private val fromEnd: Boolean,
    private val transport: LongArray,
    private val refused: LongArray,
    private val store: GateStore,
    private val clock: Clock,
    private val timeoutMs: Long,
    /** Called for a call that was cancelled after the gate opened; the only way such a call gets logged. */
    private val onCancelled: (key: String, call: Gated<Nothing>) -> Unit,
    /** Null when there is only one. */
    private val service: String?,
    private val door: Door,
) {
    constructor(
        key: String,
        gapMs: Long,
        fromEnd: Boolean,
        transport: LongArray,
        refused: LongArray,
        store: GateStore,
        clock: Clock,
        timeoutMs: Long = CALL_TIMEOUT_MS,
        floorMs: Long = gapMs,
        onCancelled: (key: String, call: Gated<Nothing>) -> Unit = { _, _ -> },
    ) : this(key, gapMs, fromEnd, transport, refused, store, clock, timeoutMs, onCancelled, service = null, Door()) {
        restore(floorMs)
    }

    /** What all services behind the gate share. */
    private class Door {
        val mutex = Mutex()

        @Volatile
        var nextAt = 0L

        /** Consecutive failures, whoever had them; and those of each service. */
        @Volatile
        var fails = 0
        val services = ConcurrentHashMap<String, Int>()

        @Volatile
        var okUp: Long? = null
    }

    @Volatile
    private var startUp: Long? = null

    /** The same gate for one of several services, with its own failures and its own [lastStartUp]. */
    fun service(name: String): Gate =
        Gate(key, gapMs, fromEnd, transport, refused, store, clock, timeoutMs, onCancelled, name, door)

    private fun restore(floorMs: Long) {
        val capMs = maxOf(gapMs, transport.last(), refused.last())
        val now = clock.elapsed()
        val boot = clock.boot()
        val stored = try { store.load(key) } catch (e: Exception) { null }
        val sameBoot = stored != null && boot > 0 && stored.boot == boot
        if (stored != null) {
            door.fails = stored.fails.coerceIn(0, MAX_FAILS)
            for ((name, fails) in stored.services) door.services[name] = fails.coerceIn(0, MAX_FAILS)
        }
        door.nextAt = when {
            stored == null -> now + floorMs
            sameBoot -> minOf(stored.nextElapsed, now + capMs + timeoutMs)
            else -> now + (stored.nextWall - clock.wall()).coerceIn(floorMs, capMs)
        }
        // Rebase the stamp onto this boot. Otherwise every new process would pay the floor again,
        // and a short-lived process (the 15-minute worker) would never get through.
        if (!sameBoot) persist(now)
    }

    /** Consecutive failures so far: of this service or of all together, whichever is more. */
    val failures: Int get() = maxOf(door.fails, service?.let { door.services[it] } ?: 0)

    /** Earliest start of the next call as a [Clock.elapsed] value. */
    val nextAllowedUp: Long get() = door.nextAt

    /** Earliest start of the next call as wall-clock epoch milliseconds. */
    fun nextAllowedWall(): Long = clock.wall() + (door.nextAt - clock.elapsed()).coerceAtLeast(0)

    /** Start of this service's last call in this process, also while it is out; a cancelled call does not count. */
    val lastStartUp: Long? get() = startUp

    /** End of the last healthy call of any service in this process. */
    val lastOkUp: Long? get() = door.okUp

    /**
     * Runs [block] when the gate opens within [maxWaitMs]; otherwise returns [Outcome.Skipped] at once.
     * Calls on one gate run one after the other. Cancellation is passed on after the gate has settled.
     */
    suspend fun <T> call(maxWaitMs: Long, block: suspend () -> Outcome<T>): Gated<T> = door.mutex.withLock {
        val asked = clock.elapsed()
        var wait = door.nextAt - asked
        if (wait > maxWaitMs) return@withLock skipped(wait, "gate")
        var rounds = 0
        while (wait > 0) {
            // delay() and the clock may disagree; the clock decides, and the gate stays closed on doubt.
            if (rounds++ == 2) return@withLock skipped(wait, "clock")
            delay(wait)
            wait = door.nextAt - clock.elapsed()
        }

        val written = clock.elapsed()
        val before = door.nextAt
        door.nextAt = written + timeoutMs + gapMs
        if (!persist(written)) {
            door.nextAt = before
            return@withLock skipped(0, "store")
        }

        // A slow disk must not bring the next call closer to this one.
        val start = clock.elapsed()
        val previous = startUp
        startUp = start
        var result: Outcome<T> = Outcome.Cancelled
        var end = start
        try {
            result = withTimeoutOrNull(written + timeoutMs - start) { block() } ?: Outcome.Failed("gate_timeout", timeout = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result = Outcome.Failed(e.javaClass.simpleName)
        } finally {
            end = settle(result, start)
            if (result is Outcome.Cancelled) {
                startUp = previous
                onCancelled(key, Gated(Outcome.Cancelled, start - asked, start, end, failures, door.nextAt))
            }
        }
        Gated(result, start - asked, start, end, failures, door.nextAt)
    }

    /** Not suspending on purpose: it runs to the end even when the caller is cancelled. */
    private fun settle(result: Outcome<*>, start: Long): Long {
        val end = clock.elapsed()
        fun count(before: Int) = when (result) {
            is Outcome.Ok -> 0
            is Outcome.Refused, is Outcome.Failed -> minOf(before + 1, MAX_FAILS)
            else -> before
        }
        door.fails = count(door.fails)
        if (service != null) door.services[service] = count(door.services[service] ?: 0)
        if (result is Outcome.Ok) door.okUp = end
        val pause = when (result) {
            is Outcome.Refused -> refused[minOf(failures, refused.size) - 1]
            is Outcome.Failed -> transport[minOf(failures, transport.size) - 1]
            else -> gapMs
        }
        val base = if (fromEnd || result !is Outcome.Ok) end else start
        door.nextAt = base + maxOf(gapMs, pause)
        persist(end)
        return end
    }

    private fun persist(now: Long): Boolean = try {
        store.commit(key, GateStamp(clock.boot(), door.nextAt, clock.wall() + (door.nextAt - now), door.fails, door.services.toMap()))
    } catch (e: Exception) {
        false
    }

    private fun skipped(waitMs: Long, why: String): Gated<Nothing> =
        Gated(Outcome.Skipped(waitMs, why), waitMs, 0, 0, failures, door.nextAt)

    companion object {
        /** Hard limit for one guarded block; the HTTP client's own call timeout is shorter. */
        const val CALL_TIMEOUT_MS = 12_000L
        private const val MAX_FAILS = 1_000
    }
}
