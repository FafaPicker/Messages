package org.fossify.messages.receivers

import android.content.Context
import android.net.Uri
import com.bumptech.glide.Glide
import com.klinker.android.send_message.MmsReceivedReceiver
import org.fossify.commons.extensions.getMyContactsCursor
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.R
import org.fossify.messages.extensions.classifiedDB
import org.fossify.messages.extensions.ensureThreadMessagesCached
import org.fossify.messages.extensions.getConversations
import org.fossify.messages.extensions.getLatestMMS
import org.fossify.messages.extensions.getMMS
import org.fossify.messages.extensions.getNameFromAddress
import org.fossify.messages.extensions.insertOrUpdateConversation
import org.fossify.messages.extensions.markMessageRead
import org.fossify.messages.extensions.messagesDB
import org.fossify.messages.extensions.shouldUnarchive
import org.fossify.messages.extensions.showReceivedMessageNotification
import org.fossify.messages.extensions.updateConversationArchivedStatus
import org.fossify.messages.filtering.IncomingFilterDecision
import org.fossify.messages.filtering.MessageCategory
import org.fossify.messages.filtering.SpamFilterService
import org.fossify.messages.helpers.refreshConversations
import org.fossify.messages.helpers.refreshMessages
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.models.Message

class MmsReceiver : MmsReceivedReceiver() {

    // Never drop incoming MMS silently; SpamFilterService routes unwanted MMS into the spam bin.
    override fun isAddressBlocked(context: Context, address: String): Boolean = false

    override fun isContentBlocked(context: Context, content: String): Boolean = false

    override fun onMessageReceived(context: Context, messageUri: Uri?) {
        if (messageUri != null && messageUri.authority != "mms") return
        val appContext = context.applicationContext
        val size = appContext.resources.getDimension(R.dimen.notification_large_icon_size).toInt()
        val pending = goAsync()
        ensureBackgroundThread {
            try {
                val mms = if (messageUri != null) {
                    appContext.getMMS(messageUri)
                } else {
                    appContext.getLatestMMS()
                } ?: return@ensureBackgroundThread
                val address = mms.getSender()?.phoneNumbers?.firstOrNull()?.normalizedNumber ?: mms.senderPhoneNumber
                handleMmsMessage(appContext, mms, size, address)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onError(context: Context, error: String) {
        context.showErrorToast(context.getString(R.string.couldnt_download_mms))
    }

    private fun handleMmsMessage(
        context: Context,
        mms: Message,
        size: Int,
        address: String
    ) {
        val decision = SpamFilterService.evaluateIncoming(
            context = context,
            address = address,
            body = mms.body,
            threadId = mms.threadId,
            allowOtpDetection = false
        )

        if (decision is IncomingFilterDecision.Spam) {
            context.markMessageRead(mms.id, isMMS = true)
            context.ensureThreadMessagesCached(mms.threadId, includeBlocked = true)
            context.messagesDB.insertOrUpdate(mms.copy(read = true))
            context.classifiedDB.insertClassified(
                ClassifiedMessage(
                    id = mms.id,
                    threadId = mms.threadId,
                    category = MessageCategory.SPAM.value,
                    reason = decision.reason,
                    classifiedAt = System.currentTimeMillis(),
                    expireAt = null,
                    isMMS = true
                )
            )
            refreshMessages()
            refreshConversations()
            return
        }

        val glideBitmap = try {
            Glide.with(context)
                .asBitmap()
                .load(mms.attachment!!.attachments.first().getUri())
                .centerCrop()
                .into(size, size)
                .get()
        } catch (e: Exception) {
            null
        }


        val senderName = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true).use {
            context.getNameFromAddress(address, it)
        }

        context.showReceivedMessageNotification(
            messageId = mms.id,
            isMms = true,
            address = address,
            senderName = senderName,
            body = mms.body,
            threadId = mms.threadId,
            bitmap = glideBitmap
        )

        val conversation = context.getConversations(mms.threadId).firstOrNull() ?: return
        runCatching { context.insertOrUpdateConversation(conversation) }
        if (context.shouldUnarchive()) {
            context.updateConversationArchivedStatus(mms.threadId, false)
        }
        refreshMessages()
        refreshConversations()
    }
}
