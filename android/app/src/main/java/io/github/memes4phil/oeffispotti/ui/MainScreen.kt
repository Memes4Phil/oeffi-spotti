package io.github.memes4phil.oeffispotti.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.poll.SourceStatus
import io.github.memes4phil.oeffispotti.watch.WatchMode
import io.github.memes4phil.oeffispotti.watch.WatchUi
import kotlinx.coroutines.delay

/** What the screen asks the activity to do. Everything else goes straight to [WatchUi]. */
class ScreenActions(
    val fixNotifications: () -> Unit,
    val fixBattery: () -> Unit,
    val clearWindow: () -> Unit,
    val setWindowFromNow: (startIn: Int, forMin: Int) -> Unit,
    val start: () -> Unit,
    val stop: () -> Unit,
)

/** The one phase 0 screen: banners, status, Start/Stop, the test window, footer. */
@Composable
fun MainScreen(
    state: WatchUi.State,
    notificationsOk: Boolean,
    exemptOk: Boolean,
    version: String,
    actions: ScreenActions,
) {
    // Re-evaluated every few seconds so that old data turns stale on screen without a new tick.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(5_000)
            value = System.currentTimeMillis()
        }
    }
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            if (!notificationsOk) {
                Banner(stringResource(R.string.ui_banner_notif), stringResource(R.string.ui_banner_notif_fix), actions.fixNotifications)
            }
            if (!exemptOk) {
                Banner(stringResource(R.string.ui_banner_battery), stringResource(R.string.ui_banner_battery_fix), actions.fixBattery)
            }
            StatusCard(state, now)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = actions.start, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ui_start)) }
                OutlinedButton(
                    onClick = actions.stop,
                    enabled = state.mode !is WatchMode.Suppressed,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.ui_stop)) }
            }
            TestWindowCard(hasWindow = state.window != null, actions = actions)
            Footer(version)
        }
    }
}

@Composable
private fun Banner(text: String, fix: String, onFix: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onFix) { Text(fix) }
        }
    }
}

@Composable
private fun StatusCard(state: WatchUi.State, now: Long) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.ui_status_title), style = MaterialTheme.typography.titleMedium)
            Text(modeText(state.mode), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                state.window?.let {
                    stringResource(R.string.ui_window_value, StatusText.minuteOfDay(it.startMin), StatusText.minuteOfDay(it.endMin))
                } ?: stringResource(R.string.ui_window_none),
                style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SourceBlock(stringResource(R.string.source_wl), state.wl, now)
            SourceBlock(stringResource(R.string.source_oebb), state.oebb, now)
        }
    }
}

@Composable
private fun modeText(mode: WatchMode): String = when (mode) {
    WatchMode.Idle -> stringResource(R.string.ui_mode_idle)
    is WatchMode.Watching -> stringResource(R.string.ui_mode_watching, StatusText.minute(mode.until))
    is WatchMode.Suppressed -> stringResource(R.string.ui_mode_suppressed, StatusText.minute(mode.until))
    WatchMode.Refused -> stringResource(R.string.ui_mode_refused)
}

@Composable
private fun SourceBlock(name: String, status: SourceStatus, now: Long) {
    val health = StatusText.health(status, now)
    val color = when (health) {
        SourceHealth.FRESH -> Color.Unspecified
        else -> MaterialTheme.colorScheme.error
    }
    val result = when (health) {
        SourceHealth.NO_DATA_YET -> stringResource(R.string.ui_src_no_data_yet)
        SourceHealth.FRESH -> stringResource(R.string.ui_src_ok, StatusText.time(status.at, now), status.items)
        SourceHealth.STALE -> stringResource(R.string.ui_src_stale, StatusText.time(status.lastOkAt, now), status.items)
        SourceHealth.REFUSED -> stringResource(R.string.ui_src_refused, status.why, StatusText.time(status.at, now))
        SourceHealth.NO_ANSWER -> stringResource(R.string.ui_src_no_answer, status.why, StatusText.time(status.at, now))
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Text(result, color = color, style = MaterialTheme.typography.bodyMedium)
        if (health == SourceHealth.REFUSED || health == SourceHealth.NO_ANSWER) {
            Text(
                if (status.lastOkAt > 0) {
                    stringResource(R.string.ui_src_last_ok, StatusText.time(status.lastOkAt, now), status.items)
                } else {
                    stringResource(R.string.ui_src_never_ok)
                },
                color = color,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (status.nextAllowedAt > 0) {
            Text(stringResource(R.string.ui_src_next, StatusText.time(status.nextAllowedAt, now)), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TestWindowCard(hasWindow: Boolean, actions: ScreenActions) {
    var startIn by rememberSaveable { mutableStateOf("3") }
    var forMin by rememberSaveable { mutableStateOf("90") }
    val startValue = startIn.toIntOrNull()?.takeIf { it in 0..1439 }
    val forValue = forMin.toIntOrNull()?.takeIf { it in 1..1439 }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ui_test_title), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = startIn,
                    onValueChange = { startIn = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.ui_test_in)) },
                    isError = startValue == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = forMin,
                    onValueChange = { forMin = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.ui_test_for)) },
                    isError = forValue == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                stringResource(if (startValue == null || forValue == null) R.string.ui_test_invalid else R.string.ui_test_hint),
                color = if (startValue == null || forValue == null) MaterialTheme.colorScheme.error else Color.Unspecified,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { if (startValue != null && forValue != null) actions.setWindowFromNow(startValue, forValue) },
                    enabled = startValue != null && forValue != null,
                ) { Text(stringResource(R.string.ui_test_set)) }
                TextButton(onClick = actions.clearWindow, enabled = hasWindow) {
                    Text(stringResource(R.string.ui_window_clear))
                }
            }
        }
    }
}

@Composable
private fun Footer(version: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.ui_attribution_wl), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.ui_attribution_oebb), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.ui_version, version), style = MaterialTheme.typography.bodySmall)
    }
}
