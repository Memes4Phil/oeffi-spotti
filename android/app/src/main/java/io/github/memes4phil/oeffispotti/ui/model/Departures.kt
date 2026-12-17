package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.BoardRow
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.departures.Departure
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.LineTimes
import io.github.memes4phil.oeffispotti.departures.SourceTimes
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.TimesSnapshot
import io.github.memes4phil.oeffispotti.departures.TimesState
import io.github.memes4phil.oeffispotti.departures.TrainStation
import io.github.memes4phil.oeffispotti.departures.Walk
import io.github.memes4phil.oeffispotti.departures.stops.metresFrom
import java.time.ZoneId
import kotlin.math.abs

/** The user's position. [ageMs]: how long ago it was taken. */
data class Here(val at: GeoPoint, val accuracyM: Float = 0f, val ageMs: Long = 0)

/** How sure a time is; each kind has its own look: plain, with a small clock, struck through with the word. */
enum class TimeKind { LIVE, TIMETABLE, CANCELLED }

/** One departure of a row: "4" "min", "now", "23:04", or "23:04" "cancelled". */
data class TimeCell(
    val value: UiText,
    val unit: UiText?,
    val kind: TimeKind,
    /** False sets it small and grey: clearly too late to get there on foot. */
    val reachable: Boolean,
    /** The next one to catch, shown larger. */
    val main: Boolean,
    val spoken: UiText,
)

/** A disruption of a line right now, and the incident that the mark opens. */
data class Mark(val severity: Severity, val incidentId: String)

/** A board row of kind STOP ("Kein Halt") and how many platforms of one station it concerns. */
data class StopMessage(val row: BoardRow, val platforms: Int)

/** A [StopMessage] as the card of its station shows it; the mark opens the incident. */
data class StopNotice(val text: UiText, val mark: Mark)

/** One line in one direction at one station. Either [times] or, when there are none, a [note] that says why. */
data class LineRow(
    val key: String,
    val line: LineRef,
    val towards: String,
    /** The walking time to this line, when it clearly differs from that of the station. */
    val way: UiText?,
    val times: List<TimeCell>,
    val note: UiText?,
    val mark: Mark?,
    /** What the star button adds. */
    val star: Star,
    /** The stars that fill the star button now, and that it takes away. */
    val covering: List<Star>,
    /** The row as one sentence, for TalkBack. */
    val spoken: UiText,
) {
    val starred: Boolean get() = covering.isNotEmpty()
}

/** One station with its lines. */
data class StationBlock(
    val key: String,
    val name: String,
    /** Distance and walking time, when the position is known. */
    val meta: UiText?,
    val rows: List<LineRow>,
    /** Why there are no [rows]. */
    val note: UiText? = null,
    /** Platforms that are not served, moved or closed. */
    val notices: List<StopNotice> = emptyList(),
    /** What this card leaves out and where to find it. Muted, below the rows. */
    val hints: List<UiText> = emptyList(),
)

/** How old the times of one operator are, said only when they are old. [failing]: the operator did not give new ones. */
data class AgeNote(val text: UiText, val failing: Boolean)

/** Everything the departures screen shows. */
data class DeparturesModel(
    /** The station the user searched for. */
    val picked: StationBlock?,
    /** Old times that concern the blocks at the top. */
    val ages: List<AgeNote>,
    /** Old disruption data: without it a line without a mark would look undisturbed. */
    val marksAge: UiText?,
    /** "Your lines": one block per station, starred lines only. */
    val mine: List<StationBlock>,
    /** Starred lines that are too far away to be shown. */
    val mineNote: UiText?,
    /** "Position 3 min old". */
    val positionAge: UiText?,
    val nearby: List<StationBlock>,
    /** Nearby stations without a block of their own, with the reason. */
    val nearbyNotes: List<UiText>,
    val train: StationBlock?,
    /** Old train times, when no starred train stands at the top. */
    val trainAge: AgeNote?,
    /** True while nothing is starred but something could be. */
    val starHint: Boolean,
    val hasTimetable: Boolean,
    val hasUnreachable: Boolean,
    /** "Wiener Linien: as of 23:04:12 · ÖBB: as of 23:03:50". */
    val asOf: UiText?,
)

/**
 * What the departures screen shows, as a pure function of the known times, the position, the stars, the disruptions
 * and the clock. The operators' names of places stay as they are.
 */
object Departures {
    /** How many departures of a row run; cancelled ones in between are shown on top of these. */
    const val SHOWN = 3

    /** All cells of a row, so that a line that is cancelled all evening stays one row. */
    const val MAX_CELLS = 5

    /** Below this it says "now". */
    const val NOW_MS = 30_000L

    /** So long a departure stays after its time: the estimate is not better than that and the doors may still be open. */
    const val GONE_MS = 15_000L

    /** From an hour on the clock time says more than "312 min". */
    const val CLOCK_MIN = 60

    /** This close the user is there already. */
    const val THERE_M = 80

    /** No station is as wide as this: a line that leaves farther from its station is a mistake in the answer. */
    const val STRAY_M = 1_000

    /**
     * Metres of straight line that someone in a hurry makes in a minute, detours included. Only what is out of reach
     * even so is dimmed: a dimmed departure that could be caught is worse than the reverse.
     */
    const val HURRY_M = 100

    /** The walking time to a line is said when it differs from that of its station by this many minutes. */
    const val WAY_DIFFERS_MIN = 2

    /** From here on the age of the position is said. Android normally sends a new one every 30 seconds. */
    const val POSITION_OLD_MS = 120_000L

    /**
     * @param index the station list; null while it is being loaded. A star keeps only the station's own point, the list
     * also knows its platforms
     * @param here the user's position; null while it is not known
     * @param marks the disruptions of [marks]
     * @param messages the notices of [stopMessages]
     * @param health how old the disruption data is; null while that is not known
     */
    fun build(
        snapshot: TimesSnapshot,
        plan: StationPlan,
        index: StopIndex?,
        here: Here?,
        stars: List<Star>,
        marks: Map<Pair<Operator, String>, Mark>,
        messages: Map<Int, List<StopMessage>>,
        health: List<SourceHealth>?,
        now: Long,
        lang: Lang,
        zone: ZoneId = TimeFmt.VIENNA,
    ): DeparturesModel = Builder(snapshot, plan, index, here, stars, marks, messages, health, now, lang, zone).build()

    // ---------- single values ----------

    /** Whole minutes until [at], 0 for "now". Rounded down: better a minute early at the stop than one late. */
    fun minutes(at: Long, now: Long): Int = if (at - now < NOW_MS) 0 else ((at - now) / 60_000).toInt().coerceAtLeast(1)

    /**
     * Old times would make a countdown that pretends to know. The state is asked too: after the phone's clock was set
     * back an old answer looks young.
     */
    fun old(s: SourceTimes, now: Long): Boolean =
        s.state == TimesState.REFUSED || s.state == TimesState.STALE || s.answeredAt == null || now - s.answeredAt > TimesState.FRESH_MS

    /** Whether it can be caught on foot, perhaps in a hurry. [metres]: how far it is at least; null when unknown. */
    fun reachable(leftMs: Long, metres: Int?): Boolean = metres == null || metres <= THERE_M || leftMs * HURRY_M >= metres * 60_000L

    /** "Position 3 min old"; null while it is young. */
    fun positionAge(ageMs: Long): UiText? = if (ageMs < POSITION_OLD_MS) null else UiText.res(R.string.dep_position_age, (ageMs / 60_000).toInt())

    /** "120 m", "1,2 km" / "1.2 km". */
    fun distance(metres: Int, lang: Lang): UiText {
        val tens = (metres + 5) / 10 * 10
        if (tens < 1_000) return UiText.res(R.string.dep_metres, tens)
        val tenths = (metres + 50) / 100
        return UiText.res(R.string.dep_kilometres, "${tenths / 10}${if (lang == Lang.DE) "," else "."}${tenths % 10}")
    }

    /** "350 m · ~6 min walk". */
    fun way(metres: Int, lang: Lang): UiText = UiText.dots(distance(metres, lang), UiText.res(R.string.dep_walk, Walk.minutes(metres)))

    /** The departures of a row: up to [SHOWN] that run, and the cancelled ones among them. */
    fun next(departures: List<Departure>, now: Long): List<Departure> {
        val out = ArrayList<Departure>()
        var running = 0
        for (d in departures.filter { (it.at ?: Long.MIN_VALUE) > now - GONE_MS }.sortedBy { it.at }) {
            if (running == SHOWN || out.size == MAX_CELLS) break
            out += d
            if (!d.cancelled) running++
        }
        return out
    }

    /** The cells of a row. [old]: clock times instead of minutes. [metres]: how far it is at least; null dims nothing. */
    fun cells(departures: List<Departure>, old: Boolean, metres: Int?, now: Long, zone: ZoneId = TimeFmt.VIENNA): List<TimeCell> {
        var main = true
        return next(departures, now).map { d ->
            val at = (if (d.cancelled) d.planned else null) ?: checkNotNull(d.at)
            val clock = UiText.raw(TimeFmt.hm(at, zone))
            if (d.cancelled) {
                return@map TimeCell(
                    clock, UiText.res(R.string.dep_cancelled), TimeKind.CANCELLED, reachable = true, main = false,
                    spoken = UiText.res(R.string.dep_a11y_cancelled, clock),
                )
            }
            val minutes = minutes(at, now)
            val reachable = reachable(at - now, metres)
            val asClock = old || minutes >= CLOCK_MIN
            val kind = if (d.live != null) TimeKind.LIVE else TimeKind.TIMETABLE
            var spoken: UiText = when {
                asClock -> UiText.res(R.string.dep_a11y_at, clock)
                minutes == 0 -> UiText.res(R.string.dep_now)
                else -> UiText.Plural(R.plurals.dep_a11y_in, minutes)
            }
            if (kind == TimeKind.TIMETABLE) spoken = UiText.res(R.string.dep_a11y_timetable, spoken)
            if (!reachable) spoken = UiText.res(R.string.dep_a11y_too_late, spoken)
            TimeCell(
                value = when {
                    asClock -> clock
                    minutes == 0 -> UiText.res(R.string.dep_now)
                    else -> UiText.raw(minutes.toString())
                },
                unit = if (asClock || minutes == 0) null else UiText.res(R.string.dep_min),
                kind = kind,
                reachable = reachable,
                main = reachable && main,
                spoken = spoken,
            ).also { if (reachable) main = false }
        }
    }

    /**
     * The lines with a disruption right now, by operator and line name. The mark opens the worst incident; of two
     * equal ones the current disruption goes before the works. The board's status lists a name once for both operators
     * (the rows say whose incident it is) and leaves out long-running works, which count here with their own severity.
     * ÖBB names no lines in its messages, so trains never get a mark.
     */
    fun marks(board: BoardModel?): Map<Pair<Operator, String>, Mark> {
        board ?: return emptyMap()
        val out = HashMap<Pair<Operator, String>, Mark>()
        val rows = board.sections.filter { it.id == SectionId.NOW || it.id == SectionId.PLANNED }.flatMap { it.rows }
        for (status in board.lineStatus) for (operator in Operator.entries) {
            val worst = rows.filter { r -> r.operator == operator && r.incidentIds.any { it in status.incidentIds } }.maxByOrNull { it.severity } ?: continue
            // A row can stand for several lines and then carries the severity of the worst of them.
            out[operator to status.line.name] = Mark(minOf(worst.severity, status.worst), worst.incidentIds.first { it in status.incidentIds })
        }
        for (row in board.sections.filter { it.id == SectionId.LONG_RUNNING }.flatMap { it.rows }) {
            if (row.status != Status.ACTIVE) continue
            for (line in row.lines) {
                val known = out[row.operator to line.name]
                if (known == null || row.severity > known.severity) out[row.operator to line.name] = Mark(row.severity, row.incidentIds.first())
            }
        }
        return out
    }

    /**
     * Stops that are not served, moved or closed right now, by [Stop.diva]. Each number in [BoardRow.stops] is one
     * platform, so a notice often concerns only a part of a station.
     */
    fun stopMessages(board: BoardModel?, index: StopIndex?): Map<Int, List<StopMessage>> {
        if (board == null || index == null) return emptyMap()
        val out = LinkedHashMap<Int, MutableList<StopMessage>>()
        for (row in board.sections.flatMap { it.rows }) {
            if (row.kind != Kind.STOP || row.status != Status.ACTIVE) continue
            for ((diva, ids) in row.stops.distinct().groupBy { index.byStopId(it)?.diva }) {
                if (diva != null) out.getOrPut(diva) { ArrayList() } += StopMessage(row, ids.size)
            }
        }
        return out
    }

    /** What the screen says about old times; null while they are fresh or the first answer is under way. */
    fun age(operator: Operator, s: SourceTimes, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): AgeNote? {
        if (!old(s, now)) return null
        val name = Labels.operator(operator)
        val since = s.answeredAt?.let { TimeFmt.moment(it, now, lang, zone = zone) }
        val text = when {
            s.why == NO_STATION -> return AgeNote(UiText.res(R.string.dep_no_station, name), failing = false)
            s.why == NO_DATA && since != null -> UiText.res(R.string.dep_no_data_old, name, since)
            s.why == NO_DATA -> UiText.res(R.string.dep_no_data, name)
            s.state == TimesState.REFUSED && since != null -> UiText.res(R.string.dep_refused_old, name, since)
            s.state == TimesState.REFUSED -> UiText.res(R.string.dep_refused, name)
            s.state == TimesState.NO_ANSWER && since != null -> UiText.res(R.string.dep_no_answer_old, name, since)
            s.state == TimesState.NO_ANSWER -> UiText.res(R.string.dep_no_answer, name)
            since != null -> UiText.res(R.string.dep_old, name, since)
            else -> return null
        }
        val next = s.nextAt?.takeIf { it > now }?.let { UiText.res(R.string.dep_next, TimeFmt.moment(it, now, lang, seconds = true, zone = zone)) }
        return AgeNote(UiText.dots(text, next), failing = failing(s))
    }

    /**
     * One line when the disruption data of Wiener Linien is not current: "Disruption marks as of 22:40". Trains have
     * no marks, so ÖBB does not matter here.
     */
    fun marksAge(health: List<SourceHealth>?, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText? {
        val wl = (health ?: return null).firstOrNull { it.source == SourceId.WL }
        return when (wl?.let { SourceFreshness.of(it, now) }) {
            Freshness.FRESH -> null
            Freshness.PARTIAL -> UiText.res(R.string.dep_marks_partial, Labels.source(SourceId.WL))
            else -> wl?.lastOkAt?.takeIf { it > 0 }?.let { UiText.res(R.string.dep_marks_old, TimeFmt.moment(it, now, lang, zone = zone)) }
                ?: UiText.res(R.string.dep_marks_none)
        }
    }

    private fun failing(s: SourceTimes) = s.why != NO_DATA && (s.state == TimesState.REFUSED || s.state == TimesState.NO_ANSWER)

    /** [SourceTimes.why] when the operator did answer, but knows no train stop at this station. */
    const val NO_STATION = "no_station"

    /** [SourceTimes.why] when Wiener Linien did answer, but with its code for "no data in the database". */
    const val NO_DATA = "mc_322"

    /**
     * Pull to refresh at [since] never sends sooner than the limits allow: the sources that have not answered since
     * and have to wait, with the time of their next request.
     */
    fun waits(snapshot: TimesSnapshot, plan: StationPlan, since: Long, now: Long): List<Pair<SourceId, Long>> {
        val asked = listOfNotNull(
            (SourceId.WL to snapshot.wl).takeIf { plan.stops.isNotEmpty() },
            (SourceId.OEBB to snapshot.train).takeIf { plan.train != null },
        )
        return asked.mapNotNull { (id, s) -> s.nextAt?.takeIf { it > now && (s.answeredAt ?: 0) < since }?.let { id to it } }
    }

    // ---------- the whole screen ----------

    private class Builder(
        private val snapshot: TimesSnapshot,
        private val plan: StationPlan,
        private val index: StopIndex?,
        private val here: Here?,
        private val stars: List<Star>,
        private val marks: Map<Pair<Operator, String>, Mark>,
        private val messages: Map<Int, List<StopMessage>>,
        private val health: List<SourceHealth>?,
        private val now: Long,
        private val lang: Lang,
        private val zone: ZoneId,
    ) {
        private val starsAt = stars.groupBy { it.place }
        private val asked = plan.stops.map { it.diva }.toSet()

        /** Null while this station has not been answered for; that is not the same as "no departures". */
        private fun times(diva: Int): List<LineTimes>? = snapshot.stops[diva]

        /** Null until the first answer for this train station: one for another station says nothing about it. */
        private val trains: List<LineTimes>? = snapshot.trains.takeIf {
            plan.train != null && snapshot.trainStation?.name == plan.train.name && snapshot.train.answeredAt != null &&
                (it.isNotEmpty() || snapshot.train.state != TimesState.LOADING)
        }

        private fun source(operator: Operator): SourceTimes = if (operator == Operator.WL) snapshot.wl else snapshot.train

        /** One station and its directions with a departure still to come, in the order of the lines. */
        private inner class Place(val key: String, val name: String, val point: GeoPoint, val metres: Int?, val operator: Operator, val times: List<LineTimes>?) {
            val directions: List<Direction> = Directions.of(times.orEmpty())
                .filter { d -> next(d.times.departures, now).isNotEmpty() }
                .sortedWith(compareBy<Direction, LineRef>(Board.LINE_ORDER) { LineRef(null, it.line, it.type) }.thenBy { it.towards })

            val covering: Map<String, List<Star>> = Stars.covering(starsAt[key].orEmpty(), directions)

            /**
             * How far it is to where [d] leaves. A line can be much nearer or farther than its station; from several
             * platforms the nearest counts. Where the operator says nothing, or something far off, the station does.
             */
            fun metres(d: Direction): Int? = here?.let { h ->
                d.places.minOf { p -> if (p != null && Walk.metres(p, point) <= STRAY_M) Walk.metres(h.at, p) else metres ?: Int.MAX_VALUE }
            }
        }

        private fun place(s: Stop) = Place(s.diva.toString(), s.name, s.at, here?.let { s.metresFrom(it.at) }, Operator.WL, times(s.diva))

        private fun place(s: TrainStation) = Place("train:${s.name}", s.name, s.at, here?.let { Walk.metres(it.at, s.at) }, Operator.OEBB, trains)

        /** @param dim false at the searched station: people look up where they will change, not where they walk to now */
        private fun row(at: Place, d: Direction, star: Star, covering: List<Star>, dim: Boolean = true): LineRow {
            val metres = if (dim) at.metres(d) else null
            // How far it is at least: the position itself is only known to within its accuracy.
            val least = metres?.let { (it - (here?.accuracyM ?: 0f)).toInt().coerceAtLeast(0) }
            val way = metres?.takeIf { abs(Walk.minutes(it) - Walk.minutes(at.metres ?: it)) >= WAY_DIFFERS_MIN }?.let { UiText.res(R.string.dep_walk, Walk.minutes(it)) }
            val cells = cells(d.times.departures, old(source(d.operator), now), least, now, zone)
            return row(star, covering, d.line, d.type, d.towards, way, cells, note = null)
        }

        private fun row(star: Star, covering: List<Star>, line: String, type: String?, towards: String, way: UiText?, cells: List<TimeCell>, note: UiText?) = LineRow(
            key = "${star.place}|$line|${Directions.key(towards)}",
            line = LineRef(null, line, type),
            towards = towards,
            way = way,
            times = cells,
            note = note,
            mark = marks[star.operator to line],
            star = star,
            covering = covering,
            spoken = UiText.res(
                R.string.dep_a11y_row, line, UiText.Joined(listOfNotNull(UiText.raw(towards), way), ", "),
                note ?: UiText.Joined(cells.map { it.spoken }, "; "),
            ),
        )

        /** Why a station that was asked for shows no departures. */
        private fun nothing(answered: Boolean, operator: Operator): UiText {
            val s = source(operator)
            return UiText.res(
                when {
                    answered && !old(s, now) -> R.string.dep_none
                    answered || s.why == NO_STATION || s.why == NO_DATA -> R.string.dep_unknown
                    failing(s) -> R.string.dep_unanswered
                    else -> R.string.dep_loading
                },
            )
        }

        private fun notices(stop: Stop): List<StopNotice> = messages[stop.diva].orEmpty().map { m ->
            val text = UiText.dots(UiText.raw(m.row.title), Labels.expectedEnd(m.row.expectedEnd, m.row.displayUntil, now, lang, zone))
            // Not the whole station, unless every platform is concerned.
            val whole = stop.platforms.isNotEmpty() && m.platforms >= stop.platforms.size
            StopNotice(if (whole) text else UiText.Plural(R.plurals.dep_notice_part, m.platforms, listOf(m.platforms, text)), Mark(m.row.severity, m.row.incidentIds.first()))
        }

        /** A station with [rows] of its directions; all of them unless told otherwise. */
        private fun block(key: String, at: Place, star: (Direction) -> Star, dim: Boolean = true, only: List<Direction> = at.directions, notices: List<StopNotice> = emptyList(), hints: List<UiText> = emptyList()) =
            StationBlock(
                key = key,
                name = at.name,
                meta = at.metres?.let { way(it, lang) },
                rows = only.map { d -> at.covering[d.key].orEmpty().let { row(at, d, it.firstOrNull() ?: star(d), it, dim) } },
                note = if (at.directions.isEmpty()) nothing(at.times != null, at.operator) else null,
                notices = notices,
                hints = hints,
            )

        /**
         * The starred lines of one station: a row for every destination a star covers, the next one to leave first. A
         * star without any departure keeps one row that says why.
         */
        private fun mine(list: List<Star>, trainCard: Boolean): StationBlock {
            val first = list.first()
            val stop = stop(first)
            val at = if (stop != null) place(stop) else place(checkNotNull(first.trainStation))
            val isAsked = if (stop != null) stop.diva in asked else first.station == plan.train?.name
            val rows = list.sortedWith(compareBy<Star, LineRef>(Board.LINE_ORDER) { LineRef(null, it.line, it.type) }.thenBy { it.towards }).flatMap { star ->
                val own = at.directions.filter { at.covering[it.key]?.first()?.id == star.id }.sortedBy { d -> next(d.times.departures, now).first().at }
                when {
                    !isAsked -> listOf(empty(star, UiText.res(R.string.dep_not_asked)))
                    own.isNotEmpty() -> own.map { row(at, it, star, at.covering.getValue(it.key)) }
                    // Another star for the same direction already shows its departures.
                    Stars.match(star, at.directions).isNotEmpty() -> emptyList()
                    else -> listOf(empty(star, nothing(at.times != null, star.operator)))
                }
            }
            return StationBlock(
                key = "mine-${first.place}",
                name = at.name,
                meta = at.metres?.let { way(it, lang) },
                rows = rows,
                notices = stop?.let { notices(it) }.orEmpty(),
                hints = listOfNotNull(UiText.res(R.string.dep_trains_no_marks).takeIf { stop == null && !trainCard }),
            )
        }

        private fun empty(star: Star, note: UiText) = row(star, listOf(star), star.line, star.type, star.towards, null, emptyList(), note)

        /** The station of a star as the list has it; null for a train. */
        private fun stop(star: Star): Stop? = star.diva?.let { index?.byDiva(it) } ?: star.stop

        private fun metres(star: Star): Int? = here?.let { h -> stop(star)?.metresFrom(h.at) ?: Walk.metres(h.at, star.at) }

        /** The stations near the user, and why some of them have no card. */
        private fun nearby(): Pair<List<StationBlock>, List<UiText>> {
            val near = plan.stops.filter { it.diva in plan.nearby }.map { it to place(it) }.sortedBy { it.second.metres ?: 0 }
            // The same line and direction is shown only where it leaves nearest to the user.
            val nearest = HashMap<String, Pair<Place, Int>>()
            for ((_, at) in near) for (d in at.directions) {
                val metres = at.metres(d) ?: 0
                if (metres < (nearest[d.key]?.second ?: Int.MAX_VALUE)) nearest[d.key] = at to metres
            }
            val blocks = ArrayList<StationBlock>()
            val silent = ArrayList<String>()
            val repeated = ArrayList<String>()
            for ((s, at) in near) {
                if (s.diva == plan.picked?.diva) continue
                // A line that is starred here stays here too.
                val (own, elsewhere) = at.directions.partition { nearest.getValue(it.key).first === at || it.key in at.covering }
                val notices = notices(s)
                when {
                    at.times == null || own.isNotEmpty() || notices.isNotEmpty() ->
                        blocks += block("near-${s.diva}", at, { Stars.of(it, s) }, only = own, notices = notices, hints = listOfNotNull(elsewhere(own, elsewhere) { nearest.getValue(it.key).first.name }))
                    at.directions.isEmpty() -> silent += s.name
                    else -> repeated += s.name
                }
            }
            val notes = listOfNotNull(
                silent.takeIf { it.isNotEmpty() }?.let { UiText.res(if (old(snapshot.wl, now)) R.string.dep_unknown_at else R.string.dep_none_at, it.joinToString(", ")) },
                repeated.takeIf { it.isNotEmpty() }?.let { UiText.res(R.string.dep_same_lines, it.joinToString(", ")) },
                if (plan.more) UiText.Plural(R.plurals.dep_only_nearest, plan.nearby.size) else null,
            )
            return blocks to notes
        }

        /** "80A: see Vivariumstraße". With its destination when the other direction of the line is in this card. */
        private fun elsewhere(own: List<Direction>, left: List<Direction>, station: (Direction) -> String): UiText? {
            if (left.isEmpty()) return null
            val here = own.map { it.line }.toSet()
            val parts = left.groupBy(station).map { (name, list) ->
                UiText.res(R.string.dep_elsewhere, list.map { if (it.line in here) "${it.line} ${it.towards}" else it.line }.distinct().joinToString(", "), name)
            }
            return UiText.Joined(parts, " · ")
        }

        fun build(): DeparturesModel {
            val station = plan.train?.takeIf { plan.located }
            val (close, far) = starsAt.values.partition { it.first().place in plan.mine }
            val mine = close.map { mine(it, trainCard = station != null) to (metres(it.first()) ?: 0) }.sortedBy { it.second }.map { it.first }
            val picked = plan.picked?.let { s -> block("picked-${s.diva}", place(s), { Stars.of(it, s) }, dim = false, notices = notices(s)) }
            val (blocks, notes) = nearby()
            val train = station?.let { s ->
                val nearer = plan.nearerTrain?.let { UiText.res(R.string.dep_train_nearer, it.name) }
                block("train", place(s), { Stars.of(it, s) }, hints = listOfNotNull(nearer, UiText.res(R.string.dep_trains_no_marks)))
            }

            val wlAge = if (plan.stops.isEmpty()) null else age(Operator.WL, snapshot.wl, now, lang, zone)
            val oebbAge = if (plan.train == null) null else age(Operator.OEBB, snapshot.train, now, lang, zone)
            val trainOnTop = mine.any { b -> b.rows.any { it.star.operator == Operator.OEBB } }
            val rows = (listOfNotNull(picked, train) + mine + blocks).flatMap { it.rows }
            val cells = rows.flatMap { it.times }
            val farLines = far.sumOf { it.size }
            return DeparturesModel(
                picked = picked,
                ages = listOfNotNull(wlAge, oebbAge.takeIf { trainOnTop }),
                marksAge = if (plan.stops.isEmpty()) null else marksAge(health, now, lang, zone),
                mine = mine,
                mineNote = when {
                    farLines == 0 -> null
                    mine.isEmpty() -> UiText.res(R.string.dep_mine_far)
                    else -> UiText.Plural(R.plurals.dep_mine_more, farLines)
                },
                positionAge = here?.let { positionAge(it.ageMs) },
                nearby = blocks,
                nearbyNotes = notes,
                train = train,
                trainAge = oebbAge.takeIf { !trainOnTop && train != null },
                starHint = stars.isEmpty() && rows.isNotEmpty(),
                hasTimetable = cells.any { it.kind == TimeKind.TIMETABLE },
                hasUnreachable = cells.any { !it.reachable },
                asOf = asOf(),
            )
        }

        private fun asOf(): UiText? {
            val parts = listOfNotNull(
                (Operator.WL to snapshot.wl).takeIf { plan.stops.isNotEmpty() },
                (Operator.OEBB to snapshot.train).takeIf { plan.train != null },
            ).mapNotNull { (op, s) -> s.answeredAt?.let { UiText.res(R.string.dep_as_of, Labels.operator(op), TimeFmt.moment(it, now, lang, seconds = true, zone = zone)) } }
            return if (parts.isEmpty()) null else UiText.Joined(parts, " · ")
        }
    }
}
