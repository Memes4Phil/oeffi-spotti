package io.github.memes4phil.oeffispotti.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.ui.art.ArtStyleSetting
import io.github.memes4phil.oeffispotti.ui.components.AppIcons
import io.github.memes4phil.oeffispotti.ui.components.text
import io.github.memes4phil.oeffispotti.ui.model.UiText
import io.github.memes4phil.oeffispotti.ui.screens.DeparturesScreen
import io.github.memes4phil.oeffispotti.ui.screens.DetailScreen
import io.github.memes4phil.oeffispotti.ui.screens.FeedScreen
import io.github.memes4phil.oeffispotti.ui.screens.MoreScreen
import io.github.memes4phil.oeffispotti.ui.screens.MoreSettings
import io.github.memes4phil.oeffispotti.ui.screens.NowScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The four destinations of the bottom bar. The first one is the start screen. */
enum class Tab(val label: Int, val icon: () -> ImageVector) {
    DEPARTURES(R.string.nav_departures, { AppIcons.Departures }),
    NOW(R.string.nav_now, { AppIcons.Now }),
    FEED(R.string.nav_feed, { AppIcons.Feed }),
    MORE(R.string.nav_more, { AppIcons.More }),
}

/** What the root needs from the activity. */
class AppActions(
    val refresh: () -> Job,
    val alertsOn: Boolean,
    val setAlertsOn: (Boolean) -> Unit,
    val artStyle: ArtStyleSetting,
    val setArtStyle: (ArtStyleSetting) -> Unit,
    val themeMode: ThemeMode,
    val setThemeMode: (ThemeMode) -> Unit,
    /** Bytes the local history takes; read off the main thread. */
    val storageBytes: () -> Long = { -1L },
)

/**
 * The clock of the screens: re-evaluated every few seconds, so that old data turns stale without a new poll. It runs
 * while the screen is started and reads the wall clock at once when the app comes back, because a delay does not
 * advance while the phone sleeps.
 */
@Composable
fun rememberNow(periodMs: Long = 5_000): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(System.currentTimeMillis(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(periodMs)
            }
        }
    }
    return now
}

/**
 * The screen background behind the status bar, drawn over the scrolled tab content so that the clock and icons never
 * sit on chips or text. Exactly the height of the status-bar inset: without one (zero height) nothing is drawn. The
 * lists keep their top padding below it, so the first item is not covered while a list is at the top. Opaque, so
 * nothing scrolls visibly under the clock; it takes no touches and has no semantics.
 */
@Composable
private fun StatusBarScrim() {
    val p = LocalPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsTopHeight(WindowInsets.statusBars)
            .background(statusBarScrimColor(p)),
    )
}

/** The colour of the status-bar scrim: the screen background itself, fully opaque. */
internal fun statusBarScrimColor(p: Palette): Color = p.background

/**
 * Navigation by state: a tab, and a stack of opened incidents above it. Back closes the newest incident, then
 * returns to the start screen.
 */
@Composable
fun AppRoot(reads: IncidentReads, departures: DeparturesSources, departuresState: DeparturesState, actions: AppActions) {
    val p = LocalPalette.current
    var tab by rememberSaveable { mutableStateOf(Tab.DEPARTURES) }
    val stack = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { mutableStateListOf(*it.toTypedArray()) })) {
        mutableStateListOf<String>()
    }
    val now = rememberNow()
    val moreList = rememberLazyListState()
    val departuresShown = tab == Tab.DEPARTURES && stack.isEmpty()
    SideEffect { departuresState.shown = departuresShown }
    val openIncident: (String) -> Unit = { id -> if (stack.lastOrNull() != id) stack.add(id) }

    BackHandler(enabled = stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.isEmpty() && tab != Tab.DEPARTURES) { tab = Tab.DEPARTURES }

    Scaffold(
        containerColor = p.background,
        bottomBar = {
            if (stack.isEmpty()) {
                Column {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.outlineSoft))
                    NavigationBar(containerColor = p.surface, tonalElevation = 0.dp) {
                        for (t in Tab.entries) {
                            NavigationBarItem(
                                selected = tab == t,
                                onClick = { tab = t },
                                icon = { Icon(t.icon(), contentDescription = null) },
                                label = { Text(UiText.res(t.label).text(), maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = p.accent,
                                    selectedTextColor = p.text,
                                    indicatorColor = p.accent.copy(alpha = 0.16f),
                                    unselectedIconColor = p.textMuted,
                                    unselectedTextColor = p.textMuted,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        val top = stack.lastOrNull()
        val saved = rememberSaveableStateHolder()
        Box(Modifier.fillMaxSize().background(p.background)) {
            // The tabs stay composed under an open incident, so that their lists keep their place.
            Box(Modifier.fillMaxSize().then(if (top != null) Modifier.clearAndSetSemantics { } else Modifier)) {
                AnimatedContent(targetState = tab, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) }, label = "tab") { t ->
                    saved.SaveableStateProvider(t.name) {
                        when (t) {
                            Tab.DEPARTURES -> DeparturesScreen(
                                reads = reads,
                                sources = departures,
                                state = departuresState,
                                now = now,
                                visible = departuresShown,
                                contentPadding = padding,
                                openIncident = openIncident,
                            )
                            Tab.NOW -> NowScreen(
                                reads = reads,
                                now = now,
                                artStyle = actions.artStyle,
                                contentPadding = padding,
                                refresh = actions.refresh,
                                openIncident = openIncident,
                                openHealth = { tab = Tab.MORE },
                            )
                            Tab.FEED -> FeedScreen(reads = reads, now = now, contentPadding = padding, openIncident = openIncident)
                            Tab.MORE -> MoreScreen(
                                reads = reads,
                                now = now,
                                settings = MoreSettings(
                                    alertsOn = actions.alertsOn,
                                    setAlertsOn = actions.setAlertsOn,
                                    artStyle = actions.artStyle,
                                    setArtStyle = actions.setArtStyle,
                                    themeMode = actions.themeMode,
                                    setThemeMode = actions.setThemeMode,
                                    storageBytes = actions.storageBytes,
                                ),
                                contentPadding = padding,
                                listState = moreList,
                            )
                        }
                    }
                }
                // Over the tab content, under an open incident: the lists scroll edge to edge, the status bar stays clear.
                StatusBarScrim()
            }
            AnimatedContent(
                targetState = top,
                transitionSpec = {
                    when {
                        initialState == null -> (slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(260))) togetherWith fadeOut(tween(120))
                        targetState == null -> fadeIn(tween(120)) togetherWith (slideOutHorizontally(tween(220)) { it / 4 } + fadeOut(tween(220)))
                        else -> fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                    }
                },
                label = "detail",
            ) { id ->
                if (id != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(p.background)
                            // Touches on the open incident never reach the list underneath.
                            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                    ) {
                        DetailScreen(
                            id = id,
                            reads = reads,
                            now = now,
                            artStyle = actions.artStyle,
                            alertsOn = actions.alertsOn,
                            contentPadding = padding,
                            back = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) },
                        )
                    }
                }
            }
        }
    }
}
