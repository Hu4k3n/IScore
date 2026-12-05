package com.reelcounter.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.reelcounter.ReelCounterApp
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class CatchUpWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if ((applicationContext as ReelCounterApp).repository.refresh(reloadApps = true)) Result.success()
        else Result.retry()

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "usage-catch-up", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CatchUpWorker>(1, TimeUnit.HOURS).build(),
            )
        }
    }
}

class PackageRemovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_FULLY_REMOVED) return
        val id = intent.data?.schemeSpecificPart ?: return
        val pending = goAsync()
        val app = context.applicationContext as ReelCounterApp
        app.scope.launch {
            try {
                app.repository.packageRemoved(id)
            } finally {
                pending.finish()
            }
        }
    }
}
