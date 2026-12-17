package io.github.memes4phil.oeffispotti.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.IncidentDetail
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.Incident
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.ui.LocalPalette
import io.github.memes4phil.oeffispotti.ui.Mono
import io.github.memes4phil.oeffispotti.ui.Tabular
import io.github.memes4phil.oeffispotti.ui.art.ArtCard
import io.github.memes4phil.oeffispotti.ui.art.ArtChoice
import io.github.memes4phil.oeffispotti.ui.art.ArtPicker
import io.github.memes4phil.oeffispotti.ui.art.ArtStyle
import io.github.memes4phil.oeffispotti.ui.art.ArtStyleSetting
import io.github.memes4phil.oeffispotti.ui.components.AppIcons
import io.github.memes4phil.oeffispotti.ui.components.KeyValue
import io.github.memes4phil.oeffispotti.ui.components.LineBadges
import io.github.memes4phil.oeffispotti.ui.components.OperatorBadge
import io.github.memes4phil.oeffispotti.ui.components.Panel
import io.github.memes4phil.oeffispotti.ui.components.SectionHeader
import io.github.memes4phil.oeffispotti.ui.components.SeverityMark
import io.github.memes4phil.oeffispotti.ui.components.Tag
import io.github.memes4phil.oeffispotti.ui.components.rememberLang
import io.github.memes4phil.oeffispotti.ui.components.text
import io.github.memes4phil.oeffispotti.ui.ArtGradients
import io.github.memes4phil.oeffispotti.ui.model.DetailModel
import io.github.memes4phil.oeffispotti.ui.model.Labels
import io.github.memes4phil.oeffispotti.ui.model.LineStyle
import io.github.memes4phil.oeffispotti.ui.model.TimeFmt
import io.github.memes4phil.oeffispotti.ui.model.UiText
import io.github.memes4phil.oeffispotti.ui.rememberStopLabels
import kotlin.random.Random
import kotlinx.coroutines.flow.map

/** Wraps a loaded value, so that "still loading" (null wrapper) and "not stored" (null value) differ. */
private class Loaded<T>(val value: T)

/**
 * Incident detail: the fitting vehicle, status and severity, lines and stops, the full original German text, the
 * expected end, the timeline, the four timestamps with their lags, the raw sources, and the attribution.
 */
@Composable
fun DetailScreen(
    id: String,
    reads: IncidentReads,
    now: Long,
    artStyle: ArtStyleSetting,
    alertsOn: Boolean,
    contentPadding: PaddingValues,
    back: () -> Unit,
) {
    val p = LocalPalette.current
    val loaded by remember(id) { reads.incident(id).map { Loaded(it) } }.collectAsStateWithLifecycle(initialValue = null)
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(top = contentPadding.calculateTopPadding()).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = back) {
                Icon(AppIcons.Back, contentDescription = UiText.res(R.string.action_back).text(), tint = p.text)
            }
            Text(UiText.res(R.string.detail_title).text(), style = MaterialTheme.typography.titleMedium, color = p.text)
        }
        val state = loaded
        val value = state?.value
        when {
            state == null -> Text(UiText.res(R.string.board_loading).text(), color = p.textMuted, modifier = Modifier.padding(20.dp))
            value == null -> Text(UiText.res(R.string.detail_not_found).text(), color = p.textMuted, modifier = Modifier.padding(20.dp))
            else -> DetailBody(value, now, artStyle, alertsOn, contentPadding)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailBody(detail: IncidentDetail, now: Long, artStyle: ArtStyleSetting, alertsOn: Boolean, contentPadding: PaddingValues) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val i = detail.incident
    val subject = LineStyle.vehicle(i.operator, i.kind, i.lines)
    var art by remember(i.id, artStyle) { mutableStateOf(ArtChoice(subject, ArtPicker.style(artStyle, Random.Default))) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = contentPadding.calculateBottomPadding() + 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "art") {
            ArtCard(art, incidentLines = i.lines, onTap = { art = ArtChoice(subject, if (art.style == ArtStyle.BLOCKS) ArtStyle.LINES else ArtStyle.BLOCKS) })
        }
        item(key = "head") { Head(i, now) }
        item(key = "text") { OriginalText(i) }
        item(key = "facts") { Facts(detail, now) }
        item(key = "timeline-h") { SectionHeader(UiText.res(R.string.detail_timeline).text(), null, ArtGradients.cyan) }
        item(key = "timeline") { Timeline(detail, now) }
        item(key = "timing-h") { SectionHeader(UiText.res(R.string.detail_timing).text(), null, ArtGradients.amber) }
        item(key = "timing") { Timing(i, alertsOn, now) }
        item(key = "sources-h") { SectionHeader(UiText.res(R.string.detail_sources).text(), null, ArtGradients.steel) }
        item(key = "sources") { Sources(i) }
        item(key = "attr") {
            Text(
                UiText.res(if (i.operator == Operator.WL) R.string.ui_attribution_wl else R.string.ui_attribution_oebb).text(),
                style = MaterialTheme.typography.bodySmall,
                color = p.textFaint,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Head(i: Incident, now: Long) {
    val p = LocalPalette.current
    val lang = rememberLang()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (i.lines.isNotEmpty()) LineBadges(i.lines) else OperatorBadge(i.operator)
            }
        }
        Text(i.title, style = MaterialTheme.typography.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SeverityMark(i.severity, size = 16.dp)
                Spacer(Modifier.width(6.dp))
                Text(Labels.severity(i.severity).text(), style = MaterialTheme.typography.labelLarge, color = p.severity(i.severity))
            }
            Tag(Labels.status(i.status).text(), if (i.status == Status.RESOLVED) p.fresh else p.text)
            Tag(Labels.category(i.category).text())
            if (i.scope == Scope.TOUCHES) Tag(UiText.res(R.string.board_tag_touches).text(), p.accent2)
        }
        Text(
            UiText.dots(Labels.effectRule(i.effectRule, i.effect), Labels.operator(i.operator)).text(),
            style = MaterialTheme.typography.bodyMedium,
            color = p.textMuted,
        )
    }
}

/** The source's own words, unmodified, in German. */
@Composable
private fun OriginalText(i: Incident) {
    val p = LocalPalette.current
    val location = DetailModel.deviceLocation(i)
    val reason = DetailModel.deviceReason(i)
    Panel {
        Text(UiText.res(R.string.detail_text).text().uppercase(), style = MaterialTheme.typography.labelMedium, color = p.textMuted)
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(ArtGradients.brush(ArtGradients.red)))
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (i.kind == Kind.LIFT || i.kind == Kind.ESCALATOR) {
                    i.text.title?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = p.text) }
                    location?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = p.text) }
                    reason?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = p.textMuted) }
                } else {
                    i.text.title?.takeIf { it != i.title || i.text.body == null }?.let {
                        Text(it, style = MaterialTheme.typography.titleSmall, color = p.text)
                    }
                    i.text.body?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = p.text) }
                }
            }
        }
        Text(UiText.res(R.string.detail_text_note).text(), style = MaterialTheme.typography.bodySmall, color = p.textFaint)
    }
}

@Composable
private fun Facts(detail: IncidentDetail, now: Long) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val i = detail.incident
    val stopLabels = rememberStopLabels()
    Panel {
        val end = i.end
        if (end != null) {
            KeyValue(
                UiText.res(R.string.detail_ended).text(),
                UiText.dots(
                    UiText.raw(TimeFmt.moment(end.confirmedAt, now, lang)),
                    Labels.evidence(end.evidence),
                ).text(),
                valueColor = p.fresh,
            )
            end.statedEnd?.let { KeyValue(UiText.res(R.string.detail_stated_end).text(), TimeFmt.moment(it, now, lang)) }
        }
        KeyValue(UiText.res(R.string.detail_expected_end).text(), Labels.expectedEndOrUnknown(i.expectedEnd, i.displayUntil, now, lang).text())
        if (i.cause != Cause.UNKNOWN_CAUSE) KeyValue(UiText.res(R.string.detail_cause).text(), Labels.cause(i.cause).text())
        if (i.stops.isNotEmpty()) {
            val names = stopLabels.all(i.stops).joinToString("\n")
            KeyValue(UiText.res(R.string.detail_affected).text(), names.ifEmpty { UiText.Plural(R.plurals.board_stops, i.stops.size).text() })
        }
        if (i.stations.isNotEmpty()) {
            val names = i.stations.map { s -> (detail.stationNames[s.extId] ?: s.extId) + if (s.inVienna) "" else " *" }
            KeyValue(UiText.res(R.string.detail_stations).text(), names.joinToString("\n"))
            if (i.stations.any { !it.inVienna }) {
                Text(UiText.res(R.string.detail_stations_note).text(), style = MaterialTheme.typography.bodySmall, color = p.textFaint)
            }
        }
    }
}

@Composable
private fun Timeline(detail: IncidentDetail, now: Long) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val lines = remember(detail, now / 60_000, lang) { DetailModel.timeline(detail, now, lang) }
    Column {
        lines.forEachIndexed { index, line ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                // The normal face with tabular digits: the times line up without the wide colon of the monospace face.
                Text(
                    TimeFmt.moment(line.at, now, lang),
                    style = MaterialTheme.typography.bodySmall.merge(Tabular),
                    color = p.textFaint,
                    modifier = Modifier.width(92.dp).padding(top = 2.dp),
                )
                Box(Modifier.width(18.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    if (index < lines.lastIndex) Box(Modifier.padding(top = 8.dp).width(1.dp).fillMaxHeight().background(p.outline))
                    Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(p.accent2))
                }
                Column(Modifier.weight(1f).padding(start = 6.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(line.title.text(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = p.text)
                    line.note?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textMuted) }
                    line.text?.let { t ->
                        val words = listOfNotNull(t.title, t.body).joinToString("\n")
                        if (words.isNotBlank()) Text(words, style = MaterialTheme.typography.bodySmall, color = p.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun Timing(i: Incident, alertsOn: Boolean, now: Long) {
    val p = LocalPalette.current
    val lang = rememberLang()
    Panel {
        for (line in DetailModel.timing(i, alertsOn, now, lang)) {
            KeyValue(line.label.text(), line.value ?: "–")
            line.note?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textFaint) }
        }
    }
}

@Composable
private fun Sources(i: Incident) {
    val p = LocalPalette.current
    Panel {
        KeyValue(UiText.res(R.string.detail_operator).text(), Labels.operator(i.operator).text())
        for (s in DetailModel.sources(i)) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.rawId, style = MaterialTheme.typography.bodyMedium.merge(Mono), color = if (s.present) p.text else p.textFaint, modifier = Modifier.weight(1f))
                    Text(s.role, style = MaterialTheme.typography.labelSmall.merge(Mono), color = p.textFaint)
                }
                val notes = listOfNotNull(
                    if (s.copies > 1) UiText.Plural(R.plurals.detail_copies, s.copies) else null,
                    if (!s.present) UiText.res(R.string.detail_not_listed) else null,
                )
                if (notes.isNotEmpty()) Text(UiText.Joined(notes, " · ").text(), style = MaterialTheme.typography.bodySmall, color = p.textFaint)
            }
        }
    }
}
