package com.antigravity.control.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import kotlinx.coroutines.flow.MutableSharedFlow

data class InlineNotificationReply(val threadId: String, val text: String)

object NotificationReplyBus {
    val replies = MutableSharedFlow<InlineNotificationReply>(extraBufferCapacity = 8)
}

class DirectReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.getStringExtra(NotificationHelper.EXTRA_THREAD_ID) ?: return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val replyText = results.getCharSequence(NotificationHelper.KEY_DIRECT_REPLY)?.toString()?.trim()
        if (!replyText.isNullOrBlank()) {
            NotificationReplyBus.replies.tryEmit(InlineNotificationReply(threadId, replyText))
            NotificationManagerCompat.from(context).cancel(threadId.hashCode())
        }
    }
}
