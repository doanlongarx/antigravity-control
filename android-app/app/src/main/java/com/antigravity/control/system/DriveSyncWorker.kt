package com.antigravity.control.system

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.antigravity.control.AntigravityApp
import java.util.concurrent.TimeUnit

class DriveSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? AntigravityApp ?: return Result.success()
        if (!app.prefs.settings.value.isDriveSignedIn()) return Result.success()

        return runCatching {
            app.driveSyncManager.syncAll()
            val s = app.prefs.settings.value
            val pcSynced = if (s.lastQuotaPcHost.isNotBlank()) {
                app.quotaRepository.fetchFromHost(s.lastQuotaPcHost, s.lastQuotaPcPort).isSuccess
            } else false
            if (!pcSynced) {
                app.quotaRepository.fetchFromGoogleDrive()
            }
            QuotaWidgetProvider.updateAllWidgets(applicationContext)
            if (s.pinQuotaNotification) {
                NotificationHelper.updatePinnedQuota(
                    applicationContext,
                    app.quotaRepository.accounts.value,
                    s.showClaudeQuota
                )
            }
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "antigravity_periodic_drive_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<DriveSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
