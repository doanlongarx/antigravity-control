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
        val s = app.prefs.settings.value

        return runCatching {
            // Always auto-refresh live Google Antigravity + Gemini model catalog in the background
            runCatching {
                val onlinePc = s.pairedComputers.firstOrNull { it.isOnline }
                app.modelCatalogManager.refreshAll(onlinePc)
            }

            if (s.isDriveSignedIn()) {
                app.driveSyncManager.syncAll()
                // Background 4G/Wi-Fi check: notify if a PC Worked turn finished while app was closed!
                runCatching {
                    val liveSessions = app.driveSyncManager.pullNativeLiveSessions()
                    val now = System.currentTimeMillis()
                    liveSessions.forEach { sess ->
                        val lastAsst = sess.messages.lastOrNull { it.role == "assistant" } ?: return@forEach
                        val recent = (now - lastAsst.timestampMs) <= 20 * 60_000L
                        val hasWorked = lastAsst.workedDurationMs > 0L || lastAsst.toolCalls.isNotEmpty() || lastAsst.stepsTotal > 0
                        if (recent && hasWorked && lastAsst.text.isNotBlank()) {
                            NotificationHelper.notifyWorkedCompleted(
                                context = applicationContext,
                                threadId = sess.id,
                                messageId = lastAsst.id,
                                projectName = sess.projectName,
                                threadTitle = sess.title,
                                rawMarkdown = lastAsst.text,
                                workedDurationMs = lastAsst.workedDurationMs,
                                stepsDone = lastAsst.stepsDone,
                                stepsTotal = lastAsst.stepsTotal,
                                toolSummaries = lastAsst.toolCalls.map { it.summary },
                                redactOnLockScreen = s.redactLockScreenNotifications
                            )
                        }
                    }
                }
            }
            runCatching {
                app.appUpdateManager.cleanupObsoleteApkCache(com.antigravity.control.BuildConfig.VERSION_NAME)
                if (s.githubRepo.isNotBlank()) {
                    val latest = app.appUpdateManager.fetchLatestRelease(s.githubRepo, s.githubToken)
                    if (latest != null && AppUpdateManager.isNewerVersion(latest.versionName, com.antigravity.control.BuildConfig.VERSION_NAME)) {
                        NotificationHelper.notifyUpdateAvailable(
                            context = applicationContext,
                            versionName = latest.versionName,
                            tagName = latest.tagName,
                            title = latest.title,
                            changelog = latest.changelog
                        )
                    }
                }
                if (s.cloudFirstMinimalStorage) {
                    app.workspaceStorage.enforceCacheBudget(s.maxLocalCacheMb)
                }
            }
            val pcSynced = if (s.lastQuotaPcHost.isNotBlank()) {
                app.quotaRepository.fetchFromHost(s.lastQuotaPcHost, s.lastQuotaPcPort).isSuccess
            } else false
            if (!pcSynced && s.isDriveSignedIn()) {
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
