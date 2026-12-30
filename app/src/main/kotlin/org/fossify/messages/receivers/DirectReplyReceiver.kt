package org.fossify.messages.receivers

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.app.RemoteInput
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.SimpleContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.extensions.*
import org.fossify.messages.helpers.REPLY
import org.fossify.messages.helpers.THREAD_ID
import org.fossify.messages.helpers.THREAD_NUMBER
import org.fossify.messages.messaging.sendMessageCompat

class DirectReplyReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.getStringExtra(THREAD_NUMBER)
        val threadId = intent.getLongExtra(THREAD_ID, 0L)
        var body = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY)?.toString() ?: return

        body = context.removeDiacriticsIfNeeded(body)

        if (address != null) {
            val appContext = context.applicationContext
            var subscriptionId: Int? = null
            val availableSIMs = appContext.subscriptionManagerCompat().activeSubscriptionInfoList
            if ((availableSIMs?.size ?: 0) > 1) {
                val preferredSubId = appContext.config.getUseSIMIdAtNumber(address)
                val wantedSim = if (preferredSubId > 0) {
                    availableSIMs?.firstOrNull { it.subscriptionId == preferredSubId }
                } else {
                    null
                }
                if (wantedSim != null) {
                    subscriptionId = wantedSim.subscriptionId
                }
            }

            val pending = goAsync()
            ensureBackgroundThread {
                try {
                    var messageId = 0L
                    try {
                        appContext.sendMessageCompat(body, listOf(address), subscriptionId, emptyList())
                        val message = appContext.getMessages(
                            threadId = threadId, includeScheduledMessages = false, limit = 1
                        ).lastOrNull()
                        if (message != null) {
                            appContext.messagesDB.insertOrUpdate(message)
                            messageId = message.id

                            appContext.updateLastConversationMessage(threadId)
                        }
                    } catch (e: Exception) {
                        appContext.showErrorToast(e)
                    }

                    val photoUri = SimpleContactsHelper(appContext).getPhotoUriFromPhoneNumber(address)
                    val bitmap = appContext.getNotificationBitmap(photoUri)
                    Handler(Looper.getMainLooper()).post {
                        appContext.notificationHelper.showMessageNotification(
                            messageId = messageId,
                            isMms = false,
                            address = address,
                            body = body,
                            threadId = threadId,
                            bitmap = bitmap,
                            sender = null,
                            alertOnlyOnce = true
                        )
                    }

                    appContext.markThreadMessagesRead(threadId)
                    appContext.conversationsDB.markRead(threadId)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
