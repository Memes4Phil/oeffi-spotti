package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.FeedFilter
import io.github.memes4phil.oeffispotti.core.display.FeedRow
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.SourceId
import java.time.LocalDate
import java.time.ZoneId

/** The filter chips of the feed, in screen order, and the stored filter each one asks for. */
enum class FeedChip(val filter: FeedFilter, val label: Int) {
    ALL(FeedFilter.ALL, R.string.feed_filter_all),
    DISRUPTIONS(FeedFilter.DISRUPTIONS, R.string.feed_filter_disruptions),
    PLANNED(FeedFilter.PLANNED, R.string.feed_filter_planned),
    LIFTS(FeedFilter.FACILITIES, R.string.feed_filter_lifts),
}

/** One line of the feed screen. */
sealed interface FeedItem {
    /** A day separator. */
    data class Day(val date: LocalDate, val label: UiText) : FeedItem

    /** The header over the catch-up entries of one poll: what happened while nobody looked. */
    data class CatchUp(val from: Long, val to: Long, val label: UiText) : FeedItem

    data class Entry(val row: FeedRow, val inCatchUp: Boolean) : FeedItem
}

/** The feed rows as the screen shows them: day separators, catch-up headers, and the words of each row. */
object FeedItems {
    /** [rows] newest first, as the store gives them. */
    fun build(rows: List<FeedRow>, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): List<FeedItem> {
        val out = ArrayList<FeedItem>()
        var day: LocalDate? = null
        var i = 0
        while (i < rows.size) {
            val row = rows[i]
            val d = TimeFmt.day(row.at, zone)
            if (d != day) {
                out += FeedItem.Day(d, Labels.dayHeader(row.at, now, lang, zone))
                day = d
            }
            if (row.catchUp) {
                // The catch-up rows of one poll share its time; they sit under one header.
                var j = i
                while (j < rows.size && rows[j].catchUp && rows[j].at == row.at) j++
                val group = rows.subList(i, j)
                val from = group.minOf { it.seenBetween?.first ?: it.endedBetween?.first ?: it.at }
                out += FeedItem.CatchUp(from, row.at, Labels.catchUpHeader(from, row.at, now, lang, zone))
                for (g in group) out += FeedItem.Entry(g, inCatchUp = true)
                i = j
            } else {
                out += FeedItem.Entry(row, inCatchUp = false)
                i++
            }
        }
        return out
    }

    /** Lift and escalator entries are quiet: smaller, no accent colour. Folded rows are always lifts and escalators. */
    fun quiet(row: FeedRow): Boolean = row.count > 1 || row.kind == Kind.LIFT || row.kind == Kind.ESCALATOR

    /** The time column; null for catch-up rows, whose exact time is unknown. */
    fun time(row: FeedRow, zone: ZoneId = TimeFmt.VIENNA): String? = if (row.catchUp) null else TimeFmt.hm(row.at, zone)

    /**
     * The main line: the source's own title, or what a folded or system row stands for. Wiener Linien titles a lift or
     * escalator with its station only, so the row says what is out of service there.
     */
    fun headline(row: FeedRow): UiText {
        row.title?.let {
            return when {
                row.source == SourceId.WL && row.kind == Kind.LIFT -> UiText.res(R.string.feed_text_lift, it)
                row.source == SourceId.WL && row.kind == Kind.ESCALATOR -> UiText.res(R.string.feed_text_escalator, it)
                else -> UiText.raw(it)
            }
        }
        if (row.count > 1) {
            return when (row.kind) {
                Kind.LIFT -> UiText.Plural(R.plurals.feed_folded_lifts, row.count)
                Kind.ESCALATOR -> UiText.Plural(R.plurals.feed_folded_escalators, row.count)
                else -> UiText.Plural(R.plurals.feed_folded_devices, row.count)
            }
        }
        return when (row.type) {
            FeedType.BASELINE -> UiText.res(R.string.feed_text_baseline, Labels.source(row.source))
            FeedType.SOURCE_DOWN -> UiText.res(R.string.feed_text_source_down, Labels.source(row.source))
            FeedType.SOURCE_BACK -> UiText.res(R.string.feed_text_source_back, Labels.source(row.source))
            else -> UiText.res(R.string.feed_text_untitled)
        }
    }

    /** The second line: what changed, when it ended, or between which polls it appeared. */
    fun detail(row: FeedRow, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText? = when {
        row.type == FeedType.UPDATED && row.facets.isNotEmpty() -> Labels.changed(row.facets)
        row.type == FeedType.ENDED && row.endedBetween != null -> Labels.endedBetween(row.endedBetween, now, lang, zone)
        row.seenBetween != null -> Labels.between(row.seenBetween, now, lang, zone)
        row.type == FeedType.MISSED -> UiText.res(R.string.feed_text_missed)
        row.catchUp -> UiText.res(R.string.label_time_unknown)
        else -> null
    }
}
