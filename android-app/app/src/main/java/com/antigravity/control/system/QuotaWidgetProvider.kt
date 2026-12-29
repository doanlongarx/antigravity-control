package com.antigravity.control.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.antigravity.control.AntigravityApp
import com.antigravity.control.MainActivity
import com.antigravity.control.R
import com.antigravity.control.data.quota.QuotaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Native Android 8.0+ Home Screen Widget displaying live multi-account Antigravity Quota
 * (Gemini 5h & Weekly % + live reset countdown).
 */
class QuotaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAllWidgets(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH_QUOTA) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val app = context.applicationContext as? AntigravityApp
                    if (app != null) {
                        val s = app.prefs.settings.value
                        val syncedFromPc = if (s.lastQuotaPcHost.isNotBlank()) {
                            app.quotaRepository.fetchFromHost(s.lastQuotaPcHost, s.lastQuotaPcPort).isSuccess
                        } else false
                        if (!syncedFromPc && s.isDriveSignedIn()) {
                            app.quotaRepository.fetchFromGoogleDrive()
                        }
                        if (s.pinQuotaNotification) {
                            NotificationHelper.updatePinnedQuota(
                                context,
                                app.quotaRepository.accounts.value,
                                s.showClaudeQuota
                            )
                        }
                    }
                    updateAllWidgets(context)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_QUOTA = "com.antigravity.control.ACTION_REFRESH_QUOTA_WIDGET"

        fun updateAllWidgets(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, QuotaWidgetProvider::class.java))
            if (ids.isEmpty()) return

            val app = context.applicationContext as? AntigravityApp
            val accounts = app?.quotaRepository?.accounts?.value.orEmpty()

            val bodyText = if (accounts.isEmpty()) {
                "Chưa có dữ liệu Quota.\nChạm để đồng bộ từ PC hoặc Google Drive."
            } else {
                accounts.take(4).joinToString("\n") { acc ->
                    val shortName = acc.email.substringBefore('@').take(16)
                    val g5 = acc.gemini5h?.let {
                        val cd = QuotaRepository.formatLiveCountdown(it.resetIso, it.resetText)
                        "5h:${it.percentLeft}%${if (cd.isNotBlank()) " ($cd)" else ""}"
                    } ?: ""
                    val gw = acc.geminiWeekly?.let { "W:${it.percentLeft}%" } ?: ""
                    "$shortName • ${listOf(g5, gw).filter { it.isNotBlank() }.joinToString(" · ")}"
                }
            }

            val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            val footerText = "Cập nhật lúc $timeStr • ${accounts.size} tài khoản"

            val openIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("antigravity://open?action=quota")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                701,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val refreshIntent = Intent(context, QuotaWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_QUOTA
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                702,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_quota).apply {
                    setTextViewText(R.id.widget_body, bodyText)
                    setTextViewText(R.id.widget_footer, footerText)
                    setOnClickPendingIntent(R.id.widget_root, openPi)
                    setOnClickPendingIntent(R.id.widget_refresh, refreshPi)
                }
                mgr.updateAppWidget(id, views)
            }
        }
    }
}
