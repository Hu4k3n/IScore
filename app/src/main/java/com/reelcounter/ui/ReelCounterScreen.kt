package com.reelcounter.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reelcounter.MainActivity
import com.reelcounter.R
import com.reelcounter.data.hasUsageAccess
import com.reelcounter.timer.TimerState
import com.reelcounter.timer.TimerService
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainActivity.ReelCounterScreen(model: ReelViewModel) {
    val dashboard by model.dashboard.collectAsStateWithLifecycle()
    val timerState by TimerService.state.collectAsStateWithLifecycle()
    val historyPending by model.historyChangePending.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var appDetailDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var route by rememberSaveable { mutableStateOf<Subpage?>(null) }
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var importRecent by rememberSaveable { mutableStateOf(false) }
    var overlayGrant by remember { mutableStateOf(Settings.canDrawOverlays(this)) }
    var enableNotifications by rememberSaveable { mutableStateOf(false) }
    var showOverlayHelp by rememberSaveable { mutableStateOf(false) }
    var showDelete by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.notices.collect { notice ->
            if (notice == ReelNotice.HistoryDeleted) selectedDay = null
            snackbar.showSnackbar(getString(notice.message))
        }
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); message = null }
    }

    val usageSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (hasUsageAccess()) {
            model.enableAnalytics(importRecent)
            importRecent = false
        } else {
            message = "Usage Access is required to collect app activity."
        }
    }
    val overlaySettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        overlayGrant = Settings.canDrawOverlays(this)
    }
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) message = "Timer notification enabled."
    }
    val activityState by lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(activityState) {
        if (activityState.isAtLeast(Lifecycle.State.RESUMED)) {
            overlayGrant = Settings.canDrawOverlays(this@ReelCounterScreen)
            if (!overlayGrant || !hasUsageAccess()) TimerService.stop(this@ReelCounterScreen)
        }
    }

    fun enableAnalytics() {
        if (hasUsageAccess()) {
            model.enableAnalytics(importRecent)
            importRecent = false
        } else {
            try {
                usageSettings.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: android.content.ActivityNotFoundException) {
                message = "Usage Access settings are unavailable on this device."
            }
        }
    }

    fun editTimer(id: String, selected: Boolean) {
        model.setTimerSelected(id, selected)
        if (selected && !overlayGrant) showOverlayHelp = true
    }

    fun back() {
        if (detail != null) detail = null else route = null
    }

    fun openApp(id: String, day: LocalDate? = null) {
        appDetailDay = day?.takeUnless { it == dashboard.today }?.toEpochDay()
        detail = id
    }

    val drillDown = detail != null || route != null
    BackHandler(drillDown) { back() }
    val currentDay = selectedDay?.let(LocalDate::ofEpochDay)?.coerceIn(dashboard.firstDay, dashboard.today) ?: dashboard.today
    val tier = dashboard.brainScore(dashboard.today)?.tier

    ReelTheme(tier) {
        Scaffold(
            containerColor = Background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = {
                        if (!drillDown && tab == Tab.Today) {
                            Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
                        } else {
                            val title = when {
                                detail != null -> "App detail"
                                route == Subpage.Score -> stringResource(R.string.score_name)
                                route == Subpage.Timer -> "Floating timer"
                                else -> tab.label
                            }
                            Text(title)
                        }
                    },
                    navigationIcon = {
                        if (drillDown) IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Background, titleContentColor = Ink),
                )
            },
            bottomBar = {
                if (!drillDown) NavigationBar(containerColor = Panel, tonalElevation = 0.dp) {
                    val accent = LocalAccent.current
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(item.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = accent, selectedTextColor = accent,
                                indicatorColor = accent.copy(alpha = .13f), unselectedTextColor = Quiet, unselectedIconColor = Quiet,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                val id = detail
                when {
                    id != null -> AppDetail(
                        dashboard, id,
                        onGoal = { model.setAppGoal(id, it) },
                        onCategory = { model.setAppCategory(id, it) },
                        onTimer = { editTimer(id, it) },
                        initialDay = appDetailDay?.let(LocalDate::ofEpochDay),
                        onScoringCategory = { model.setScoringCategory(id, it) },
                        onAppUse = { model.setAppUse(id, it) },
                    )
                    route == Subpage.Score -> ScoreDetail(dashboard, currentDay) { openApp(it, currentDay) }
                    route == Subpage.Timer -> TimerSettings(
                        dashboard, timerState, overlayGrant,
                        onEdit = ::editTimer,
                        onApp = { openApp(it) },
                        onOverlay = { showOverlayHelp = true },
                        onSetup = { route = null; tab = Tab.Settings },
                        onCorner = model::setTimerCorner,
                        onStart = {
                            TimerService.start(this@ReelCounterScreen)
                            if (TimerService.state.value == TimerState.Starting && Build.VERSION.SDK_INT >= 33 &&
                                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                enableNotifications = true
                            }
                        },
                        onStop = { TimerService.stop(this@ReelCounterScreen) },
                    )
                    tab == Tab.Today -> Today(
                        dashboard, currentDay,
                        onDate = { selectedDay = it.takeUnless { date -> date == dashboard.today }?.toEpochDay() },
                        onScore = { route = Subpage.Score },
                        onApp = { openApp(it, currentDay) },
                        onSetup = { tab = Tab.Settings },
                    )
                    tab == Tab.Trends -> Trends(dashboard, ::openApp)
                    else -> SettingsScreen(
                        dashboard, timerState, importRecent, historyPending,
                        onImport = { importRecent = it },
                        onEnable = ::enableAnalytics,
                        onPause = {
                            TimerService.stop(this@ReelCounterScreen)
                            model.pauseAnalytics()
                        },
                        onTimer = { route = Subpage.Timer },
                        onDelete = { showDelete = true },
                        onDailyBudget = model::setDailyBudget,
                        onIncludeWork = model::setIncludeWork,
                        onGlobalPenalty = model::setGlobalPenalty,
                    )
                }
            }
        }

        if (showOverlayHelp) AlertDialog(
            onDismissRequest = { showOverlayHelp = false },
            title = { Text("Display over other apps") },
            text = { Text("Android requires this permission to place the visit timer over the apps you select. You can use analytics without granting it.") },
            confirmButton = {
                TextButton(onClick = {
                    showOverlayHelp = false
                    try {
                        overlaySettings.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()))
                    } catch (_: android.content.ActivityNotFoundException) {
                        message = "Overlay settings are unavailable on this device."
                    }
                }) { Text("Open Android settings") }
            },
            dismissButton = { TextButton(onClick = { showOverlayHelp = false }) { Text("Later") } },
        )
        if (enableNotifications && Build.VERSION.SDK_INT >= 33) AlertDialog(
            onDismissRequest = { enableNotifications = false },
            title = { Text("Stop timer from notifications") },
            text = {
                Text("Allow notifications to use the Stop timer action without reopening ${stringResource(R.string.app_name)}. You can also stop it in Settings.")
            },
            confirmButton = {
                TextButton(onClick = {
                    enableNotifications = false
                    notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text("Allow notifications") }
            },
            dismissButton = { TextButton(onClick = { enableNotifications = false }) { Text("Later") } },
        )
        if (showDelete) AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete usage history?") },
            text = { Text("This clears recorded activity and scores from this device. Your app preferences will be kept.") },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    TimerService.stop(this@ReelCounterScreen)
                    model.deleteHistory()
                }) { Text("Delete history", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
        )
    }
}


private enum class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Today("Today", Icons.Default.Home),
    Trends("Trends", Icons.Default.DateRange),
    Settings("Settings", Icons.Default.Settings),
}

private enum class Subpage { Score, Timer }
