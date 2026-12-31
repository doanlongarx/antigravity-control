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
    const val CHANNEL_WORKED_DONE = "antigravity_worked_done_v1"
    const val CHANNEL_QUOTA_PINNED = "antigravity_quota_pinned"
    const val CHANNEL_APP_UPDATE = "antigravity_app_update_v1"
    const val PINNED_QUOTA_NOTIF_ID = 94810
    const val APP_UPDATE_NOTIF_ID = 94811
    const val GROUP_KEY = "com.antigravity.control.AGENT_UPDATES"
    const val KEY_DIRECT_REPLY = "key_direct_reply_text"
    const val EXTRA_THREAD_ID = "extra_thread_id"
    private const val PREFS_NOTIFIED_WORKED = "agy_notified_worked_ids"
    private const val KEY_IDS_CSV = "ids_csv"
    private const val KEY_LAST_UPDATE_VERSION = "last_notified_update_version"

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

        val workedDone = NotificationChannel(
            CHANNEL_WORKED_DONE,
            "Hoàn thành lệnh Worked",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo ngay khi hoàn thành 1 lượt Worked trong dự án kèm tóm tắt nội dung đã làm"
            lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
            enableVibration(true)
        }

        val quotaPinned = NotificationChannel(
            CHANNEL_QUOTA_PINNED,
            "Ghim Antigravity Quota",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Hiển thị liên tục hạn mức Gemini 5h & Weekly trên thanh thông báo"
            setShowBadge(false)
        }

        val appUpdate = NotificationChannel(
            CHANNEL_APP_UPDATE,
            "Cập nhật ứng dụng",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo ngay khi phát hiện phiên bản Antigravity Control mới trên GitHub Releases"
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            enableVibration(true)
        }

        nm.createNotificationChannel(needsYou)
        nm.createNotificationChannel(finished)
        nm.createNotificationChannel(workedDone)
        nm.createNotificationChannel(quotaPinned)
        nm.createNotificationChannel(appUpdate)
    }

    @Synchronized
    fun isWorkedAlreadyNotified(context: Context, uniqueKey: String): Boolean {
        if (uniqueKey.isBlank()) return true
        val prefs = context.getSharedPreferences(PREFS_NOTIFIED_WORKED, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_IDS_CSV, "").orEmpty().split('|').filter { it.isNotBlank() }
        return uniqueKey in existing
    }

    @Synchronized
    fun markWorkedNotified(context: Context, uniqueKey: String) {
        if (uniqueKey.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NOTIFIED_WORKED, Context.MODE_PRIVATE)
        val list = prefs.getString(KEY_IDS_CSV, "").orEmpty()
            .split('|')
            .filter { it.isNotBlank() && it != uniqueKey }
            .toMutableList()
        list.add(uniqueKey)
        val capped = if (list.size > 100) list.takeLast(100) else list
        prefs.edit().putString(KEY_IDS_CSV, capped.joinToString("|")).apply()
    }

    /**
     * Converts a Markdown assistant reply into a crisp, readable Vietnamese/English plain-text summary
     * for Android notification collapsed preview + expanded BigTextStyle.
     */
    fun summarizeWorkedContent(
        rawMarkdown: String,
        toolSummaries: List<String> = emptyList(),
        maxChars: Int = 380
    ): Pair<String, String> {
        val cleanedLines = rawMarkdown
            .replace("\r\n", "\n")
            .replace(Regex("```[\\s\\S]*?```"), " [đoạn mã] ")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
            .lines()
            .map { line ->
                line.trim()
                    .replace(Regex("^#{1,6}\\s+"), "")
                    .replace(Regex("^[-*+]\\s+"), "• ")
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            .filter { it.isNotBlank() && it != "---" && it != "***" && !it.startsWith("|") }

        if (cleanedLines.isEmpty()) {
            val fallback = toolSummaries
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(4)
                .joinToString("\n• ", prefix = "• ")
                .ifBlank { "Tác vụ Worked đã hoàn thành." }
            val firstLine = fallback.lines().first().take(120)
            return firstLine to fallback.take(maxChars)
        }

        val collapsed = cleanedLines.first().take(130)
        val sb = StringBuilder()
        for (ln in cleanedLines) {
            if (sb.length + ln.length + 1 > maxChars) {
                if (sb.isEmpty()) sb.append(ln.take(maxChars - 1)).append("…")
                break
            }
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append(ln)
        }
        return collapsed to sb.toString().ifBlank { collapsed }
    }

    private fun formatWorkedMeta(workedDurationMs: Long, stepsDone: Int, stepsTotal: Int): String {
        val parts = mutableListOf<String>()
        if (workedDurationMs > 0L) {
            val sec = (workedDurationMs / 1000L).coerceAtLeast(1L)
            val dur = when {
                sec < 60L -> "Worked for ${sec}s"
                sec < 3600L -> "Worked for ${sec / 60L}m"
                else -> "Worked for ${sec / 3600L}h ${(sec % 3600L) / 60L}m"
            }
            parts.add(dur)
        }
        if (stepsTotal > 0) {
            val icon = if (stepsDone >= stepsTotal) "✓" else "◔"
            parts.add("$icon $stepsDone/$stepsTotal steps")
        }
        return parts.joinToString(" · ")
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

    fun notifyWorkedCompleted(
        context: Context,
        threadId: String,
        messageId: String,
        projectName: String?,
        threadTitle: String,
        rawMarkdown: String,
        workedDurationMs: Long = 0L,
        stepsDone: Int = 0,
        stepsTotal: Int = 0,
        toolSummaries: List<String> = emptyList(),
        redactOnLockScreen: Boolean = false
    ) {
        if (!canPost(context)) return
        val dedupeKey = "$threadId::$messageId"
        if (isWorkedAlreadyNotified(context, dedupeKey)) return
        markWorkedNotified(context, dedupeKey)

        val (collapsedText, bigSummary) = summarizeWorkedContent(rawMarkdown, toolSummaries)
        val meta = formatWorkedMeta(workedDurationMs, stepsDone, stepsTotal)
        val headerLabel = projectName?.takeIf { it.isNotBlank() } ?: threadTitle.take(42)
        val contentTitle = if (meta.isNotBlank()) {
            "✓ Hoàn thành · $headerLabel ($meta)"
        } else {
            "✓ Hoàn thành · $headerLabel"
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_THREAD_ID, threadId)
        }
        val notifId = (dedupeKey.hashCode() and 0x7FFFFFFF) % 80000 + 10000
        val contentPi = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val remoteInput = RemoteInput.Builder(KEY_DIRECT_REPLY)
            .setLabel("Nhắn tiếp cho dự án…")
            .build()
        val replyIntent = Intent(context, DirectReplyReceiver::class.java).apply {
            putExtra(EXTRA_THREAD_ID, threadId)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPi = PendingIntent.getBroadcast(context, notifId + 1, replyIntent, replyFlags)
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_tile_antigravity,
            "Trả lời tiếp",
            replyPi
        ).addRemoteInput(remoteInput).build()

        val publicFallback = NotificationCompat.Builder(context, CHANNEL_WORKED_DONE)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Antigravity Control")
            .setContentText("Một lệnh Worked vừa hoàn thành")
            .build()

        val bigStyle = NotificationCompat.BigTextStyle()
            .setBigContentTitle("✓ Hoàn thành: $headerLabel")
            .bigText(bigSummary)
        if (meta.isNotBlank()) {
            bigStyle.setSummaryText(meta)
        } else if (!projectName.isNullOrBlank() && threadTitle.isNotBlank() && threadTitle != projectName) {
            bigStyle.setSummaryText(threadTitle.take(48))
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_WORKED_DONE)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle(contentTitle)
            .setContentText(collapsedText)
            .setStyle(bigStyle)
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setGroup(GROUP_KEY)
            .addAction(replyAction)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (redactOnLockScreen) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicFallback)
        }

        NotificationManagerCompat.from(context).notify(notifId, builder.build())
    }

    fun notifyFinished(
        context: Context,
        threadId: String,
        title: String,
        summary: String,
        redactOnLockScreen: Boolean,
        projectName: String? = null,
        workedDurationMs: Long = 0L
    ) {
        notifyWorkedCompleted(
            context = context,
            threadId = threadId,
            messageId = "fin-${System.currentTimeMillis() / 2000L}-${summary.hashCode()}",
            projectName = projectName,
            threadTitle = title,
            rawMarkdown = summary,
            workedDurationMs = workedDurationMs,
            redactOnLockScreen = redactOnLockScreen
        )
    }

    /**
     * Immediately notifies the user (once per new release version) when a newer
     * Antigravity Control release is detected on GitHub Releases.
     */
    fun notifyUpdateAvailable(
        context: Context,
        versionName: String,
        tagName: String,
        title: String,
        changelog: String,
        force: Boolean = false
    ) {
        val cleanVer = versionName.trim().ifBlank { return }
        val prefs = context.getSharedPreferences(PREFS_NOTIFIED_WORKED, Context.MODE_PRIVATE)
        if (!force && prefs.getString(KEY_LAST_UPDATE_VERSION, "") == cleanVer) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentPi = PendingIntent.getActivity(context, APP_UPDATE_NOTIF_ID, intent, piFlags)

        val shortNotes = changelog.lineSequence()
            .map { it.trim().removePrefix("- ").removePrefix("* ") }
            .filter { it.isNotBlank() }
            .take(3)
            .joinToString("\n• ")
            .let { if (it.isNotBlank()) "• $it" else "Mở ứng dụng để tải & cài đặt phiên bản $tagName." }

        val builder = NotificationCompat.Builder(context, CHANNEL_APP_UPDATE)
            .setSmallIcon(R.drawable.ic_tile_antigravity)
            .setContentTitle("Có bản cập nhật mới: $tagName")
            .setContentText(title.ifBlank { "Chạm để mở và cập nhật Antigravity Control" })
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle("Antigravity Control $tagName")
                    .bigText(shortNotes)
            )
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        NotificationManagerCompat.from(context).notify(APP_UPDATE_NOTIF_ID, builder.build())
        prefs.edit().putString(KEY_LAST_UPDATE_VERSION, cleanVer).apply()
    }
}
