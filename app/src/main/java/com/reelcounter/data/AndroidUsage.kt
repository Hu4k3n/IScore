package com.reelcounter.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import com.reelcounter.analytics.Signal
import com.reelcounter.analytics.UsageEvent
import java.text.Collator

data class InstalledApp(val packageId: String, val label: String, val icon: Drawable?, val firstInstall: Long)

@Suppress("DEPRECATION")
fun Context.hasUsageAccess(): Boolean {
    val manager = getSystemService(AppOpsManager::class.java)
    val mode = if (Build.VERSION.SDK_INT >= 36) {
        manager.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
    } else {
        manager.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
    }
    return mode == AppOpsManager.MODE_ALLOWED
}

class AndroidUsage(private val context: Context) {
    private val manager = context.getSystemService(UsageStatsManager::class.java)

    fun installedApps(): List<InstalledApp> {
        val pm = context.packageManager
        val home = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
        ).map { it.activityInfo.packageName }.toSet()
        val excluded = home + setOf(
            context.packageName, "android", "com.android.systemui", "com.android.settings",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller",
        )
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val collator = Collator.getInstance()
        return pm.queryIntentActivities(launcher, 0).map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName !in excluded }
            .mapNotNull { app ->
                try {
                    val info = pm.getPackageInfo(app.packageName, 0)
                    InstalledApp(app.packageName, app.loadLabel(pm).toString(), app.loadIcon(pm), info.firstInstallTime)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            }.sortedWith { first, second -> collator.compare(first.label, second.label) }
    }

    fun events(start: Long, end: Long): List<UsageEvent>? {
        if (start >= end) return emptyList()
        if (!context.hasUsageAccess()) return null
        val events = try {
            manager.queryEvents(start, end)
        } catch (_: SecurityException) {
            null
        } ?: return null
        return buildList {
            val event = UsageEvents.Event()
            while (events.getNextEvent(event)) {
                val signal = when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> Signal.Resume
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> Signal.Pause
                    UsageEvents.Event.SCREEN_INTERACTIVE -> Signal.ScreenOn
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> Signal.ScreenOff
                    UsageEvents.Event.KEYGUARD_SHOWN -> Signal.Lock
                    UsageEvents.Event.KEYGUARD_HIDDEN -> Signal.Unlock
                    UsageEvents.Event.DEVICE_STARTUP, UsageEvents.Event.DEVICE_SHUTDOWN -> Signal.Boundary
                    else -> continue
                }
                add(UsageEvent(event.timeStamp, signal, event.packageName.orEmpty(), event.className.orEmpty()))
            }
        }
    }
}
