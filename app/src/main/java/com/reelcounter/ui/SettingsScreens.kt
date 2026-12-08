package com.reelcounter.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.reelcounter.R
import com.reelcounter.data.Dashboard
import com.reelcounter.timer.TimerState

@Composable
internal fun SettingsScreen(
    data: Dashboard,
    timerState: TimerState,
    importRecent: Boolean,
    historyPending: Boolean,
    onImport: (Boolean) -> Unit,
    onEnable: () -> Unit,
    onPause: () -> Unit,
    onTimer: () -> Unit,
    onDelete: () -> Unit,
    onDailyBudget: (Int) -> Unit,
    onIncludeWork: (Boolean) -> Unit,
    onGlobalPenalty: (Boolean) -> Unit,
) {
    val scoreSettings = data.nextScoreSettings
    var editBudget by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(15.dp)) {
        item {
            CardPanel {
                Section("Analytics")
                Caption(
                    when {
                        data.enabled -> "Collection on"
                        !data.access -> "Usage Access required"
                        else -> "Collection paused"
                    },
                    color = if (data.enabled) LocalAccent.current else Quiet,
                )
                Text("${stringResource(R.string.app_name)} uses Android’s activity history to measure foreground use. Your activity and preferences stay on this device.", color = Quiet)
                if (data.enabled) {
                    OutlinedButton(onClick = onPause, enabled = !historyPending) { Text("Pause analytics") }
                } else {
                    Row(
                        Modifier.fillMaxWidth().clickable { onImport(!importRecent) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = importRecent, onCheckedChange = onImport)
                        Column {
                            Text("Import recent activity")
                            Caption("Up to six previous days where Android still has records.")
                        }
                    }
                    Button(onClick = onEnable, enabled = !historyPending) { Text(if (data.access) "Enable analytics" else "Grant Usage Access") }
                }
            }
        }
        item {
            CardPanel {
                Section(stringResource(R.string.score_name))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Shared daily target", Modifier.weight(1f))
                    TextButton(onClick = { editBudget = true }) { Text("${scoreSettings.budgetMinutes} min") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Include work apps", Modifier.weight(1f))
                    AccessibleSwitch("Include work apps", scoreSettings.includeWork, onChecked = onIncludeWork)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Penalty for exceeding the daily target", Modifier.weight(1f))
                    AccessibleSwitch("Penalty for exceeding the daily target", scoreSettings.globalPenalty, onChecked = onGlobalPenalty)
                }
                Caption("The target is in weighted minutes. Set an app’s scoring category and use in App Detail. Changes apply on the next reporting day.")
            }
        }
        item {
            CardPanel(onClick = onTimer) {
                Section("Floating timer", stringResource(timerState.label))
                Text("Choose which apps show their daily usage time.", color = Quiet)
            }
        }
        item {
            CardPanel {
                Section("Reporting time zone")
                Text(data.zone.id.replace('_', ' '))
                Caption("Day boundaries use the time zone captured when you enabled analytics.")
            }
        }
        item {
            CardPanel {
                Section("Usage history")
                Text("Clear recorded app use and scores while keeping your app preferences.", color = Quiet)
                OutlinedButton(onClick = onDelete, enabled = !historyPending) {
                    Text("Delete usage history", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (editBudget) {
        var text by rememberSaveable { mutableStateOf(scoreSettings.budgetMinutes.toString()) }
        val minutes = text.toIntOrNull()?.takeIf { it in 1..1440 }
        AlertDialog(
            onDismissRequest = { editBudget = false },
            title = { Text("Shared daily target") },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) text = it },
                    label = { Text("Weighted minutes per day") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("Enter 1 to 1,440 minutes.") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    minutes?.let(onDailyBudget)
                    editBudget = false
                }, enabled = minutes != null) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editBudget = false }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun TimerSettings(
    data: Dashboard,
    timerState: TimerState,
    overlay: Boolean,
    onEdit: (String, Boolean) -> Unit,
    onApp: (String) -> Unit,
    onOverlay: () -> Unit,
    onSetup: () -> Unit,
    onCorner: (Int) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val selected = data.apps.count { data.preference(it.packageId).timer }
    val choices = listOf("Top left", "Top right", "Bottom left", "Bottom right")
    var open by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val query = search.trim()
    val filteredApps = remember(data.apps, query) {
        data.apps.filter { it.label.contains(query, ignoreCase = true) || it.packageId.contains(query, ignoreCase = true) }
    }

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            CardPanel {
                Section(stringResource(R.string.timer_status, stringResource(timerState.label)))
                timerState.failure?.let { Caption(stringResource(it), color = MaterialTheme.colorScheme.error) }
                Text("The timer appears over selected apps and resumes each app’s daily foreground time. It resets at midnight in your reporting time zone.", color = Quiet)
                if (!data.enabled || !data.access) {
                    Caption(if (!data.access) "Usage Access required" else "Analytics must be enabled")
                    TextButton(onClick = onSetup) { Text("Open analytics settings") }
                }
                if (!overlay && selected > 0) {
                    Caption("Overlay permission required")
                    TextButton(onClick = onOverlay) { Text("Grant overlay permission") }
                }
                if (timerState == TimerState.Running || timerState == TimerState.Starting) {
                    OutlinedButton(onClick = onStop) { Text("Stop timer") }
                } else {
                    Button(onClick = onStart, enabled = data.enabled && data.access && overlay && selected > 0) {
                        Text("Start floating timer")
                    }
                    if (selected == 0) Caption("Select at least one app below.")
                }
            }
        }
        item {
            CardPanel {
                Section("Starting corner")
                Caption("Drag the timer to move it while it’s visible.")
                Box {
                    OutlinedButton(onClick = { open = true }) { Text("${choices[data.corner]}  ▾") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        choices.forEachIndexed { index, label ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { onCorner(index); open = false })
                        }
                    }
                }
            }
        }
        item { Section("Show timer", "$selected selected") }
        item {
            OutlinedTextField(
                value = search, onValueChange = { search = it },
                label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        if (filteredApps.isEmpty()) {
            item {
                Text(if (data.apps.isEmpty()) "No eligible apps found." else "No apps match your search.", color = Quiet)
            }
        }
        items(filteredApps, key = { it.packageId }) { app ->
            CardPanel(onClick = { onApp(app.packageId) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    AppIcon(app, app.label)
                    Text(app.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    AccessibleSwitch(
                        "Show timer for ${app.label}", data.preference(app.packageId).timer,
                        onChecked = { onEdit(app.packageId, it) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun AccessibleSwitch(label: String, checked: Boolean, enabled: Boolean = true, onChecked: (Boolean) -> Unit) {
    Switch(
        checked, onChecked, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
        colors = SwitchDefaults.colors(checkedTrackColor = LocalAccent.current, checkedThumbColor = Background),
    )
}


private val TimerState.label: Int
    get() = when (this) {
        TimerState.Starting -> R.string.timer_starting
        TimerState.Running -> R.string.timer_running
        else -> R.string.timer_stopped
    }

private val TimerState.failure: Int?
    get() = when (this) {
        TimerState.AccessRequired -> R.string.timer_access_lost
        TimerState.StartFailed -> R.string.timer_start_failed
        TimerState.OverlayFailed -> R.string.timer_overlay_failed
        TimerState.MonitoringFailed -> R.string.timer_monitoring_failed
        else -> null
    }
