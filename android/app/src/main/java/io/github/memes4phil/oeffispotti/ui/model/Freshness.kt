package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.model.SourceId
import java.time.ZoneId

/** How a source reads on screen. Only [FRESH] may look fine. */
enum class Freshness {
    /** The last request got a good answer that lacks no line category, and it is not older than 150 s. */
    FRESH,

    /** The last good answer is older than 150 s. */
    STALE,

    /** The last answer was good but held back the categories that carry line disruptions. */
    PARTIAL,

    /** The source answered without usable data. */
    REFUSED,

    /** The last request got no answer. */
    NO_ANSWER,

    /** No request has been answered yet. */
    NO_DATA_YET,
}

/** The freshness of a source from its health and the clock, re-evaluated by the screen while it is open. */
object SourceFreshness {
    fun of(h: SourceHealth, now: Long, rules: Rules = Rules.V1): Freshness = when {
        Board.fresh(h, now, rules) -> Freshness.FRESH
        h.outcome == "REFUSED" -> Freshness.REFUSED
        h.outcome == "NO_ANSWER" -> Freshness.NO_ANSWER
        h.outcome == "NONE" || h.lastOkAt <= 0 -> Freshness.NO_DATA_YET
        h.outcome == "PARTIAL" && !h.down && now - h.lastOkAt <= rules.boardFreshMs -> Freshness.PARTIAL
        else -> Freshness.STALE
    }

    /** All sources, in the order of [SourceId]; a source missing from [health] has no data yet. */
    fun all(health: List<SourceHealth>, now: Long, rules: Rules = Rules.V1): Map<SourceId, Freshness> =
        SourceId.entries.associateWith { id -> health.firstOrNull { it.source == id }?.let { of(it, now, rules) } ?: Freshness.NO_DATA_YET }

    /**
     * The time the whole board stands for: the older of the last good answers. The board itself is built again after
     * every poll, also when nothing was sent, so its own time says nothing about the data. Null until every source
     * has answered once.
     */
    fun asOf(health: List<SourceHealth>): Long? =
        SourceId.entries.minOf { id -> health.firstOrNull { it.source == id }?.lastOkAt ?: 0 }.takeIf { it > 0 }

    /** The state word of a source: "aktuell", "keine aktuellen Daten", "abgelehnt (http_403)" and so on. */
    fun state(f: Freshness, h: SourceHealth?): UiText = when (f) {
        Freshness.FRESH -> UiText.res(R.string.health_fresh)
        Freshness.STALE -> UiText.res(R.string.health_stale)
        Freshness.PARTIAL -> UiText.res(R.string.health_partial, UiText.Joined(h?.partial.orEmpty().map { Labels.rawCategory(it) }, ", "))
        Freshness.REFUSED -> UiText.res(R.string.health_refused, h?.why?.ifEmpty { "?" } ?: "?")
        Freshness.NO_ANSWER -> UiText.res(R.string.health_no_answer)
        Freshness.NO_DATA_YET -> UiText.res(R.string.health_no_data_yet)
    }

    /**
     * The compact line of the health strip: state and the time of the last good answer, for example
     * "aktuell · 16:57:38" or "keine Antwort · zuletzt Daten 16:50:12".
     */
    fun line(f: Freshness, h: SourceHealth?, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText {
        val lastOk = h?.lastOkAt?.takeIf { it > 0 }
        val time = lastOk?.let { TimeFmt.moment(it, now, lang, seconds = true, zone = zone) }
        return when {
            f == Freshness.NO_DATA_YET -> state(f, h)
            f == Freshness.FRESH && time != null -> UiText.dots(state(f, h), UiText.raw(time))
            time != null -> UiText.dots(state(f, h), UiText.res(R.string.health_last_ok, time))
            else -> UiText.dots(state(f, h), UiText.res(R.string.health_never_ok))
        }
    }
}

/** What the start screen says above and instead of the list of disruptions. */
sealed interface BoardNotice {
    /** The NOW section is empty and every source is fresh: the only case for the all-clear art and text. */
    data object AllClear : BoardNotice

    /** The NOW section is empty but [sources] have no current data: nobody knows whether all is clear. */
    data class NoCurrentData(val sources: List<SourceId>) : BoardNotice

    /** There are disruptions, but [sources] have no current data: the list may be out of date. */
    data class Stale(val sources: List<SourceId>) : BoardNotice

    /** There are disruptions and every source is fresh. */
    data object None : BoardNotice

    companion object {
        /**
         * Honesty rule: "all clear" only when [BoardModel.allFresh] is true and the sources are still fresh by the
         * screen's own clock ([fresh]); otherwise the notice names the sources without current data.
         */
        fun of(board: BoardModel, fresh: Map<SourceId, Freshness>): BoardNotice {
            val notFresh = SourceId.entries.filter { fresh[it] != Freshness.FRESH }
            val allFresh = board.allFresh && notFresh.isEmpty()
            val nowEmpty = board.sections.firstOrNull { it.id == SectionId.NOW }?.rows.isNullOrEmpty()
            // The board can be older than the clock: when it was not fresh but the sources are now, name both.
            val named = notFresh.ifEmpty { SourceId.entries }
            return when {
                nowEmpty && allFresh -> AllClear
                nowEmpty -> NoCurrentData(named)
                !allFresh -> Stale(named)
                else -> None
            }
        }
    }
}

/** Pull to refresh never sends sooner than the rate gates allow; these are the sources that have to wait. */
object RefreshWait {
    /** Sources whose next allowed request lies after [now], with that time, in the order of [SourceId]. */
    fun of(health: List<SourceHealth>, now: Long): List<Pair<SourceId, Long>> =
        SourceId.entries.mapNotNull { id -> health.firstOrNull { it.source == id }?.takeIf { it.nextAllowedAt > now }?.let { id to it.nextAllowedAt } }

    /** "ÖBB: nächste Anfrage um 14:03:12". */
    fun label(source: SourceId, at: Long, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText =
        UiText.res(R.string.refresh_wait, Labels.source(source), TimeFmt.moment(at, now, lang, seconds = true, zone = zone))
}
