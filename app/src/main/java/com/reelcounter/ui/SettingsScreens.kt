package com.reelcounter.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reelcounter.data.Dashboard

@Composable
internal fun SettingsScreen(
    data: Dashboard,
    running: Boolean,
    importRecent: Boolean,
    onImport: (Boolean) -> Unit,
    onEnable: () -> Unit,
    onPause: () -> Unit,
    onTimer: () -> Unit,
    onDelete: () -> Unit,
) {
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
                Text("IScore uses Android’s activity history to measure foreground use. Your activity and preferences stay on this device.", color = Quiet)
                if (data.enabled) {
                    OutlinedButton(onClick = onPause) { Text("Pause analytics") }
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
                    Button(onClick = onEnable) { Text(if (data.access) "Enable analytics" else "Grant Usage Access") }
                }
            }
        }
        item {
            CardPanel(onClick = onTimer) {
                Section("Floating timer", if (running) "Running" else "Stopped")
                Text("Choose which apps show a timer for the current visit.", color = Quiet)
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
                OutlinedButton(onClick = onDelete) {
                    Text("Delete usage history", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
internal fun TimerSettings(
    data: Dashboard,
    running: Boolean,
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

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            CardPanel {
                Section(if (running) "Timer running" else "Timer stopped")
                Text("The timer starts over each time you return to a selected app.", color = Quiet)
                if (!data.enabled || !data.access) {
                    Caption(if (!data.access) "Usage Access required" else "Analytics must be enabled")
                    TextButton(onClick = onSetup) { Text("Open analytics settings") }
                }
                if (!overlay && selected > 0) {
                    Caption("Overlay permission required")
                    TextButton(onClick = onOverlay) { Text("Grant overlay permission") }
                }
                if (running) {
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
                Section("Timer position")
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
        if (data.apps.isEmpty()) item { Text("No eligible apps found.", color = Quiet) }
        items(data.apps, key = { it.packageId }) { app ->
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

