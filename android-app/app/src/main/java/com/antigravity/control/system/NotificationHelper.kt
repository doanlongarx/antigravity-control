package com.antigravity.control.system

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.antigravity.control.MainActivity
import com.antigravity.control.R
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.quota.QuotaRepository

object NotificationHelper {

    const val CHANNEL_NEEDS_YOU = "antigravity_needs_you"
    const val CHANNEL_FINISHED = "antigravity_finished_runs"
    const val CHANNEL_QUOTA_PINNED = "antigravity_quota_pinned"
    const val PINNED_QUOTA_NOTIF_ID = 94810
    const val GROUP_KEY = "com.antigravity.control.AGENT_UPDATES"
    const val KEY_DIRECT_REPLY = "key_direct_reply_text"
    const val EXTRA_THREAD_ID = "extra_thread_id"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val needsYou = NotificationChannel(
            CHANNEL_NEEDS_YOU,
            context.getString(R.string.channel_needs_you_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.channel_needs_you_desc)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
        }

        val finished = NotificationChannel(
            CHANNEL_FINISHED,
            context.getString(R.string.channel_finished_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.channel_finished_desc)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
        }

        val quotaPinned = NotificationChannel(
            CHANNEL_QUOTA_PINNED,
            "Ghim Antigravity Quota",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Hiển thị liên tục hạn mức Gemini 5h & Weekly trên thanh thông báo"
            setShowBadge(false)
        }

        nm.createNotificationChannel(needsYou)
        nm.createNotificationChannel(finished)
        nm.createNotificationChannel(quotaPinned)
    }

    fun updatePinnedQuota(
        context: Context,
        accounts: List<QuotaAccount>,
        showClaude: Boolean = false
    ) {
        if (!canPost(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = android.net.Uri.parse("antigravity://open?action=quota")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            context,
            PINNED_QUOTA_NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshIntent = Intent(context, QuotaWidgetProvider::class.java).apply {
            action = QuotaWidgetProvider.ACTION_REFRESH_QUOTA
        }
        val refreshPi = PendingIntent.getBroadcast(
            context,
            PINNED_QUOTA_NOTIF_ID + 1,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val summaryLine = if (accounts.isEmpty()) {
            "Chưa có dữ liệu Quota — Chạm để đồng bộ"
        } else {
            val top = accounts.first()
            val h = top.gemini5h?.let { "5h ${it.percentLeft}%" } ?: ""
            val w = top.geminiWeekly?.let { "Tuần ${it.percentLeft}%" } ?: ""
            "${top.email.substringBefore('@')}: ${listOf(h, w).filter { it.isNotBlank() }.joinToString(" · ")} (+${(accounts.size - 1).coerceAtLeast(0)} TK)"
        }

        val inbox = NotificationCompat.InboxStyle().setBigContentTitle("⚡ Antigravity Quota (${accounts.size} tài khoản)")
        accounts.take(6).forEach { acc ->
            val g5 = acc.gemini5h?.let {
                val cd = QuotaRepository.formatLiveCountdown(it.resetIso, it.resetText)
                "5h:${it.percentLeft}%${if (cd.isNotBlank()) " ($cd)" else ""}"
            } ?: ""
            val gw = acc.geminiWeekly?.let {
                val cd = QuotaRepository.formatLiveCountdown(it.resetIso, it.resetText)
                "W:${it.percentLeft}%${if (cd.isNotBlank()) " ($cd)" else ""}"
            } ?: ""
            val claude = if (showClaude && acc.claudeWeekly != null) " | Claude:${acc.claudeWeekly.percentLeft}%" else ""
            inbox.addLine("${acc.email.substringBefore('@')} — ${listOf(g5, gw).filter { it.isNotBlank() }.joinToString(" · ")}$claude")
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_QUOTA_PINNED)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Antigravity Quota")
            .setContentText(summaryLine)
            .setStyle(inbox)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(R.drawable.ic_tile_antigravity, "Làm mới", refreshPi)
            .build()

        NotificationManagerCompat.from(context).notify(PINNED_QUOTA_NOTIF_ID, notif)
    }

    fun cancelPinnedQuota(context: Context) {
        NotificationManagerCompat.from(context).cancel(PINNED_QUOTA_NOTIF_ID)
    }

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun notifyNeedsYou(
        context: Context,
        threadId: String,
        title: String,
        summary: String,
        redactOnLockScreen: Boolean
    ) {
        if (!canPost(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_THREAD_ID, threadId)
        }
        val contentPi = PendingIntent.getActivity(
            context,
            threadId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val remoteInput = RemoteInput.Builder(KEY_DIRECT_REPLY)
            .setLabel("Trả lời nhanh hoặc duyệt…")
            .build()

        val replyIntent = Intent(context, DirectReplyReceiver::class.java).apply {
            putExtra(EXTRA_THREAD_ID, threadId)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPi = PendingIntent.getBroadcast(context, threadId.hashCode() + 1, replyIntent, replyFlags)

        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_tile_antigravity,
            "Trả lời nhanh",
            replyPi
        ).addRemoteInput(remoteInput).build()

        val publicFallback = NotificationCompat.Builder(context, CHANNEL_NEEDS_YOU)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Antigravity Control")
            .setContentText("Có tác vụ đang chờ bạn xác nhận")
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_NEEDS_YOU)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Cần bạn duyệt: $title")
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setGroup(GROUP_KEY)
            .addAction(replyAction)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (redactOnLockScreen) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicFallback)
        }

        NotificationManagerCompat.from(context).notify(threadId.hashCode(), builder.build())
    }

    fun notifyFinished(
        context: Context,
        threadId: String,
        title: String,
        summary: String,
        redactOnLockScreen: Boolean
    ) {
        if (!canPost(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_THREAD_ID, threadId)
        }
        val contentPi = PendingIntent.getActivity(
            context,
            threadId.hashCode() + 2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val publicFallback = NotificationCompat.Builder(context, CHANNEL_FINISHED)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Antigravity Control")
            .setContentText("Một tác vụ AI vừa hoàn tất")
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_FINISHED)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Hoàn tất: $title")
            .setContentText(summary)
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setGroup(GROUP_KEY)

        if (redactOnLockScreen) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicFallback)
        }

        NotificationManagerCompat.from(context).notify(threadId.hashCode() + 100, builder.build())
    }
}
