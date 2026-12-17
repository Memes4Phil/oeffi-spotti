package io.github.memes4phil.oeffispotti.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.Stop
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.place.Access
import io.github.memes4phil.oeffispotti.departures.place.Finder
import io.github.memes4phil.oeffispotti.departures.place.Refusal
import io.github.memes4phil.oeffispotti.departures.place.Where
import io.github.memes4phil.oeffispotti.departures.stops.metresFrom
import io.github.memes4phil.oeffispotti.ui.ArtGradients
import io.github.memes4phil.oeffispotti.ui.DeparturesSources
import io.github.memes4phil.oeffispotti.ui.DeparturesState
import io.github.memes4phil.oeffispotti.ui.LocalPalette
import io.github.memes4phil.oeffispotti.ui.Tabular
import io.github.memes4phil.oeffispotti.ui.components.AppIcons
import io.github.memes4phil.oeffispotti.ui.components.LineBadge
import io.github.memes4phil.oeffispotti.ui.components.Panel
import io.github.memes4phil.oeffispotti.ui.components.SectionHeader
import io.github.memes4phil.oeffispotti.ui.components.SeverityMark
import io.github.memes4phil.oeffispotti.ui.components.rememberLang
import io.github.memes4phil.oeffispotti.ui.components.text
import io.github.memes4phil.oeffispotti.ui.follow
import io.github.memes4phil.oeffispotti.ui.model.AgeNote
import io.github.memes4phil.oeffispotti.ui.model.Departures
import io.github.memes4phil.oeffispotti.ui.model.DeparturesModel
import io.github.memes4phil.oeffispotti.ui.model.Freshness
import io.github.memes4phil.oeffispotti.ui.model.Here
import io.github.memes4phil.oeffispotti.ui.model.LineRow
import io.github.memes4phil.oeffispotti.ui.model.PlaceAction
import io.github.memes4phil.oeffispotti.ui.model.PlaceNotice
import io.github.memes4phil.oeffispotti.ui.model.RefreshWait
import io.github.memes4phil.oeffispotti.ui.model.Star
import io.github.memes4phil.oeffispotti.ui.model.StationBlock
import io.github.memes4phil.oeffispotti.ui.model.StationPlan
import io.github.memes4phil.oeffispotti.ui.model.StopNotice
import io.github.memes4phil.oeffispotti.ui.model.TimeCell
import io.github.memes4phil.oeffispotti.ui.model.TimeKind
import io.github.memes4phil.oeffispotti.ui.model.UiText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long the pull-to-refresh sign turns when no answer comes; the line below the title then says why. */
private const val PULL_SIGN_MS = 1_500L

/**
 * Abfahrten / Departures, the start screen: the starred lines, the stations near the user with every line and
 * direction, the nearest train station, and a search by name. What is shown is decided in [Departures],
 * [StationPlan] and [PlaceNotice].
 *
 * @param visible false while another tab or an opened incident covers the screen: nothing is asked then and the
 * position is not read
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeparturesScreen(
    reads: IncidentReads,
    sources: DeparturesSources,
    state: DeparturesState,
    now: Long,
    visible: Boolean,
    contentPadding: PaddingValues,
    openIncident: (String) -> Unit,
) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val index by produceState<StopIndex?>(null) { value = sources.index() }
    val stars by sources.stars.stars.collectAsStateWithLifecycle()
    val snapshot by sources.times.times.collectAsStateWithLifecycle()
    val board by reads.board.collectAsStateWithLifecycle(initialValue = null)
    val health by reads.health.collectAsStateWithLifecycle(initialValue = null)
    val list = rememberLazyListState()
    // Not saved: whoever opens the app again wants departures, not an old search.
    var query by remember { mutableStateOf<String?>(null) }

    val known = state.where as? Where.Known
    val at = known?.at
    val picked = state.picked?.let { index?.byDiva(it) }
    // Made while composing, so that no frame shows a new position with the stations of the old one.
    val plan = remember(index, at, stars, picked) { StationPlan.next(state.plan, index, at, stars, picked) }
    SideEffect { state.plan = plan }
    WhileVisible(sources, state, visible)
    // The search field is the first item, so whatever opens it or changes its text also goes to the top.
    val search: (String?) -> Unit = {
        query = it
        list.requestScrollToItem(0)
    }
    val act = rememberPlaceActions(sources, state, search = { search("") })

    val marks = remember(board) { Departures.marks(board) }
    val messages = remember(board, index) { Departures.stopMessages(board, index) }
    val model = remember(snapshot, plan, index, known, stars, marks, messages, health, now, lang) {
        val here = known?.let { Here(it.at, it.accuracyM, SystemClock.elapsedRealtime() - it.readAt) }
        Departures.build(snapshot, plan, index, here, stars, marks, messages, health, now, lang)
    }
    val notice = PlaceNotice.of(state.where, state.refusal, state.explain, nearby = if (plan.complete) plan.nearby.size else null)

    BackHandler(enabled = visible && query != null) { query = null }

    var pulledAt by remember { mutableLongStateOf(0L) }
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(pulling) {
        if (!pulling) return@LaunchedEffect
        withTimeoutOrNull(PULL_SIGN_MS) { sources.times.times.first { (it.wl.answeredAt ?: 0) >= pulledAt } }
        pulling = false
    }
    val pullState = rememberPullToRefreshState()
    val top = contentPadding.calculateTopPadding()
    PullToRefreshBox(
        isRefreshing = pulling,
        onRefresh = {
            pulledAt = System.currentTimeMillis()
            pulling = true
            sources.times.refresh()
        },
        state = pullState,
        modifier = Modifier.fillMaxSize().imePadding(),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = pulling,
                containerColor = p.surfaceHigher,
                color = p.accent,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
            )
        },
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 2.dp, bottom = contentPadding.calculateBottomPadding() + 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Always the first item: while the list is at the top, whatever appears above a station stays in view.
            item(key = "top") {
                val text = query
                if (text != null) {
                    SearchField(text, onText = search, onClose = { search(null) })
                } else {
                    TopLine(model.ages.filter { !it.failing }.map { it.text } + listOfNotNull(model.marksAge), onSearch = { search("") })
                }
            }
            val text = query
            if (!text.isNullOrBlank()) {
                results(index, text, at) { stop ->
                    state.picked = stop.diva
                    search(null)
                }
            } else {
                val waits = if (pulledAt == 0L) emptyList() else Departures.waits(snapshot, plan, pulledAt, now)
                if (waits.isNotEmpty()) {
                    item(key = "waits") { Quiet(waits.map { (id, until) -> RefreshWait.label(id, until, now, lang) }) }
                }
                departures(model, notice, act, Taps(openIncident, sources.stars::tap) { state.picked = null })
            }
            item(key = "attribution") { Attribution() }
        }
    }
}

/** What can be tapped in a station card. */
private class Taps(val incident: (String) -> Unit, val star: (Star, List<Star>) -> Unit, val closePicked: () -> Unit)

/** Reads the position and asks for departures, both only while the screen can be seen. */
@Composable
private fun WhileVisible(sources: DeparturesSources, state: DeparturesState, visible: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalActivity.current
    LifecycleResumeEffect(sources, state) {
        state.access = sources.positions.access()
        state.explain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ?: false
        onPauseOrDispose { }
    }
    val finder = remember(sources) { Finder(sources.positions, SystemClock::elapsedRealtime) }
    LaunchedEffect(finder, visible, state.access) {
        if (!visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Before the first request: what was true when the screen was left may no longer be.
            val begin = finder.begin(state.where)
            state.where = begin
            launch { finder.where(begin).collect { state.where = it } }
            sources.times.follow(state.requests())
        }
    }
}

/** The buttons of the [PlaceNotice]: Android's dialog, the two settings pages, the search. */
@Composable
private fun rememberPlaceActions(sources: DeparturesSources, state: DeparturesState, search: () -> Unit): (PlaceAction) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun explain() = activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ?: false
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val access = sources.positions.access()
        state.explain = explain()
        state.refusal = if (access == Access.PRECISE) Refusal.NONE else Refusal.of(state.askedExplain, state.explain, SystemClock.elapsedRealtime() - state.askedAt)
        state.access = access
    }
    return { action ->
        when (action) {
            PlaceAction.ASK -> {
                state.askedExplain = explain()
                state.askedAt = SystemClock.elapsedRealtime()
                ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            }
            PlaceAction.APP_SETTINGS -> open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            PlaceAction.LOCATION_SETTINGS -> open(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            PlaceAction.SEARCH -> search()
        }
    }
}

private fun LazyListScope.departures(model: DeparturesModel, notice: PlaceNotice?, act: (PlaceAction) -> Unit, taps: Taps) {
    model.picked?.let { block -> item(key = block.key) { StationCard(block, taps, onClose = taps.closePicked) } }
    itemsIndexed(model.ages.filter { it.failing }, key = { i, _ -> "age-$i" }) { _, age -> AgeBanner(age) }
    if (model.mine.isNotEmpty() || model.mineNote != null) {
        item(key = "mine-h") { SectionHeader(UiText.res(R.string.dep_mine).text(), null, ArtGradients.red) }
        items(model.mine, key = { it.key }) { StationCard(it, taps) }
        model.mineNote?.let { item(key = "mine-note") { Quiet(listOf(it)) } }
    }
    if (notice != null || model.nearby.isNotEmpty() || model.nearbyNotes.isNotEmpty()) {
        item(key = "near-h") { SectionHeader(UiText.res(R.string.dep_nearby).text(), null, ArtGradients.cyan) }
        val hints = listOfNotNull(model.positionAge, UiText.res(R.string.dep_star_hint).takeIf { model.starHint })
        if (hints.isNotEmpty()) item(key = "near-hints") { Quiet(hints) }
        notice?.let { item(key = "place") { PlaceCard(it, act) } }
        items(model.nearby, key = { it.key }) { StationCard(it, taps) }
        if (model.nearbyNotes.isNotEmpty()) item(key = "near-notes") { Quiet(model.nearbyNotes) }
    }
    model.train?.let { block ->
        item(key = "train-h") { SectionHeader(UiText.res(R.string.dep_trains).text(), null, ArtGradients.steel) }
        model.trainAge?.let { age -> item(key = "train-age") { AgeBanner(age) } }
        item(key = block.key) { StationCard(block, taps, source = UiText.res(R.string.dep_source_oebb)) }
    }
    if (model.hasTimetable || model.hasUnreachable || model.asOf != null) item(key = "legend") { Legend(model) }
}

private fun LazyListScope.results(index: StopIndex?, text: String, at: GeoPoint?, onPick: (Stop) -> Unit) {
    if (index == null) {
        item(key = "results-loading") { Quiet(listOf(UiText.res(R.string.place_loading_title))) }
        return
    }
    val found = index.search(text)
    if (found.isEmpty()) item(key = "results-none") { Quiet(listOf(UiText.res(R.string.dep_search_none))) }
    items(found, key = { "result-${it.diva}" }) { stop ->
        val p = LocalPalette.current
        val lang = rememberLang()
        Panel(onClick = { onPick(stop) }) {
            Text(stop.name, style = MaterialTheme.typography.titleSmall, color = p.text)
            if (at != null) Meta(Departures.way(stop.metresFrom(at), lang))
        }
    }
}

/** The title, and below it how old things are: beside the search button, so that the cards hardly move when it goes. */
@Composable
private fun TopLine(notes: List<UiText>, onSearch: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                UiText.res(R.string.nav_departures).text().uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = p.textMuted,
                modifier = Modifier.semantics { heading() },
            )
            for (note in notes) Meta(note)
        }
        IconButton(onClick = onSearch) { Icon(AppIcons.Search, contentDescription = UiText.res(R.string.dep_search).text(), tint = p.text) }
    }
}

@Composable
private fun SearchField(text: String, onText: (String) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).focusRequester(focus),
        placeholder = { Text(UiText.res(R.string.dep_search).text()) },
        leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
        trailingIcon = { IconButton(onClick = onClose) { Icon(AppIcons.Close, contentDescription = UiText.res(R.string.dep_search_close).text()) } },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Search),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.accent,
            unfocusedBorderColor = p.outline,
            cursorColor = p.accent,
            focusedContainerColor = p.surface,
            unfocusedContainerColor = p.surface,
            focusedLeadingIconColor = p.textMuted,
            unfocusedLeadingIconColor = p.textMuted,
            focusedTrailingIconColor = p.text,
            unfocusedTrailingIconColor = p.text,
            focusedPlaceholderColor = p.textMuted,
            unfocusedPlaceholderColor = p.textMuted,
        ),
    )
}

/** Small lines between the cards. */
@Composable
private fun Quiet(lines: List<UiText>) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (line in lines) Text(line.text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textMuted)
    }
}

@Composable
private fun Meta(text: UiText) {
    Text(text.text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = LocalPalette.current.textMuted)
}

/** Old times: a warning when the operator failed, a quiet line while the next answer is still to come. */
@Composable
private fun AgeBanner(age: AgeNote) {
    if (!age.failing) return Quiet(listOf(age.text))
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
        Text(age.text.text(), style = MaterialTheme.typography.bodyMedium.merge(Tabular), color = p.text)
    }
}

/** Why no stations are listed, with the button that helps. */
@Composable
private fun PlaceCard(notice: PlaceNotice, act: (PlaceAction) -> Unit) {
    val p = LocalPalette.current
    Panel {
        Text(notice.title.text(), style = MaterialTheme.typography.titleSmall, color = p.text)
        notice.text?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = p.textMuted) }
        val action = notice.action
        if (notice.button != null && action != null) {
            Button(
                onClick = { act(action) },
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = if (p.dark) p.background else p.surface),
            ) { Text(notice.button.text(), textAlign = TextAlign.Center) }
        }
    }
}

/** One station: its name, how far it is, and a row per line and direction. */
@Composable
private fun StationCard(block: StationBlock, taps: Taps, source: UiText? = null, onClose: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.surface)
            .border(1.dp, if (onClose != null) p.accent.copy(alpha = 0.6f) else p.outlineSoft, shape)
            // The buttons at the right edge bring their own space.
            .padding(start = 16.dp, end = 4.dp, top = if (onClose != null) 4.dp else 12.dp, bottom = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp).semantics(mergeDescendants = true) { heading() }) {
                Text(block.name, style = MaterialTheme.typography.titleMedium, color = p.text)
                val meta = listOfNotNull(block.meta, source)
                if (meta.isNotEmpty()) Meta(UiText.Joined(meta, " · "))
            }
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(AppIcons.Close, contentDescription = UiText.res(R.string.dep_close, block.name).text(), tint = p.text)
                }
            }
        }
        for (notice in block.notices) NoticeView(notice, block.name, taps)
        for (row in block.rows) LineRowView(row, taps)
        block.note?.let {
            Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = p.textMuted, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp, end = 12.dp))
        }
        if (block.hints.isNotEmpty()) {
            Column(Modifier.padding(top = 4.dp, bottom = 8.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (hint in block.hints) Meta(hint)
            }
        }
    }
}

/** A platform that is not served, moved or closed: the operator's words; a tap opens the incident. */
@Composable
private fun NoticeView(notice: StopNotice, station: String, taps: Taps) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = UiText.res(R.string.dep_a11y_notice, station).text(), role = Role.Button) { taps.incident(notice.mark.incidentId) }
            .heightIn(min = 48.dp)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SeverityMark(notice.mark.severity, size = 16.dp)
        Spacer(Modifier.width(10.dp))
        Text(notice.text.text(), style = MaterialTheme.typography.bodyMedium.merge(Tabular), color = p.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** One line in one direction: badge, destination, the next departures, the disruption mark and the star. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineRowView(row: LineRow, taps: Taps) {
    val p = LocalPalette.current
    val spoken = row.spoken.text()
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.widthIn(min = 52.dp).padding(end = 8.dp)) { LineBadge(row.line) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val way = row.way?.text()
                Text(
                    buildAnnotatedString {
                        append(row.towards)
                        if (way != null) withStyle(SpanStyle(color = p.textMuted, fontSize = MaterialTheme.typography.bodySmall.fontSize)) { append("  $way") }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.text,
                )
                if (row.times.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (cell in row.times) TimeView(cell)
                    }
                }
                row.note?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = p.textMuted) }
            }
        }
        row.mark?.let { mark ->
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClickLabel = UiText.res(R.string.dep_a11y_mark, row.line.name).text(), role = Role.Button) { taps.incident(mark.incidentId) },
                contentAlignment = Alignment.Center,
            ) { SeverityMark(mark.severity, size = 18.dp) }
        }
        val keep = UiText.res(R.string.dep_a11y_star, row.line.name, row.towards).text()
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .toggleable(value = row.starred, role = Role.Checkbox) { taps.star(row.star, row.covering) }
                .semantics { contentDescription = keep },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (row.starred) AppIcons.StarFilled else AppIcons.Star, contentDescription = null, tint = if (row.starred) p.warn else p.textFaint, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * One departure. Live: bold. From the timetable: light, with a small clock. Cancelled: the time struck through and the
 * word. Clearly too late to reach on foot: small, light and grey.
 */
@Composable
private fun TimeView(cell: TimeCell) {
    val p = LocalPalette.current
    val type = MaterialTheme.typography
    val strong = cell.kind == TimeKind.LIVE && cell.reachable
    val muted = if (cell.reachable) p.textMuted else p.late
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (cell.kind == TimeKind.TIMETABLE) {
            Icon(AppIcons.Timetable, contentDescription = null, tint = muted, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(
            cell.value.text(),
            style = (if (cell.main) type.titleLarge else if (cell.reachable) type.titleMedium else type.bodySmall).merge(Tabular),
            fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal,
            color = if (strong) p.text else muted,
            textDecoration = if (cell.kind == TimeKind.CANCELLED) TextDecoration.LineThrough else null,
            softWrap = false,
            modifier = Modifier.alignByBaseline(),
        )
        cell.unit?.let {
            Spacer(Modifier.width(3.dp))
            Text(
                it.text(),
                style = type.bodySmall,
                color = if (cell.kind == TimeKind.CANCELLED) p.bad else muted,
                softWrap = false,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/** What the signs mean, as far as they are on the screen, and how old the times are. */
@Composable
private fun Legend(model: DeparturesModel) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (model.hasTimetable) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Timetable, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(6.dp))
                Text(UiText.res(R.string.dep_legend_timetable).text(), style = MaterialTheme.typography.bodySmall, color = p.textMuted)
            }
        }
        if (model.hasUnreachable) Text(UiText.res(R.string.dep_legend_too_late).text(), style = MaterialTheme.typography.bodySmall, color = p.textMuted)
        model.asOf?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = p.textFaint) }
    }
}
