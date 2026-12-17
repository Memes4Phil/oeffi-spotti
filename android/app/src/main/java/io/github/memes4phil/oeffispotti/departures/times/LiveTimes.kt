package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.departures.SourceTimes
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TimesSnapshot
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.poll.Clock
import io.github.memes4phil.oeffispotti.poll.DepartureWatch
import io.github.memes4phil.oeffispotti.poll.Gate
import io.github.memes4phil.oeffispotti.poll.Gated
import io.github.memes4phil.oeffispotti.poll.GatedHttp
import io.github.memes4phil.oeffispotti.poll.Gates
import io.github.memes4phil.oeffispotti.poll.HttpLine
import io.github.memes4phil.oeffispotti.poll.HttpReq
import io.github.memes4phil.oeffispotti.poll.HttpRes
import io.github.memes4phil.oeffispotti.poll.OebbConfig
import io.github.memes4phil.oeffispotti.poll.OebbConfigSource
import io.github.memes4phil.oeffispotti.poll.OebbHimSource
import io.github.memes4phil.oeffispotti.poll.Outcome
import io.github.memes4phil.oeffispotti.poll.PollEvents
import io.github.memes4phil.oeffispotti.poll.PollLoop
import io.github.memes4phil.oeffispotti.poll.Poller
import io.github.memes4phil.oeffispotti.poll.Tick
import io.github.memes4phil.oeffispotti.poll.Ticker
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The departures of the visible screen, kept in memory only. What was asked for is never logged: the evidence
 * gets the same [HttpLine] as every other call, without the address.
 *
 * Wiener Linien is asked in slots [SLOT_MS] apart that are shared with the disruption list: departures, list,
 * departures, and again. So the departures are at most two slots old and the list three. A slot can be used up to
 * one slot early when somebody waits for an answer, or when the list is older than its three slots: the first station
 * after a move is there as soon as the gate opens, the list follows the first departures as soon as it opens again,
 * and somebody who keeps moving still causes no more requests than somebody who stands still.
 * The trains have gates of their own and are asked whenever those open.
 *
 * [run] is called by the poll loop and only while the app is visible; without it nothing is ever sent.
 */
class LiveTimes internal constructor(
    private val http: GatedHttp,
    private val clock: Clock,
    /** Outlives the screen: a request that is already out may finish. */
    private val scope: CoroutineScope,
    private val numbers: StationNumbers,
    private val config: () -> OebbConfig = { OebbConfigSource.FALLBACK },
    /** False means "no validated network": nothing is sent. */
    private val online: () -> Boolean = { true },
    private val events: PollEvents = object : PollEvents {},
) : DepartureTimes, DepartureWatch {
    /** One good answer; [up] is its [Clock.elapsed] time. */
    private class Known<T>(val value: T, val wall: Long, val up: Long)

    /** Why there is nothing newer. */
    private class Fault(val state: TimesState, val why: String)

    private val wlGate = http.gate(Gates.WL_DEPARTURES)
    private val listGate = http.gate(Gates.WL)
    private val snapshot = MutableStateFlow(TimesSnapshot())
    private val watched = MutableStateFlow(false)

    /** Counts the wishes, so that a waiting loop looks again. */
    private val wishes = MutableStateFlow(0)

    override val times: StateFlow<TimesSnapshot> = snapshot
    override val watching: StateFlow<Boolean> = watched

    // Shared with the screen and with requests that outlive it: guarded by the lock, which is never held while waiting.
    private val lock = Any()
    private var wish = TimesRequest(emptyList(), null)

    /** The latest good answer of Wiener Linien, whole: never mixed with an earlier one. */
    private var stops: Known<Map<Int, List<LineTimes>>>? = null
    private val trains = HashMap<TrainStation, Known<List<LineTimes>>>()

    /** Stations where ÖBB knows no train stop; asked again after a [refresh] only. */
    private val noTrains = HashSet<TrainStation>()
    private var wlFault: Fault? = null
    private var trainFault: Fault? = null
    private var wlNext: Long? = null
    private var trainNext: Long? = null

    /** When the screen became visible. */
    private var watchUp = 0L

    /** The stations of the last request that went out, and whether a [refresh] is still to be done. */
    private var asked = emptySet<Int>()
    private var pulled = false

    /** Somebody waits for departures that nobody has asked for yet. */
    private val urgent: Boolean get() = pulled || wish.stops.any { it !in asked }

    /** The departures missed their turn (pause, no network): they go first as soon as it is possible again. */
    private var blocked = false

    /** A second attempt of the departures failed as well: the next opening of the gate is the list's. */
    private var listFirst = false

    /** Time of the slot used last, and the slot from which the disruption list has its turn. The Wiener Linien loop's own. */
    private var slot = Long.MIN_VALUE / 2
    private var listDue = Long.MIN_VALUE / 2

    /** The Wiener Linien request that is out; it may outlive the [run] that sent it. */
    @Volatile
    private var flying: Job? = null

    // --- the screen -----------------------------------------------------------------------------

    /**
     * Only which stations are asked for counts, not their order: it is nearest first and says where the user is. So
     * when more than [WlMonitor.MAX_STOPS] come, which do not fit into one request, the ones left out are not the
     * farthest; it is the screen's part to ask for no more.
     */
    override fun watch(request: TimesRequest) {
        synchronized(lock) {
            val next = TimesRequest(request.stops.distinct().sorted().take(WlMonitor.MAX_STOPS), request.train)
            if (watched.value && next == wish) return
            val up = clock.elapsed()
            if (!watched.value) watchUp = up
            trains.values.removeIf { up - it.up > KEEP_MS }
            if (next.train != wish.train) trainNext = null
            wish = next
            wlNext = wlGate.nextAllowedUp
            watched.value = true
            publish()
        }
        wishes.update { it + 1 }
    }

    override fun stop() {
        synchronized(lock) {
            watched.value = false
            publish()
        }
        wishes.update { it + 1 }
    }

    override fun refresh() {
        synchronized(lock) {
            if (!watched.value) return
            pulled = true
            noTrains.clear()
        }
        wishes.update { it + 1 }
    }

    // --- the loops ------------------------------------------------------------------------------

    override suspend fun run(list: suspend (tick: Tick, maxGateWaitMs: Long) -> Unit): Nothing = coroutineScope {
        launch { trainLoop() }
        // A request from before the screen was left: its answer counts, and its slot is used.
        flying?.join()
        // Other screens, the watch service and the worker poll the list too.
        listGate.lastStartUp?.let { listDue = maxOf(listDue, it + LIST_MS) }
        val listWasDue = listDue
        val now = clock.elapsed()
        // Away for longer than a slot: the departures go first again, and the list takes the slot after them.
        val fresh = now >= slot + SLOT_MS
        if (fresh) {
            slot = now - SLOT_MS
            listDue = maxOf(listDue, now + SLOT_MS)
            listFirst = false
        }
        if (awaitStations() || !fresh) wlLoop(list)
        // Still no stations: the list does not wait any longer.
        listDue = maxOf(listWasDue, slot + SLOT_MS)
        wlLoop(list)
    }

    /** Keeps the slot free for stations that are not known yet. False when the time for that is over without any. */
    private suspend fun awaitStations(): Boolean {
        val left = watchUp + DepartureTimes.FIRST_WAIT_MS - clock.elapsed()
        return withTimeoutOrNull(left.coerceAtLeast(0)) { wishes.first { synchronized(lock) { wish.stops.isNotEmpty() } } } != null ||
            synchronized(lock) { wish.stops.isNotEmpty() }
    }

    private suspend fun wlLoop(list: suspend (Tick, Long) -> Unit): Nothing {
        var seq = 0L
        while (true) {
            val seen = wishes.value
            val now = clock.elapsed()
            val open = wlGate.nextAllowedUp
            val due = slot + SLOT_MS
            // Any stations at all; somebody waits for them; they missed their turn and go first.
            val (any, waiting, behind) = synchronized(lock) {
                wlNext = open
                wlFault = wlFault ?: paused(wlGate, stops)
                publish()
                val any = wish.stops.isNotEmpty()
                Triple(any, any && (urgent || blocked), any && blocked && !listFirst)
            }
            val openInTime = open < due + SLOT_MS
            val listTurn = when {
                listFirst && openInTime -> true
                behind && open <= now && online() -> false
                // Whoever waits for departures goes before the list, but takes its turn only once.
                else -> due >= listDue - SLOT_MS / 2 && !(waiting && due < listDue + SLOT_MS)
            }
            val from = when {
                waiting -> slot
                listTurn -> listGate.lastStartUp?.let { (it + LIST_MS).coerceIn(slot, due) } ?: slot
                else -> due
            }
            when {
                listTurn -> {
                    val at = if (!openInTime) due else if (behind) maxOf(due, open) else maxOf(from, open)
                    if (now < at) {
                        idle(at, seen)
                    } else {
                        use(due)
                        // Overtaken once it keeps its row; early or later than that it starts a new one.
                        listDue = (if (due - listDue in 0..SLOT_MS) listDue else due) + LIST_MS
                        if (openInTime) listFirst = false
                        list(Tick(seq++, (now - due).coerceAtLeast(0), 0), if (behind) 0 else Ticker.MAX_GATE_WAIT_MS)
                    }
                }
                // Nothing to ask for, or no chance in this slot: it passes.
                !any || !openInTime -> if (now < due) {
                    idle(due, seen)
                } else {
                    synchronized(lock) { blocked = any }
                    use(due)
                }
                now < maxOf(from, open) -> idle(maxOf(from, open), seen)
                !online() -> {
                    synchronized(lock) {
                        wlFault = OFFLINE
                        blocked = true
                        publish()
                    }
                    if (now >= due + SLOT_MS) use(due)
                    idle(now + LOOK_MS, seen)
                }
                else -> askStops(due)
            }
        }
    }

    /** A slot that was used early counts at its own time; after one that came late the next is a whole slot away. */
    private fun use(due: Long) {
        slot = maxOf(due, clock.elapsed())
    }

    private suspend fun askStops(due: Long) {
        var stations = emptyList<Int>()
        val again = blocked
        send(
            Gates.WL_DEPARTURES,
            request = {
                synchronized(lock) {
                    stations = wish.stops
                    asked = stations.toSet()
                    pulled = false
                    use(due)
                }
                HttpReq(WlMonitor.url(stations))
            },
            read = { WlMonitor.read(it, stations) },
            flying = { flying = it },
        ) { call ->
            val ok = call.outcome as? Outcome.Ok
            synchronized(lock) {
                // No data right now: the last times stay, and the next turn comes as usual.
                ok?.value?.let { stops = Known(it, clock.wall(), call.endUp) }
                blocked = ok == null
                listFirst = ok == null && again
                wlFault = if (ok != null && ok.value == null) NO_DATA else fault(call.outcome)
                wlNext = call.nextUp
                publish()
            }
        }
    }

    private suspend fun trainLoop(): Nothing {
        while (true) {
            val seen = wishes.value
            val station = synchronized(lock) { wish.train?.takeIf { it !in noTrains } }
            if (station == null) {
                wishes.first { it != seen }
                continue
            }
            val number = numbers.load(station)
            val gate = http.gate(if (number == null) Gates.OEBB_GEO else Gates.OEBB_BOARD)
            val now = clock.elapsed()
            val open = gate.nextAllowedUp
            synchronized(lock) {
                trainNext = open
                trainFault = trainFault ?: paused(gate, trains[station])
                publish()
            }
            when {
                now < open -> idle(open, seen)
                !online() -> {
                    synchronized(lock) {
                        trainFault = OFFLINE
                        publish()
                    }
                    idle(now + LOOK_MS, seen)
                }
                number == null -> askNumber(station)
                else -> askTrains(station, number)
            }
        }
    }

    private suspend fun askNumber(station: TrainStation) = send(
        Gates.OEBB_GEO,
        request = { HttpReq(OebbHimSource.URL, OebbTrains.stationBody(config(), station.at)) },
        read = { OebbTrains.readStation(it, peerOk()) },
    ) { call ->
        val ok = call.outcome as? Outcome.Ok
        ok?.value?.let { numbers.save(station, it) }
        synchronized(lock) {
            if (ok != null && ok.value == null) noTrains += station
            trainFault = fault(call.outcome)
            trainNext = call.nextUp
            publish()
        }
    }

    private suspend fun askTrains(station: TrainStation, number: String) = send(
        Gates.OEBB_BOARD,
        request = { HttpReq(OebbHimSource.URL, OebbTrains.boardBody(config(), number, clock.wall())) },
        read = { OebbTrains.readBoard(it, peerOk()) },
    ) { call ->
        synchronized(lock) {
            (call.outcome as? Outcome.Ok)?.let { trains[station] = Known(it.value, clock.wall(), call.endUp) }
            trainFault = fault(call.outcome)
            trainNext = call.nextUp
            publish()
        }
    }

    /** Wiener Linien answered a moment ago, so the network is fine. */
    private fun peerOk(): Boolean = wlGate.lastOkUp?.let { clock.elapsed() - it <= PollLoop.PEER_MS } ?: false

    /**
     * One request, only through a gate that is open already. Leaving the screen cancels it as long as nothing was
     * sent; a request that is out may finish, so that its answer is there when the screen comes back.
     */
    private suspend fun <T> send(
        key: String,
        request: () -> HttpReq,
        read: (HttpRes) -> Outcome<T>,
        flying: (Job) -> Unit = {},
        done: (Gated<T>) -> Unit,
    ) {
        val out = AtomicBoolean()
        var sent = false
        val job = scope.launch {
            try {
                val call = http.call(
                    key, 0,
                    {
                        if (!watched.value) throw CancellationException("left")
                        out.set(true)
                        request()
                    },
                    read,
                )
                events.http(HttpLine.of(http.gate(key).key, call, clock))
                if (call.outcome is Outcome.Skipped) return@launch
                sent = true
                done(call)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                events.error("times", e)
            }
        }
        flying(job)
        try {
            job.join()
        } catch (e: CancellationException) {
            if (!out.get()) job.cancel()
            throw e
        }
        // Somebody else used the gate in between, or its state could not be written: look again a little later.
        if (!sent) delay(LOOK_MS)
    }

    /** Waits for [until] or a new wish. In short steps: another call can move the gate, and data grows old. */
    private suspend fun idle(until: Long, seen: Int) {
        withTimeoutOrNull((until - clock.elapsed()).coerceIn(1, LOOK_MS)) { wishes.first { it != seen } }
    }

    // --- what the screen sees -------------------------------------------------------------------

    private fun fault(outcome: Outcome<*>): Fault? = when (outcome) {
        is Outcome.Refused -> Fault(TimesState.REFUSED, outcome.why)
        is Outcome.Failed -> Fault(TimesState.NO_ANSWER, outcome.why)
        else -> null
    }

    /** The gate is paused after a failure that was not ours, and what is known is not fresh: say so. */
    private fun paused(gate: Gate, known: Known<*>?): Fault? {
        val now = clock.elapsed()
        val left = gate.nextAllowedUp - now
        if (gate.failures == 0 || left <= 0 || (known != null && now - known.up <= TimesState.FRESH_MS)) return null
        return Fault(if (left > SILENCE_PAUSE_MS) TimesState.REFUSED else TimesState.NO_ANSWER, "paused")
    }

    /** Call with the lock held. */
    private fun publish() {
        val old = snapshot.value
        val station = wish.train
        val board = station?.let { trains[it] }
        snapshot.value = TimesSnapshot(
            stops = stops?.value.orEmpty(),
            wl = source(stops, wlFault, wlNext.takeIf { wish.stops.isNotEmpty() }, old.wl),
            trainStation = station,
            trains = board?.value.orEmpty(),
            train = when (station) {
                null -> SourceTimes()
                in noTrains -> SourceTimes(TimesState.REFUSED, why = "no_station")
                else -> source(board, trainFault, trainNext, old.train)
            },
        )
    }

    private fun source(known: Known<*>?, fault: Fault?, nextUp: Long?, old: SourceTimes): SourceTimes {
        val now = clock.elapsed()
        // The two clocks are read one after the other: a difference of milliseconds is no news.
        val next = nextUp?.takeIf { watched.value }?.let { clock.wall() + (it - now) }
            ?.let { at -> old.nextAt?.takeIf { abs(it - at) < LOOK_MS } ?: at }
        val state = when {
            fault != null -> fault.state
            known == null -> TimesState.LOADING
            now - known.up <= TimesState.FRESH_MS -> TimesState.FRESH
            else -> TimesState.STALE
        }
        return SourceTimes(state, known?.wall, next, fault?.why)
    }

    companion object {
        const val SLOT_MS = 20_000L

        /** Every third slot is the disruption list's. */
        const val LIST_MS = 3 * SLOT_MS

        /** Longest sleep of a loop. */
        private const val LOOK_MS = 1_000L

        /** Older trains are dropped when the screen asks for something new. */
        private const val KEEP_MS = 10 * 60_000L

        /** Longest pause of any gate after no answer; a longer one follows a refusal. */
        private const val SILENCE_PAUSE_MS = 2 * 60_000L

        private val OFFLINE = Fault(TimesState.NO_ANSWER, Poller.OFFLINE)
        private val NO_DATA = Fault(TimesState.NO_ANSWER, "mc_${WlMonitor.NO_DATA}")
    }
}
