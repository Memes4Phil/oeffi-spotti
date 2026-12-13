package io.github.memes4phil.oeffispotti.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.ui.ArtGradients
import io.github.memes4phil.oeffispotti.ui.LocalPalette
import io.github.memes4phil.oeffispotti.ui.Tabular
import io.github.memes4phil.oeffispotti.ui.model.BadgeColors
import io.github.memes4phil.oeffispotti.ui.model.Labels
import io.github.memes4phil.oeffispotti.ui.model.Lang
import io.github.memes4phil.oeffispotti.ui.model.LineStyle
import io.github.memes4phil.oeffispotti.ui.model.UiText

/** Resolves a [UiText] with the phone's resources (language follows the system or the app's language setting). */
@Composable
fun UiText.text(): String {
    val res = LocalContext.current.resources
    return resolve({ res.getString(it) }, { id, n -> res.getQuantityString(id, n) })
}

/** The language the resources resolve to: German strings for German, English for everything else. */
@Composable
fun rememberLang(): Lang = Lang.of(LocalConfiguration.current.locales[0]?.language)

private fun rgb(c: Int) = Color(0xFF000000.toInt() or c)

/** A line badge in the line's own colour. */
@Composable
fun LineBadge(line: LineRef, small: Boolean = false) {
    Badge(line.name, LineStyle.colors(line), small)
}

/** The operator chip ("ÖBB" in ÖBB red, "WL" in the tram style). */
@Composable
fun OperatorBadge(operator: Operator, small: Boolean = false) {
    val label = UiText.res(if (operator == Operator.OEBB) R.string.source_oebb_short else R.string.source_wl_short).text()
    Badge(label, LineStyle.operatorColors(operator), small)
}

@Composable
private fun Badge(label: String, colors: BadgeColors, small: Boolean) {
    val shape = RoundedCornerShape(if (small) 5.dp else 6.dp)
    var m = Modifier
        .defaultMinSize(minWidth = if (small) 24.dp else 30.dp)
        .clip(shape)
        .background(rgb(colors.background))
    colors.border?.let { m = m.border(if (small) 1.dp else 1.5.dp, rgb(it), shape) }
    Box(m.padding(horizontal = if (small) 5.dp else 7.dp, vertical = if (small) 1.dp else 2.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            color = rgb(colors.label),
            style = (if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge).merge(Tabular),
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** Line badges that wrap onto more lines when there are many. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LineBadges(lines: List<LineRef>, operator: Operator? = null, small: Boolean = false, modifier: Modifier = Modifier) {
    if (lines.isEmpty() && operator == null) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (line in lines) LineBadge(line, small)
        if (lines.isEmpty() && operator != null) OperatorBadge(operator, small)
    }
}

/**
 * The severity mark: shape and colour, never colour alone. Severe = octagon with a bar (does not run),
 * warning = triangle with a stroke, info = circle with a dot.
 */
@Composable
fun SeverityMark(severity: Severity, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val color = p.severity(severity)
    val inner = p.background
    val label = Labels.severity(severity).text()
    Canvas(modifier.size(size).semantics { contentDescription = label }) {
        val w = this.size.width
        when (severity) {
            Severity.SEVERE -> {
                val path = Path()
                val k = w * 0.2929f
                path.moveTo(k, 0f); path.lineTo(w - k, 0f); path.lineTo(w, k); path.lineTo(w, w - k)
                path.lineTo(w - k, w); path.lineTo(k, w); path.lineTo(0f, w - k); path.lineTo(0f, k); path.close()
                drawPath(path, color)
                drawRect(inner, Offset(w * 0.22f, w * 0.42f), Size(w * 0.56f, w * 0.16f))
            }
            Severity.WARNING -> {
                val path = Path()
                path.moveTo(w / 2, w * 0.04f); path.lineTo(w, w * 0.94f); path.lineTo(0f, w * 0.94f); path.close()
                drawPath(path, color)
                drawRect(inner, Offset(w * 0.44f, w * 0.36f), Size(w * 0.12f, w * 0.30f))
                drawRect(inner, Offset(w * 0.44f, w * 0.72f), Size(w * 0.12f, w * 0.11f))
            }
            Severity.INFO -> {
                drawCircle(color, w / 2)
                drawCircle(inner, w * 0.12f)
            }
        }
    }
}

/** A surface card of the screens. */
@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, onClickLabel: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    var m = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(p.surface)
        .border(1.dp, p.outlineSoft, shape)
    if (onClick != null) m = m.clickable(onClickLabel = onClickLabel, onClick = onClick)
    Column(m.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/**
 * A section header: title in spaced capitals, the count in a pill, a short rule in one of the art's gradients,
 * and a chevron when it folds.
 */
@Composable
fun SectionHeader(
    title: String,
    count: Int?,
    gradient: List<Color> = ArtGradients.red,
    expanded: Boolean? = null,
    onToggle: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val angle by animateFloatAsState(if (expanded == false) -90f else 0f, label = "chevron")
    val state = when (expanded) {
        true -> UiText.res(R.string.a11y_expanded).text()
        false -> UiText.res(R.string.a11y_collapsed).text()
        null -> null
    }
    var m = modifier.fillMaxWidth()
    if (onToggle != null) m = m.clip(RoundedCornerShape(10.dp)).clickable(onClick = onToggle)
    Column(
        m
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .semantics(mergeDescendants = true) {
                heading()
                if (state != null) stateDescription = state
            },
        verticalArrangement = Arrangement.Center,
    ) {
        // The row spans the full width: title and count stay together on the left, the chevron sits at the right edge,
        // in line with the cards below. Only the title block is weighted, so no share of the width is left unused.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title.uppercase(),
                    style = MaterialTheme.typography.labelLarge,
                    color = p.text,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (count != null) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(p.surfaceHigher)
                            .padding(horizontal = 8.dp, vertical = 1.dp),
                    ) {
                        Text(count.toString(), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = p.textMuted)
                    }
                }
            }
            if (expanded != null) {
                Spacer(Modifier.width(8.dp))
                Icon(AppIcons.ChevronDown, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(22.dp).rotate(angle))
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .width(40.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(ArtGradients.brush(gradient)),
        )
    }
}

/** A label and a value on one line, the value in tabular digits; wraps under the label when space is short. */
@Composable
fun KeyValue(label: String, value: String, valueColor: Color? = null, mono: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = p.textMuted, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.merge(if (mono) io.github.memes4phil.oeffispotti.ui.Mono else Tabular),
            color = valueColor ?: p.text,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** A small capsule tag ("berührt Wien", "Geplant"). */
@Composable
fun Tag(text: String, color: Color? = null) {
    val p = LocalPalette.current
    val c = color ?: p.textMuted
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, c.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 1.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
