package io.github.memes4phil.oeffispotti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.FeedRow
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.ui.LocalPalette
import io.github.memes4phil.oeffispotti.ui.Palette
import io.github.memes4phil.oeffispotti.ui.Tabular
import io.github.memes4phil.oeffispotti.ui.components.LineBadges
import io.github.memes4phil.oeffispotti.ui.components.OperatorBadge
import io.github.memes4phil.oeffispotti.ui.components.SeverityMark
import io.github.memes4phil.oeffispotti.ui.components.rememberLang
import io.github.memes4phil.oeffispotti.ui.components.text
import io.github.memes4phil.oeffispotti.ui.model.FeedChip
import io.github.memes4phil.oeffispotti.ui.model.FeedItem
import io.github.memes4phil.oeffispotti.ui.model.FeedItems
import io.github.memes4phil.oeffispotti.ui.model.Labels
import io.github.memes4phil.oeffispotti.ui.model.UiText

/** Colour of the event chip; quiet rows use none. */
internal fun feedColor(type: FeedType, p: Palette): Color = when (type) {
    FeedType.NEW, FeedType.REOPENED -> p.accent
    FeedType.UPDATED, FeedType.STARTED -> p.warn
    FeedType.ENDED -> p.fresh
    FeedType.MISSED -> p.textMuted
    FeedType.BASELINE, FeedType.SOURCE_BACK -> p.accent2
    FeedType.SOURCE_DOWN -> p.bad
}

/**
 * Feed: what would have been notifications, newest first, with day separators and one header over what happened
 * while nobody looked. Filter chips: Alle / Störungen / Geplant / Aufzüge.
 */
@Composable
fun FeedScreen(reads: IncidentReads, now: Long, contentPadding: PaddingValues, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val lang = rememberLang()
    var chip by rememberSaveable { mutableStateOf(FeedChip.ALL) }
    val rows by remember(chip) { reads.feed(chip.filter) }.collectAsStateWithLifecycle(initialValue = null)
    val items = remember(rows, now / 60_000, lang) { rows?.let { FeedItems.build(it, now, lang) } }
    val listState = rememberLazyListState()
    // As on the Now screen: laying out the short list of the moment of loading would throw away the restored position.
    val scrolled = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
    if (scrolled && items == null) return
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(top = contentPadding.calculateTopPadding() + 10.dp, bottom = contentPadding.calculateBottomPadding() + 28.dp),
    ) {
        item(key = "title") {
            Text(
                UiText.res(R.string.nav_feed).text(),
                style = MaterialTheme.typography.headlineSmall,
                color = p.text,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).semantics { heading() },
            )
        }
        item(key = "chips") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (c in FeedChip.entries) {
                    FilterChip(
                        selected = chip == c,
                        onClick = { chip = c },
                        label = { Text(UiText.res(c.label).text()) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = p.surface,
                            labelColor = p.textMuted,
                            selectedContainerColor = p.accent.copy(alpha = 0.18f),
                            selectedLabelColor = p.text,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = chip == c,
                            borderColor = p.outline,
                            selectedBorderColor = p.accent.copy(alpha = 0.7f),
                        ),
                    )
                }
            }
        }
        val list = items
        when {
            list == null -> item(key = "loading") { Quiet(UiText.res(R.string.board_loading).text()) }
            list.isEmpty() -> item(key = "empty") { Quiet(UiText.res(R.string.feed_empty).text()) }
            else -> itemsIndexed(list, key = { index, it -> itemKey(index, it) }) { _, item ->
                when (item) {
                    is FeedItem.Day -> DayHeader(item.label.text())
                    is FeedItem.CatchUp -> CatchUpHeader(item.label.text())
                    is FeedItem.Entry -> FeedEntry(item.row, item.inCatchUp, now, openIncident)
                }
            }
        }
        // The source texts above come from Wiener Linien and ÖBB: both are named, as on the other screens.
        item(key = "attribution") { Attribution() }
    }
}

/** Entries are keyed by their first event id; headers by position too, so that an out-of-order day never repeats a key. */
private fun itemKey(index: Int, item: FeedItem): String = when (item) {
    is FeedItem.Day -> "d-${item.date}-$index"
    is FeedItem.CatchUp -> "c-${item.to}-${item.from}-$index"
    is FeedItem.Entry -> "e-${item.row.eventIds.first()}"
}

@Composable
private fun Quiet(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
}

@Composable
private fun DayHeader(label: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelLarge, color = p.textMuted)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f).height(1.dp).background(p.outlineSoft))
    }
}

@Composable
private fun CatchUpHeader(label: String) {
    val p = LocalPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(p.accent2.copy(alpha = 0.10f))
            .border(1.dp, p.accent2.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { heading() },
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium.merge(Tabular), color = p.text)
    }
}

/**
 * One feed row: time, event chip, line badges, headline, and a second line for what changed or when it ended.
 * A thin rail with a node on the left joins the rows into a timeline. Lift entries are quiet: smaller, no accent.
 */
@Composable
private fun FeedEntry(row: FeedRow, inCatchUp: Boolean, now: Long, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val quiet = FeedItems.quiet(row)
    val color = if (quiet) p.textFaint else feedColor(row.type, p)
    val id = row.incidentId
    var m = Modifier.fillMaxWidth()
    if (id != null) m = m.clickable { openIncident(id) }
    Row(m.height(IntrinsicSize.Min).heightIn(min = 48.dp).padding(start = 16.dp, end = 16.dp)) {
        // The normal face with tabular digits, as in the detail timeline: aligned times without the monospace colon.
        Text(
            FeedItems.time(row) ?: "",
            style = (if (quiet) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium).merge(Tabular),
            color = p.textFaint,
            modifier = Modifier.widthIn(min = 46.dp).padding(top = 10.dp),
        )
        // The rail and its node.
        Box(Modifier.width(22.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(p.outlineSoft))
            Box(
                Modifier
                    .padding(top = 15.dp)
                    .size(if (quiet) 7.dp else 9.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
        Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 12.dp, start = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeChip(row.type, color, quiet)
                if (row.lines.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    LineBadges(row.lines.map { LineRef(null, it, null) }, small = true, modifier = Modifier.weight(1f, fill = false))
                } else if (row.operator == Operator.OEBB) {
                    // An ÖBB message names no line here: the badge says whose message it is.
                    Spacer(Modifier.width(8.dp))
                    OperatorBadge(Operator.OEBB, small = true)
                }
                Spacer(Modifier.weight(1f))
                val severity = row.severity
                if (severity != null && !quiet) SeverityMark(severity, size = 14.dp)
            }
            Text(
                FeedItems.headline(row).text(),
                style = if (quiet) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                color = if (quiet) p.textMuted else p.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            FeedItems.detail(row, now, lang)?.let {
                Text(it.text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textMuted)
            }
            if (!quiet && row.type == FeedType.ENDED && row.evidence != null) {
                Text(Labels.evidence(row.evidence).text(), style = MaterialTheme.typography.bodySmall, color = p.textFaint)
            }
        }
    }
}

@Composable
private fun TypeChip(type: FeedType, color: Color, quiet: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (quiet) Color.Transparent else color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = if (quiet) 0.45f else 0.6f), shape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        Text(Labels.feedType(type).text(), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}
