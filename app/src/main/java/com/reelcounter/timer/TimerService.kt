package com.reelcounter.timer

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.reelcounter.MainActivity
import com.reelcounter.R
import com.reelcounter.ReelCounterApp
import com.reelcounter.data.hasUsageAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class TimerState {
    Stopped, Starting, Running, AccessRequired, StartFailed, OverlayFailed, MonitoringFailed,
}

class TimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository get() = (application as ReelCounterApp).repository
    private val overlay by lazy { TimerOverlay(this) { finish(TimerState.OverlayFailed) } }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private var monitor: Job? = null
    private var started = false
    private var terminalState: TimerState? = null
    private var receiverRegistered = false
    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private val permissionsChanged = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch {
            if (terminalState != null) return@launch
            monitorSafely {
                if (!hasUsageAccess()) repository.timerStatus()
                restartPolling()
            }
        }
    }

    private val screenChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = restartPolling()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            finish(TimerState.Stopped)
            return START_NOT_STICKY
        }
        if (started || terminalState != null) return START_NOT_STICKY
        if (!allowed()) {
            finish(TimerState.AccessRequired)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, 11, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
            started = true
            ContextCompat.registerReceiver(this, screenChanges, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
            appOps.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, packageName, permissionsChanged)
            appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionsChanged)
            scope.launch {
                repository.timerRevision.collect { restartPolling() }
            }
        } catch (_: SecurityException) {
            finish(TimerState.StartFailed)
        } catch (_: IllegalStateException) {
            finish(TimerState.StartFailed)
        }
        return START_NOT_STICKY
    }

    private fun allowed() = hasUsageAccess() && Settings.canDrawOverlays(this)
    private fun awake() = power.isInteractive && !keyguard.isKeyguardLocked

    private fun restartPolling() {
        if (terminalState != null) return
        monitor?.cancel()
        monitor = scope.launch { monitorSafely { poll() } }
    }

    private suspend fun monitorSafely(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            finish(TimerState.MonitoringFailed)
        }
    }

    private suspend fun poll() {
        if (!allowed()) {
            finish(TimerState.AccessRequired)
            return
        }
        // Validate consent even while locked. Read OS events only when the device can show the chip.
        if (!awake()) {
            if (!render(null, 0)) return
            if (repository.timerStatus()) stateFlow.value = TimerState.Running
            else finish(TimerState.Stopped)
            return
        }
        while (currentCoroutineContext().isActive) {
            if (!allowed()) {
                finish(TimerState.AccessRequired)
                return
            }
            if (!awake()) {
                render(null, 0)
                return
            }
            val frame = repository.timerFrame()
            if (!allowed()) {
                finish(TimerState.AccessRequired)
                return
            }
            if (!awake()) {
                render(null, 0)
                return
            }
            if (frame.revision == repository.timerRevision.value) {
                if (!frame.permitted) {
                    finish(TimerState.Stopped)
                    return
                }
                if (!render(frame.elapsedToday, frame.corner)) return
                stateFlow.value = TimerState.Running
            }
            delay(1_000)
        }
    }

    private fun render(elapsed: Long?, corner: Int): Boolean = try {
        if (elapsed == null) overlay.hide() else overlay.show(elapsed, corner)
        true
    } catch (_: RuntimeException) {
        finish(TimerState.OverlayFailed)
        false
    }

    private fun finish(state: TimerState) {
        if (terminalState != null) return
        terminalState = state
        monitor?.cancel()
        stopSelf()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("floating_timer", "Floating timer", NotificationManager.IMPORTANCE_LOW))
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getService(this, 0, Intent(this, TimerService::class.java).setAction(ACTION_STOP), immutable)
        return Notification.Builder(this, "floating_timer")
            .setSmallIcon(R.drawable.ic_timer_notification)
            .setContentTitle("${getString(R.string.app_name)} floating timer")
            .setContentText("Monitoring the apps you selected")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop timer", stop).build())
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        if (receiverRegistered) {
            unregisterReceiver(screenChanges)
            appOps.stopWatchingMode(permissionsChanged)
        }
        try {
            overlay.hide()
        } catch (_: RuntimeException) {
            terminalState = TimerState.OverlayFailed
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stateFlow.value = terminalState ?: TimerState.Stopped
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "com.reelcounter.START_TIMER"
        private const val ACTION_STOP = "com.reelcounter.STOP_TIMER"
        private val stateFlow = MutableStateFlow(TimerState.Stopped)
        internal val state = stateFlow.asStateFlow()

        internal fun start(context: Context) {
            if (stateFlow.value == TimerState.Starting || stateFlow.value == TimerState.Running) return
            stateFlow.value = TimerState.Starting
            try {
                ContextCompat.startForegroundService(
                    context, Intent(context, TimerService::class.java).setAction(ACTION_START),
                )
            } catch (_: IllegalStateException) {
                stateFlow.value = TimerState.StartFailed
            } catch (_: SecurityException) {
                stateFlow.value = TimerState.AccessRequired
            }
        }

        fun stop(context: Context): Boolean {
            val service = Intent(context, TimerService::class.java)
            return context.stopService(service)
        }
    }
}
