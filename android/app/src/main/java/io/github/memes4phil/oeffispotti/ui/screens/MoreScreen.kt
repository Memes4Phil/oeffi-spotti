package io.github.memes4phil.oeffispotti.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.memes4phil.oeffispotti.BuildConfig
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.display.HealthHour
import io.github.memes4phil.oeffispotti.core.display.IncidentReads
import io.github.memes4phil.oeffispotti.core.display.SourceHealth
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.ui.ArtGradients
import io.github.memes4phil.oeffispotti.ui.LocalPalette
import io.github.memes4phil.oeffispotti.ui.ThemeMode
import io.github.memes4phil.oeffispotti.ui.art.ArtCard
import io.github.memes4phil.oeffispotti.ui.art.ArtChoice
import io.github.memes4phil.oeffispotti.ui.art.ArtPicker
import io.github.memes4phil.oeffispotti.ui.art.ArtStyleSetting
import io.github.memes4phil.oeffispotti.ui.art.ArtSubject
import io.github.memes4phil.oeffispotti.ui.components.AppIcons
import io.github.memes4phil.oeffispotti.ui.components.KeyValue
import io.github.memes4phil.oeffispotti.ui.components.Panel
import io.github.memes4phil.oeffispotti.ui.components.SectionHeader
import io.github.memes4phil.oeffispotti.ui.components.rememberLang
import io.github.memes4phil.oeffispotti.ui.components.text
import io.github.memes4phil.oeffispotti.ui.model.Freshness
import io.github.memes4phil.oeffispotti.ui.model.Labels
import io.github.memes4phil.oeffispotti.ui.model.SourceFreshness
import io.github.memes4phil.oeffispotti.ui.model.TimeFmt
import io.github.memes4phil.oeffispotti.ui.model.UiText
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings the More screen changes; the root keeps them. */
class MoreSettings(
    val alertsOn: Boolean,
    val setAlertsOn: (Boolean) -> Unit,
    val artStyle: ArtStyleSetting,
    val setArtStyle: (ArtStyleSetting) -> Unit,
    val themeMode: ThemeMode,
    val setThemeMode: (ThemeMode) -> Unit,
    /** Bytes the local history takes, or a negative number when unknown; read off the main thread. */
    val storageBytes: () -> Long = { -1L },
)

/** Mehr / More: source health in detail, the settings, and about. */
@Composable
fun MoreScreen(reads: IncidentReads, now: Long, settings: MoreSettings, contentPadding: PaddingValues, listState: LazyListState = rememberLazyListState()) {
    val p = LocalPalette.current
    // Null until the first emission, so that nothing claims "no data" before the store answered.
    val health by reads.health.collectAsStateWithLifecycle(initialValue = null)
    // Read again after every stored poll (each one emits the health).
    val storage by produceState(-1L, health) { value = withContext(Dispatchers.IO) { settings.storageBytes() } }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 10.dp, bottom = contentPadding.calculateBottomPadding() + 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "title") {
            Text(
                UiText.res(R.string.nav_more).text(),
                style = MaterialTheme.typography.headlineSmall,
                color = p.text,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).semantics { heading() },
            )
        }
        item(key = "health-h") { SectionHeader(UiText.res(R.string.more_health).text(), null, ArtGradients.mint) }
        for (id in SourceId.entries) {
            item(key = "health-$id") { SourceCard(id, health?.firstOrNull { it.source == id }, now, loaded = health != null) }
        }
        item(key = "storage") { StorageCard(storage) }
        item(key = "settings-h") { SectionHeader(UiText.res(R.string.more_settings).text(), null, ArtGradients.red) }
        item(key = "settings") { SettingsCard(settings) }
        item(key = "about-h") { SectionHeader(UiText.res(R.string.more_about).text(), null, ArtGradients.cyan) }
        item(key = "about") { About(settings.artStyle) }
    }
}

@Composable
private fun SourceCard(id: SourceId, h: SourceHealth?, now: Long, loaded: Boolean) {
    val p = LocalPalette.current
    val lang = rememberLang()
    val f = h?.let { SourceFreshness.of(it, now) } ?: Freshness.NO_DATA_YET
    val never = UiText.res(R.string.more_never).text()
    fun at(ms: Long, seconds: Boolean = true) = if (ms > 0) TimeFmt.moment(ms, now, lang, seconds = seconds) else never
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loaded) FreshnessDot(f) else Spacer(Modifier.width(12.dp))
            Spacer(Modifier.width(10.dp))
            Text(Labels.source(id).text(), style = MaterialTheme.typography.titleMedium, color = p.text, modifier = Modifier.weight(1f))
            Text(
                if (loaded) SourceFreshness.state(f, h).text() else "…",
                style = MaterialTheme.typography.labelLarge,
                color = if (loaded) freshColor(f, p) else p.textFaint,
            )
        }
        if (h != null) SourceDetails(h, now, never) { ms -> at(ms) }
    }
}

@Composable
private fun SourceDetails(h: SourceHealth, now: Long, never: String, at: (Long) -> String) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyValue(
            UiText.res(R.string.more_last_answer).text(),
            if (h.lastAttemptAt > 0) UiText.dots(UiText.raw(at(h.lastAttemptAt)), Labels.outcome(h.outcome)).text() else never,
        )
        KeyValue(UiText.res(R.string.more_last_ok).text(), at(h.lastOkAt))
        KeyValue(UiText.res(R.string.more_items).text(), h.itemCount.toString())
        KeyValue(
            UiText.res(R.string.more_next).text(),
            if (h.nextAllowedAt > now) at(h.nextAllowedAt) else UiText.res(R.string.more_next_now).text(),
        )
        KeyValue(
            UiText.res(R.string.more_fails).text(),
            if (h.down) UiText.dots(UiText.raw(h.consecutiveFails.toString()), UiText.res(R.string.health_down)).text() else h.consecutiveFails.toString(),
            valueColor = if (h.consecutiveFails > 0) p.bad else null,
        )
        KeyValue(UiText.res(R.string.more_reason).text(), h.why.ifEmpty { "–" }, mono = true)
        if (h.partial.isNotEmpty()) {
            KeyValue(UiText.res(R.string.more_partial).text(), UiText.Joined(h.partial.map { Labels.rawCategory(it) }, ", ").text())
        }
        if (h.lastHours.isNotEmpty()) HoursRibbon(h.lastHours, now)
    }
}

/** How much the local history takes on the phone. */
@Composable
private fun StorageCard(bytes: Long) {
    val lang = rememberLang()
    Panel {
        KeyValue(UiText.res(R.string.more_storage).text(), if (bytes >= 0) Labels.size(bytes, lang).text() else "…")
    }
}

/** The last 24 hours of one source, one cell per hour: worst outcome of that hour by colour and shape, oldest left. */
@Composable
private fun HoursRibbon(hours: List<HealthHour>, now: Long) {
    val p = LocalPalette.current
    val byHour = hours.associateBy { it.hourStart / Rules.HOUR }
    val current = now / Rules.HOUR
    val cells = (23 downTo 0).map { byHour[current - it] }
    val ok = hours.sumOf { it.ok }
    val partial = hours.sumOf { it.partial }
    val failed = hours.sumOf { it.refused + it.noAnswer }
    val skipped = hours.sumOf { it.skipped + it.cancelled }
    val summary = UiText.res(R.string.more_hours_summary, ok, partial, failed, skipped).text()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
        Text(UiText.res(R.string.more_last_hours).text(), style = MaterialTheme.typography.labelMedium, color = p.textMuted)
        Canvas(Modifier.fillMaxWidth().height(18.dp).semantics { contentDescription = summary }) {
            val gap = 3.dp.toPx()
            val w = (size.width - gap * 23) / 24
            cells.forEachIndexed { i, hh ->
                val x = i * (w + gap)
                val failedHere = hh != null && hh.refused + hh.noAnswer > 0
                val partialHere = hh != null && hh.partial > 0
                val okHere = hh != null && hh.ok > 0
                val r = CornerRadius(3.dp.toPx())
                when {
                    failedHere -> drawRoundRect(p.bad, Offset(x, 0f), Size(w, size.height), r)
                    partialHere -> drawRoundRect(p.warn, Offset(x, size.height * 0.25f), Size(w, size.height * 0.75f), r)
                    okHere -> drawRoundRect(p.fresh, Offset(x, size.height * 0.45f), Size(w, size.height * 0.55f), r)
                    hh != null -> drawRoundRect(p.textFaint, Offset(x, size.height * 0.8f), Size(w, size.height * 0.2f), r)
                    else -> drawRoundRect(p.outline, Offset(x, size.height * 0.8f), Size(w, size.height * 0.2f), r, style = Stroke(1.dp.toPx()))
                }
            }
        }
        Text(summary, style = MaterialTheme.typography.bodySmall, color = p.textFaint)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsCard(s: MoreSettings) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var permissionTick by remember { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionTick++ }
    val blocked = remember(s.alertsOn, permissionTick) { s.alertsOn && !notificationsAllowed(context) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(UiText.res(R.string.set_alerts).text(), style = MaterialTheme.typography.titleSmall, color = p.text)
                Text(
                    UiText.res(if (s.alertsOn) R.string.set_alerts_on_sub else R.string.set_alerts_off_sub).text(),
                    style = MaterialTheme.typography.bodySmall,
                    color = p.textMuted,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = s.alertsOn,
                onCheckedChange = { on ->
                    s.setAlertsOn(on)
                    if (on && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.background),
            )
        }
        if (blocked) {
            Text(UiText.res(R.string.set_alerts_blocked).text(), style = MaterialTheme.typography.bodySmall, color = p.warn)
            TextButton(onClick = {
                open(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(UiText.res(R.string.set_alerts_open).text()) }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(UiText.res(R.string.set_language).text(), style = MaterialTheme.typography.titleSmall, color = p.text)
                Text(UiText.res(R.string.set_language_sub).text(), style = MaterialTheme.typography.bodySmall, color = p.textMuted)
            }
            TextButton(onClick = {
                open(context, Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }) { Text(UiText.res(R.string.set_language_change).text()) }
        }
        Spacer(Modifier.height(4.dp))
        Text(UiText.res(R.string.set_art).text(), style = MaterialTheme.typography.titleSmall, color = p.text)
        val artOptions = listOf(
            ArtStyleSetting.RANDOM to R.string.set_art_random,
            ArtStyleSetting.BLOCKS to R.string.set_art_blocks,
            ArtStyleSetting.LINES to R.string.set_art_lines,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            artOptions.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = s.artStyle == value,
                    onClick = { s.setArtStyle(value) },
                    shape = SegmentedButtonDefaults.itemShape(index, artOptions.size),
                    colors = segmentColors(),
                ) { Text(UiText.res(label).text(), maxLines = 1) }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(UiText.res(R.string.set_theme).text(), style = MaterialTheme.typography.titleSmall, color = p.text)
        val themeOptions = listOf(
            ThemeMode.DARK to R.string.set_theme_dark,
            ThemeMode.SYSTEM to R.string.set_theme_system,
            ThemeMode.LIGHT to R.string.set_theme_light,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            themeOptions.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = s.themeMode == value,
                    onClick = { s.setThemeMode(value) },
                    shape = SegmentedButtonDefaults.itemShape(index, themeOptions.size),
                    colors = segmentColors(),
                ) { Text(UiText.res(label).text(), maxLines = 1) }
            }
        }
    }
}

@Composable
private fun segmentColors() = LocalPalette.current.let { p ->
    SegmentedButtonDefaults.colors(
        activeContainerColor = p.accent.copy(alpha = 0.18f),
        activeContentColor = p.text,
        activeBorderColor = p.accent.copy(alpha = 0.7f),
        inactiveContainerColor = p.surface,
        inactiveContentColor = p.textMuted,
        inactiveBorderColor = p.outline,
    )
}

@Composable
private fun About(artStyle: ArtStyleSetting) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val logo = remember(artStyle) { ArtChoice(ArtSubject.LOGO, ArtPicker.style(artStyle, Random.Default)) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArtCard(logo, glow = true)
        Panel {
            Text(UiText.res(R.string.about_tagline).text(), style = MaterialTheme.typography.titleSmall, color = p.text)
            KeyValue(UiText.res(R.string.about_version).text(), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            Text(UiText.res(R.string.ui_attribution_wl).text(), style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
            Text(UiText.res(R.string.ui_attribution_oebb).text(), style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
            TextButton(onClick = { open(context, Intent(Intent.ACTION_VIEW, Uri.parse(context.getString(R.string.about_repo_url)))) }) {
                Icon(AppIcons.External, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text(UiText.res(R.string.about_repo).text())
            }
        }
    }
}

private fun notificationsAllowed(context: Context): Boolean {
    val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val enabled = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: false
    return granted && enabled
}

internal fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        // Nothing to open on this phone; the setting stays as it is.
    }
}
