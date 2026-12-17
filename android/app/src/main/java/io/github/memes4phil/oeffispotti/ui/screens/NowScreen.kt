package io.github.memes4phil.oeffispotti.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.BoardModel
import io.github.memes4phil.oeffispotti.core.display.BoardRow
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.core.display.SectionId
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.display.StationGroup
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.ui.ArtGradients
import io.github.memes4phil.oeffispotti.ui.LocalPalette
import io.github.memes4phil.oeffispotti.ui.Mono
import io.github.memes4phil.oeffispotti.ui.Tabular
import io.github.memes4phil.oeffispotti.ui.art.ArtCard
import io.github.memes4phil.oeffispotti.ui.art.ArtChoice
import io.github.memes4phil.oeffispotti.ui.art.ArtPicker
import io.github.memes4phil.oeffispotti.ui.art.ArtStyleSetting
import io.github.memes4phil.oeffispotti.ui.art.ArtSubject
import io.github.memes4phil.oeffispotti.ui.components.AppIcons
import io.github.memes4phil.oeffispotti.ui.components.LineBadge
import io.github.memes4phil.oeffispotti.ui.components.LineBadges
import io.github.memes4phil.oeffispotti.ui.components.OperatorBadge
import io.github.memes4phil.oeffispotti.ui.components.Panel
import io.github.memes4phil.oeffispotti.ui.components.SectionHeader
import io.github.memes4phil.oeffispotti.ui.components.SeverityMark
import io.github.memes4phil.oeffispotti.ui.components.Tag
import io.github.memes4phil.oeffispotti.ui.components.rememberLang
import io.github.memes4phil.oeffispotti.ui.components.text
import io.github.memes4phil.oeffispotti.ui.model.BoardNotice
import io.github.memes4phil.oeffispotti.ui.model.Freshness
import io.github.memes4phil.oeffispotti.ui.model.Labels
import io.github.memes4phil.oeffispotti.ui.model.RefreshWait
import io.github.memes4phil.oeffispotti.ui.model.SourceFreshness
import io.github.memes4phil.oeffispotti.ui.model.StopLabels
import io.github.memes4phil.oeffispotti.ui.model.TimeFmt
import io.github.memes4phil.oeffispotti.ui.model.UiText
import io.github.memes4phil.oeffispotti.ui.rememberStopLabels
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Section titles and their gradient rules, in the order of the brief. */
internal fun SectionId.title(): Int = when (this) {
    SectionId.NOW -> R.string.section_now
    SectionId.PLANNED -> R.string.section_planned
    SectionId.FACILITIES -> R.string.section_facilities
    SectionId.LONG_RUNNING -> R.string.section_long
}

internal fun SectionId.gradient(): List<Color> = when (this) {
    SectionId.NOW -> ArtGradients.red
    SectionId.PLANNED -> ArtGradients.amber
    SectionId.FACILITIES -> ArtGradients.cyan
    SectionId.LONG_RUNNING -> ArtGradients.steel
}

/** Lifts and long-running works are folded until opened. */
private fun SectionId.openByDefault(): Boolean = this == SectionId.NOW || this == SectionId.PLANNED

/** What the user opened or closed (sections, stations, folded rows), kept across tab switches and activity recreation. */
private val OpenSaver = mapSaver(
    save = { it.toMap() },
    restore = { saved -> mutableStateMapOf<String, Boolean>().apply { for ((key, value) in saved) put(key, value as Boolean) } },
)

/**
 * Aktuell / Now: header art, source health, the honest all-clear or no-data notice, the affected lines, and the
 * list of all current disruptions in four foldable groups. Pull to refresh asks [refresh], which waits for the
 * rate gates; when a gate is closed the screen says when the next request may go.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowScreen(
    reads: IncidentReads,
    now: Long,
    artStyle: ArtStyleSetting,
    contentPadding: PaddingValues,
    refresh: () -> Job,
    openIncident: (String) -> Unit,
    openHealth: () -> Unit,
) {
    val board by reads.board.collectAsStateWithLifecycle(initialValue = null)
    // Null until the first emission: "not loaded yet" must never read as "no data".
    val health by reads.health.collectAsStateWithLifecycle(initialValue = null)
    val p = LocalPalette.current
    val fresh = SourceFreshness.all(health.orEmpty(), now)

    var header by remember(artStyle) { mutableStateOf(ArtPicker.pick(ArtPicker.HEADER, artStyle, Random.Default)) }
    val allClearArt = remember(artStyle) { ArtChoice(ArtSubject.ALL_CLEAR, ArtPicker.style(artStyle, Random.Default)) }
    val open = rememberSaveable(saver = OpenSaver) { mutableStateMapOf<String, Boolean>() }
    val stopLabels = rememberStopLabels()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var waits by remember { mutableStateOf(emptyList<Pair<SourceId, Long>>()) }
    val pullState = rememberPullToRefreshState()
    val list = rememberLazyListState()
    val top = contentPadding.calculateTopPadding()

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            waits = RefreshWait.of(health.orEmpty(), System.currentTimeMillis())
            scope.launch {
                try {
                    refresh().join()
                } finally {
                    refreshing = false
                }
            }
        },
        state = pullState,
        modifier = Modifier.fillMaxSize(),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = refreshing,
                containerColor = p.surfaceHigher,
                color = p.accent,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
            )
        },
    ) {
        // Back on this tab the board takes a moment to load. Laying out the short list of that moment would throw away
        // the restored position, so a list that was scrolled is drawn only once it is whole.
        val scrolled = list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0
        if (scrolled && (board == null || health == null)) return@PullToRefreshBox
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 10.dp, bottom = contentPadding.calculateBottomPadding() + 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "top") { TopLine(SourceFreshness.asOf(health.orEmpty()), now) }
            item(key = "art") {
                ArtCard(header, onTap = { header = ArtPicker.pick(ArtPicker.HEADER, artStyle, Random.Default, avoid = header) })
            }
            item(key = "health") { HealthStrip(health, fresh, now, openHealth) }
            val pending = waits.filter { it.second > now }
            if (pending.isNotEmpty() || refreshing) {
                item(key = "wait") { RefreshNote(pending, refreshing, now) }
            }
            val b = board
            if (b == null || health == null) {
                item(key = "loading") {
                    Text(
                        UiText.res(R.string.board_loading).text(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.textMuted,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            } else {
                when (val notice = BoardNotice.of(b, fresh)) {
                    BoardNotice.AllClear -> item(key = "clear") { AllClear(allClearArt) }
                    is BoardNotice.NoCurrentData -> item(key = "nodata") { NoCurrentData(notice.sources) }
                    is BoardNotice.Stale -> item(key = "stale") { StaleBanner(notice.sources) }
                    BoardNotice.None -> Unit
                }
                if (b.lineStatus.isNotEmpty()) item(key = "lines") { AffectedLines(b, openIncident) }
                for (section in b.sections) {
                    val key = section.id.name
                    val expanded = open[key] ?: section.id.openByDefault()
                    item(key = "h-$key") {
                        SectionHeader(
                            title = UiText.res(section.id.title()).text(),
                            count = section.incidentCount,
                            gradient = section.id.gradient(),
                            expanded = expanded,
                            onToggle = { open[key] = !expanded },
                        )
                    }
                    if (!expanded) continue
                    if (section.id == SectionId.FACILITIES) {
                        items(section.stations, key = { "st-${it.operator}-${it.station}" }) { group ->
                            StationCard(group, reads, now, open, openIncident)
                        }
                    } else {
                        items(section.rows, key = { "row-${it.rowId}" }) { row -> IncidentRow(row, now, reads, stopLabels, open, openIncident) }
                    }
                    if (section.rows.isEmpty() && section.stations.isEmpty() && section.id != SectionId.NOW) {
                        item(key = "empty-$key") { EmptyLine() }
                    }
                }
                if (b.hiddenCount > 0) {
                    item(key = "hidden") {
                        Text(
                            UiText.Plural(R.plurals.board_hidden, b.hiddenCount).text(),
                            style = MaterialTheme.typography.bodySmall,
                            color = p.textFaint,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                    }
                }
            }
            item(key = "attribution") { Attribution() }
        }
    }
}

@Composable
private fun TopLine(asOf: Long?, now: Long) {
    val p = LocalPalette.current
    val lang = rememberLang()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(UiText.res(R.string.top_line).text().uppercase(), style = MaterialTheme.typography.labelLarge, color = p.textMuted, modifier = Modifier.weight(1f))
        if (asOf != null) {
            Text(
                UiText.res(R.string.board_as_of, TimeFmt.moment(asOf, now, lang, seconds = true)).text(),
                style = MaterialTheme.typography.labelMedium.merge(Mono),
                color = p.textFaint,
            )
        }
    }
}

/** The shape of a source's state: a filled dot only when fresh, a ring when old or partial, a square when failing. */
@Composable
internal fun FreshnessDot(f: Freshness, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Canvas(modifier.size(12.dp)) {
        val r = size.minDimension / 2
        when (f) {
            Freshness.FRESH -> {
                drawCircle(p.fresh.copy(alpha = 0.28f), r)
                drawCircle(p.fresh, r * 0.62f)
            }
            Freshness.STALE, Freshness.PARTIAL -> drawCircle(p.warn, r * 0.78f, style = Stroke(width = r * 0.42f))
            Freshness.REFUSED, Freshness.NO_ANSWER -> drawRect(p.bad, Offset(r * 0.2f, r * 0.2f), androidx.compose.ui.geometry.Size(r * 1.6f, r * 1.6f))
            Freshness.NO_DATA_YET -> drawCircle(p.textFaint, r * 0.78f, style = Stroke(width = r * 0.3f))
        }
    }
}

internal fun freshColor(f: Freshness, p: io.github.memes4phil.oeffispotti.ui.Palette): Color = when (f) {
    Freshness.FRESH -> p.textMuted
    Freshness.STALE, Freshness.PARTIAL -> p.warn
    Freshness.REFUSED, Freshness.NO_ANSWER -> p.bad
    Freshness.NO_DATA_YET -> p.textMuted
}

/** One compact line per source with its state and the time of the last good answer; opens the details. */
@Composable
private fun HealthStrip(health: List<SourceHealth>?, fresh: Map<SourceId, Freshness>, now: Long, openHealth: () -> Unit) {
    val p = LocalPalette.current
    val lang = rememberLang()
    Panel(onClick = openHealth, onClickLabel = UiText.res(R.string.health_tap_hint).text()) {
        for (id in SourceId.entries) {
            val f = fresh[id] ?: Freshness.NO_DATA_YET
            val h = health?.firstOrNull { it.source == id }
            Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (health != null) FreshnessDot(f) else Spacer(Modifier.size(12.dp))
                Spacer(Modifier.width(10.dp))
                Text(Labels.source(id).text(), style = MaterialTheme.typography.titleSmall, color = p.text)
                Spacer(Modifier.width(12.dp))
                Text(
                    if (health == null) "…" else SourceFreshness.line(f, h, now, lang).text(),
                    style = MaterialTheme.typography.bodySmall.merge(Tabular),
                    color = if (health == null) p.textFaint else freshColor(f, p),
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RefreshNote(waits: List<Pair<SourceId, Long>>, refreshing: Boolean, now: Long) {
    val p = LocalPalette.current
    val lang = rememberLang()
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (refreshing) {
            Text(UiText.res(R.string.refresh_running).text(), style = MaterialTheme.typography.bodySmall, color = p.textMuted)
        }
        for ((id, at) in waits) {
            Text(RefreshWait.label(id, at, now, lang).text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textMuted)
        }
    }
}

/** Shown only when every source is fresh and nothing unplanned is reported. */
@Composable
private fun AllClear(art: ArtChoice) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ArtCard(art)
        Text(UiText.res(R.string.board_all_clear).text(), style = MaterialTheme.typography.titleLarge, color = p.text, textAlign = TextAlign.Center)
        Text(
            UiText.res(R.string.board_all_clear_sub).text(),
            style = MaterialTheme.typography.bodyMedium,
            color = p.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

/** The NOW group is empty but not every source is fresh: say so, without the art. */
@Composable
private fun NoCurrentData(sources: List<SourceId>) {
    val p = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.surface)
            .border(1.dp, p.warn.copy(alpha = 0.6f), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FreshnessDot(Freshness.STALE)
            Spacer(Modifier.width(10.dp))
            Text(
                UiText.res(R.string.board_no_current_data, Labels.sources(sources)).text(),
                style = MaterialTheme.typography.titleMedium,
                color = p.text,
            )
        }
        Text(UiText.res(R.string.board_no_current_data_sub).text(), style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
    }
}

@Composable
private fun StaleBanner(sources: List<SourceId>) {
    val p = LocalPalette.current
    val shape = MaterialTheme.shapes.small
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.warn.copy(alpha = 0.12f))
            .border(1.dp, p.warn.copy(alpha = 0.5f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FreshnessDot(Freshness.STALE)
        Spacer(Modifier.width(10.dp))
        Text(
            UiText.res(R.string.board_stale_banner, Labels.sources(sources)).text(),
            style = MaterialTheme.typography.bodyMedium,
            color = p.text,
        )
    }
}

/** The status board: one chip per affected line, worst severity first by shape and colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AffectedLines(board: BoardModel, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val lines = board.lineStatus.sortedWith(compareBy(Board.LINE_ORDER) { it.line })
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            UiText.res(R.string.board_affected_lines).text().uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = p.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (status in lines) {
                val severity = Labels.severity(status.worst).text()
                Row(
                    Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(p.surface)
                        .border(1.dp, p.outlineSoft, RoundedCornerShape(9.dp))
                        .clickable { status.incidentIds.firstOrNull()?.let(openIncident) }
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "${status.line.name}, $severity" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineBadge(status.line)
                    Spacer(Modifier.width(6.dp))
                    SeverityMark(status.worst, size = 13.dp)
                }
            }
        }
    }
}

/**
 * One row of the board: line badges, the German headline from the source, since when and until when, the names
 * of the stops (their number while no name is known), the effect and the operator, and the severity mark. A row standing for several lines with the same notice
 * unfolds into its incidents.
 */
@Composable
private fun IncidentRow(row: BoardRow, now: Long, reads: IncidentReads, stopLabels: StopLabels, open: MutableMap<String, Boolean>, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val folded = row.incidentIds.size > 1
    val key = "fold-${row.rowId}"
    val unfolded = open[key] == true
    val shape = MaterialTheme.shapes.medium
    val accent = p.severity(row.severity)
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(p.surface)
            .border(1.dp, p.outlineSoft, shape)
            .clickable { if (folded) open[key] = !unfolded else openIncident(row.incidentIds.first()) }
            .animateContentSize(),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(accent))
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    when {
                        row.lines.isNotEmpty() -> LineBadges(row.lines)
                        row.operator == Operator.OEBB -> OperatorBadge(row.operator)
                        else -> Tag(Labels.kind(row.kind).text())
                    }
                }
                if (row.scope == Scope.TOUCHES) {
                    Tag(UiText.res(R.string.board_tag_touches).text(), p.accent2)
                    Spacer(Modifier.width(8.dp))
                }
                SeverityMark(row.severity, size = 17.dp)
            }
            Text(row.title, style = MaterialTheme.typography.titleSmall, color = p.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val stops = stopLabels.short(row.stops)
            val meta = listOfNotNull(
                Labels.since(row.since, row.status, now, lang),
                Labels.expectedEnd(row.expectedEnd, row.displayUntil, now, lang),
                if (stops == null && row.stopCount > 0) UiText.Plural(R.plurals.board_stops, row.stopCount) else null,
            )
            if (meta.isNotEmpty()) {
                Text(UiText.Joined(meta, " · ").text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textMuted)
            }
            if (stops != null) Text(stops, style = MaterialTheme.typography.bodySmall, color = p.text)
            Text(
                UiText.dots(Labels.effectRule(row.effectRule, row.effect), Labels.operator(row.operator)).text(),
                style = MaterialTheme.typography.bodySmall,
                color = p.textFaint,
            )
            if (folded) {
                Text(
                    UiText.res(if (unfolded) R.string.board_fold_hide else R.string.board_fold_show, row.incidentIds.size).text(),
                    style = MaterialTheme.typography.labelMedium,
                    color = p.accent2,
                )
                if (unfolded) {
                    for (id in row.incidentIds) FoldedIncident(id, reads, now, openIncident)
                }
            }
        }
    }
}

/** One incident inside an unfolded row, read on demand. */
@Composable
private fun FoldedIncident(id: String, reads: IncidentReads, now: Long, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val detail by remember(id) { reads.incident(id) }.collectAsStateWithLifecycle(initialValue = null)
    val incident = detail?.incident
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(p.surfaceHigh)
            .clickable { openIncident(id) }
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (incident == null) {
            Text("…", color = p.textFaint)
        } else {
            LineBadges(incident.lines, small = true)
            Spacer(Modifier.width(8.dp))
            Text(
                listOfNotNull(Labels.since(incident.times.statedStart, incident.status, now, lang)?.text(), incident.title).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.merge(Tabular),
                color = p.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SeverityMark(incident.severity, size = 13.dp)
        }
    }
}

/** The lifts and escalators of one station; unfolds into its devices with their location and reason. */
@Composable
private fun StationCard(group: StationGroup, reads: IncidentReads, now: Long, open: MutableMap<String, Boolean>, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val key = "station-${group.operator}-${group.station}"
    val unfolded = open[key] == true
    val lines = (group.lifts + group.escalators).flatMap { it.lines }.distinctBy { it.name }.sortedWith(Board.LINE_ORDER)
    val counts = listOfNotNull(
        group.lifts.size.takeIf { it > 0 }?.let { UiText.Plural(R.plurals.board_lifts, it) },
        group.escalators.size.takeIf { it > 0 }?.let { UiText.Plural(R.plurals.board_escalators, it) },
    )
    Panel(Modifier.animateContentSize(), onClick = { open[key] = !unfolded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (group.lifts.isNotEmpty()) AppIcons.Lift else AppIcons.Escalator,
                contentDescription = null,
                tint = p.textMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(group.station, style = MaterialTheme.typography.titleSmall, color = p.text, modifier = Modifier.weight(1f))
            if (lines.isNotEmpty()) LineBadges(lines, small = true) else OperatorBadge(group.operator, small = true)
        }
        Text(
            UiText.dots(UiText.Joined(counts, ", "), Labels.operator(group.operator)).text(),
            style = MaterialTheme.typography.bodySmall,
            color = p.textFaint,
        )
        if (unfolded) {
            for (row in group.lifts + group.escalators) DeviceLine(row, reads, now, openIncident)
        }
    }
}

@Composable
private fun DeviceLine(row: BoardRow, reads: IncidentReads, now: Long, openIncident: (String) -> Unit) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val id = row.incidentIds.first()
    val detail by remember(id) { reads.incident(id) }.collectAsStateWithLifecycle(initialValue = null)
    val incident = detail?.incident
    val location = incident?.parts?.firstOrNull { it.type == PartType.DEVICE }?.text?.body
    val reason = incident?.causeRaw?.get("reason")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNullSafe() }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(p.surfaceHigh)
            .clickable { openIncident(id) }
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (row.kind == Kind.ESCALATOR) AppIcons.Escalator else AppIcons.Lift, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                UiText.dots(Labels.kind(row.kind), Labels.expectedEnd(row.expectedEnd, row.displayUntil, now, lang)).text(),
                style = MaterialTheme.typography.labelMedium.merge(Tabular),
                color = p.textMuted,
            )
        }
        if (location != null) Text(location, style = MaterialTheme.typography.bodyMedium, color = p.text)
        if (reason != null) Text(reason, style = MaterialTheme.typography.bodySmall, color = p.textMuted)
    }
}

private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? = if (isString) content.ifBlank { null } else null

@Composable
private fun EmptyLine() {
    val p = LocalPalette.current
    Text(
        UiText.res(R.string.board_section_empty).text(),
        style = MaterialTheme.typography.bodyMedium,
        color = p.textFaint,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun Attribution() {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(UiText.res(R.string.ui_attribution_wl).text(), style = MaterialTheme.typography.bodySmall, color = p.textFaint, textAlign = TextAlign.Center)
        Text(UiText.res(R.string.ui_attribution_oebb).text(), style = MaterialTheme.typography.bodySmall, color = p.textFaint, textAlign = TextAlign.Center)
    }
}
