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
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.reelcounter.MainActivity
import com.reelcounter.R
import com.reelcounter.ReelCounterApp
import com.reelcounter.analytics.Visit
import com.reelcounter.data.hasUsageAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

class TimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository get() = (application as ReelCounterApp).repository
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private var monitor: Job? = null
    private var ticker: Job? = null
    private var chip: TextView? = null
    private var anchor: Anchor? = null
    private var started = false
    private var receiverRegistered = false
    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private val permissionsChanged = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch {
            if (!hasUsageAccess()) repository.timerStatus()
            restartPolling()
        }
    }

    private data class Anchor(val visit: Visit, val corner: Int)

    private val screenChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = restartPolling()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        if (!hasUsageAccess() || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, 11, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        } catch (_: IllegalStateException) {
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        serviceRunning.value = true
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
        return START_NOT_STICKY
    }

    private fun allowed() = hasUsageAccess() && Settings.canDrawOverlays(this)
    private fun awake() = power.isInteractive && !keyguard.isKeyguardLocked

    private fun restartPolling() {
        monitor?.cancel()
        hide()
        if (!allowed()) {
            stopSelf()
            return
        }
        monitor = scope.launch {
            // Validate consent once even if the phone is locked. Poll UsageEvents
            // only while the device can show the timer.
            if (!awake()) {
                val status = repository.timerStatus()
                if (!status) stopSelf()
                return@launch
            }
            while (isActive) {
                if (!allowed()) {
                    stopSelf()
                    break
                }
                if (!awake()) {
                    hide()
                    break
                }
                val frame = repository.timerFrame()
                if (!frame.permitted || !allowed()) {
                    stopSelf()
                    break
                }
                if (frame.revision == repository.timerRevision.value && awake() && frame.visit != null) {
                    show(frame.visit, frame.corner)
                } else {
                    hide()
                }
                delay(1000)
            }
        }
    }

    private fun show(visit: Visit, corner: Int) {
        if (anchor?.visit == visit && anchor?.corner == corner) return
        hide()
        val start = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - visit.start).coerceAtLeast(0)
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(14f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(11), dp(6), dp(11), dp(6))
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = GradientDrawable().apply {
                setColor(0xFF141D23.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF78E5E6.toInt())
            }
            text = timerText(start)
        }
        try {
            windows.addView(view, layout(corner))
        } catch (_: SecurityException) {
            return
        } catch (_: WindowManager.BadTokenException) {
            return
        }
        chip = view
        anchor = Anchor(visit, corner)
        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                if (!allowed() || !awake()) {
                    hide()
                    if (!allowed()) stopSelf()
                    break
                }
                view.text = timerText(start)
            }
        }
    }

    private fun timerText(start: Long): String {
        val seconds = ((SystemClock.elapsedRealtime() - start) / 1000).coerceAtLeast(0)
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun layout(corner: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        val top = corner < 2
        val left = corner % 2 == 0
        // Settings name physical corners, so the position is independent of locale.
        @Suppress("RtlHardcoded")
        val horizontal = if (left) Gravity.LEFT else Gravity.RIGHT
        gravity = (if (top) Gravity.TOP else Gravity.BOTTOM) or horizontal
        x = dp(12)
        y = dp(12)
        if (Build.VERSION.SDK_INT >= 31) {
            alpha = minOf(.79f, getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun hide() {
        ticker?.cancel()
        ticker = null
        chip?.let { if (it.isAttachedToWindow) windows.removeViewImmediate(it) }
        chip = null
        anchor = null
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("floating_timer", "Floating timer", NotificationManager.IMPORTANCE_LOW))
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getService(this, 0, Intent(this, TimerService::class.java).setAction(ACTION_STOP), immutable)
        return Notification.Builder(this, "floating_timer")
            .setSmallIcon(R.drawable.ic_timer_notification)
            .setContentTitle("IScore floating timer")
            .setContentText("Monitoring the apps you selected")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop timer", stop).build())
            .build()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(screenChanges)
            appOps.stopWatchingMode(permissionsChanged)
        }
        scope.cancel()
        hide()
        serviceRunning.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "com.reelcounter.START_TIMER"
        private const val ACTION_STOP = "com.reelcounter.STOP_TIMER"
        private val serviceRunning = MutableStateFlow(false)
        val running = serviceRunning.asStateFlow()

        fun start(context: Context) = ContextCompat.startForegroundService(
            context, Intent(context, TimerService::class.java).setAction(ACTION_START),
        )

        fun stop(context: Context): Boolean {
            val service = Intent(context, TimerService::class.java)
            return context.stopService(service)
        }
    }
}
