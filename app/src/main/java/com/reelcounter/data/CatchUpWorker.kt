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
import android.database.sqlite.SQLiteDatabaseLockedException
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class CatchUpWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = (applicationContext as ReelCounterApp).repository
        val outcome = try {
            repository.refresh(reloadApps = true)
        } catch (_: SQLiteDatabaseLockedException) {
            return Result.retry()
        }
        if (outcome == RefreshResult.AccessLost || outcome == RefreshResult.Disabled) {
            repository.reconcileCatchUp()
        }
        return if (outcome == RefreshResult.Retry) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "usage-catch-up"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CatchUpWorker>(1, TimeUnit.HOURS).build(),
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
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
