package com.reelcounter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.reelcounter.data.AppPreference
import com.reelcounter.data.hasUsageAccess
import com.reelcounter.timer.TimerService
import com.reelcounter.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val repository get() = (application as ReelCounterApp).repository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                repository.refresh(reloadApps = true)
                while (isActive) {
                    delay(10_000)
                    repository.refresh()
                }
            }
        }
        setContent { ReelCounter() }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ReelCounter() {
        val dashboard by repository.dashboard.collectAsStateWithLifecycle()
        val running by TimerService.running.collectAsStateWithLifecycle()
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
        LaunchedEffect(message) {
            message?.let { snackbar.showSnackbar(it); message = null }
        }

        val usageSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (hasUsageAccess()) {
                lifecycleScope.launch { repository.setAnalytics(true, importRecent); importRecent = false }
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
                overlayGrant = Settings.canDrawOverlays(this@MainActivity)
                if (!overlayGrant || !hasUsageAccess()) TimerService.stop(this@MainActivity)
            }
        }

        fun enableAnalytics() {
            if (hasUsageAccess()) {
                lifecycleScope.launch { repository.setAnalytics(true, importRecent); importRecent = false }
            } else {
                try {
                    usageSettings.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (_: android.content.ActivityNotFoundException) {
                    message = "Usage Access settings are unavailable on this device."
                }
            }
        }

        fun update(id: String, edit: (AppPreference) -> AppPreference) {
            lifecycleScope.launch { repository.edit(id, edit) }
        }

        fun editTimer(id: String, selected: Boolean) {
            update(id) { it.copy(timer = selected) }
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
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Reel", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                    Text("Counter", color = LocalAccent.current, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                }
                            } else {
                                val title = when {
                                    detail != null -> "App detail"
                                    route == Subpage.Score -> "Brain Score"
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
                            dashboard, id, onEdit = { update(id, it) }, onTimer = { editTimer(id, it) },
                            initialDay = appDetailDay?.let(LocalDate::ofEpochDay),
                            onScoreRule = { edit ->
                                lifecycleScope.launch {
                                    repository.editScoreSettings { settings ->
                                        settings.copy(overrides = settings.overrides + (id to edit(settings.rule(id))))
                                    }
                                }
                            },
                        )
                        route == Subpage.Score -> ScoreDetail(dashboard, currentDay) { openApp(it, currentDay) }
                        route == Subpage.Timer -> TimerSettings(
                            dashboard, running, overlayGrant,
                            onEdit = ::editTimer,
                            onApp = { openApp(it) },
                            onOverlay = { showOverlayHelp = true },
                            onSetup = { route = null; tab = Tab.Settings },
                            onCorner = { corner -> lifecycleScope.launch { repository.setCorner(corner) } },
                            onStart = {
                                try {
                                    TimerService.start(this@MainActivity)
                                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                        enableNotifications = true
                                    }
                                } catch (_: IllegalStateException) {
                                    message = "Android could not start the timer. Try again while iScore is open."
                                } catch (_: SecurityException) {
                                    message = "Android denied permission to start the timer."
                                }
                            },
                            onStop = { TimerService.stop(this@MainActivity) },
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
                            dashboard, running, importRecent,
                            onImport = { importRecent = it },
                            onEnable = ::enableAnalytics,
                            onPause = {
                                TimerService.stop(this@MainActivity)
                                lifecycleScope.launch { repository.setAnalytics(false) }
                            },
                            onTimer = { route = Subpage.Timer },
                            onDelete = { showDelete = true },
                            onScoreEdit = { edit -> lifecycleScope.launch { repository.editScoreSettings(edit) } },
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
                text = { Text("Allow notifications to use the Stop timer action without reopening iScore. You can also stop it in Settings.") },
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
                        TimerService.stop(this@MainActivity)
                        lifecycleScope.launch {
                            repository.deleteHistory()
                            selectedDay = null
                            message = "Usage history deleted."
                        }
                    }) { Text("Delete history", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

private enum class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Today("Today", Icons.Default.Home),
    Trends("Trends", Icons.Default.DateRange),
    Settings("Settings", Icons.Default.Settings),
}

private enum class Subpage { Score, Timer }
