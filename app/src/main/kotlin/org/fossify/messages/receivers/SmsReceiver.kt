package org.fossify.messages.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import org.fossify.commons.extensions.getMyContactsCursor
import org.fossify.commons.helpers.SimpleContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.SimpleContact
import org.fossify.messages.extensions.classifiedDB
import org.fossify.messages.extensions.config
import org.fossify.messages.extensions.ensureThreadMessagesCached
import org.fossify.messages.extensions.getConversations
import org.fossify.messages.extensions.getNameFromAddress
import org.fossify.messages.extensions.getNotificationBitmap
import org.fossify.messages.extensions.getThreadId
import org.fossify.messages.extensions.insertNewSMS
import org.fossify.messages.extensions.insertOrUpdateConversation
import org.fossify.messages.extensions.markMessageRead
import org.fossify.messages.extensions.messagesDB
import org.fossify.messages.extensions.shouldUnarchive
import org.fossify.messages.extensions.showReceivedMessageNotification
import org.fossify.messages.extensions.updateConversationArchivedStatus
import org.fossify.messages.filtering.IncomingFilterDecision
import org.fossify.messages.filtering.MessageCategory
import org.fossify.messages.filtering.OtpClipboardHelper
import org.fossify.messages.filtering.OtpLifecycleManager
import org.fossify.messages.filtering.SpamFilterService
import org.fossify.messages.helpers.refreshConversations
import org.fossify.messages.helpers.refreshMessages
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.models.Message
import org.fossify.messages.models.PendingOtpMessage

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext

        ensureBackgroundThread {
            try {
                val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
                if (parts.isEmpty()) return@ensureBackgroundThread

                // this is how it has always worked, but need to revisit this.
                val address = parts.last().originatingAddress.orEmpty()
                if (address.isBlank()) return@ensureBackgroundThread
                val subject = parts.last().pseudoSubject.orEmpty()
                val status = parts.last().status
                val body = buildString { parts.forEach { append(it.messageBody.orEmpty()) } }

                val date = System.currentTimeMillis()
                val threadId = appContext.getThreadId(address)
                val subscriptionId = intent.getIntExtra("subscription", -1)

                val decision = SpamFilterService.evaluateIncoming(
                    context = appContext,
                    address = address,
                    body = body,
                    threadId = threadId
                )

                handleMessageSync(
                    context = appContext,
                    address = address,
                    subject = subject,
                    body = body,
                    date = date,
                    read = if (decision is IncomingFilterDecision.Spam) 1 else 0,
                    threadId = threadId,
                    subscriptionId = subscriptionId,
                    status = status,
                    decision = decision
                )
                OtpLifecycleManager.sweepIfNeeded(appContext)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleMessageSync(
        context: Context,
        address: String,
        subject: String,
        body: String,
        date: Long,
        read: Int = 0,
        threadId: Long,
        type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
        subscriptionId: Int,
        status: Int,
        decision: IncomingFilterDecision
    ) {
        val isSpam = decision is IncomingFilterDecision.Spam
        val otpCode = (decision as? IncomingFilterDecision.Otp)?.code

        val newMessageId = context.insertNewSMS(
            address = address,
            subject = subject,
            body = body,
            date = date,
            read = read,
            threadId = threadId,
            type = type,
            subscriptionId = subscriptionId
        )

        if (isSpam && newMessageId > 0L) {
            context.markMessageRead(newMessageId, isMMS = false)
            context.ensureThreadMessagesCached(threadId, includeBlocked = true)
        } else {
            context.getConversations(threadId = threadId, includeBlocked = true).firstOrNull()?.let { conv ->
                runCatching { context.insertOrUpdateConversation(conv) }
            }
        }

        val senderName = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true).use {
            context.getNameFromAddress(address, it)
        }
        val photoUri = SimpleContactsHelper(context).getPhotoUriFromPhoneNumber(address)

        val participant = SimpleContact(
            rawId = 0,
            contactId = 0,
            name = senderName,
            photoUri = photoUri,
            phoneNumbers = arrayListOf(PhoneNumber(value = address, type = 0, label = "", normalizedNumber = address)),
            birthdays = ArrayList(),
            anniversaries = ArrayList()
        )

        val message = Message(
            id = newMessageId,
            body = body,
            type = type,
            status = status,
            participants = arrayListOf(participant),
            date = (date / 1000).toInt(),
            read = isSpam,
            threadId = threadId,
            isMMS = false,
            attachment = null,
            senderPhoneNumber = address,
            senderName = senderName,
            senderPhotoUri = photoUri,
            subscriptionId = subscriptionId
        )

        context.messagesDB.insertOrUpdate(message)

        if (decision is IncomingFilterDecision.Spam && newMessageId > 0L) {
            context.classifiedDB.insertClassified(
                ClassifiedMessage(
                    id = newMessageId,
                    threadId = threadId,
                    category = MessageCategory.SPAM.value,
                    reason = decision.reason,
                    classifiedAt = date,
                    expireAt = null,
                    isMMS = false
                )
            )
            refreshMessages()
            refreshConversations()
            return
        }

        if (otpCode != null && newMessageId > 0L) {
            if (context.config.autoCopyOtp) {
                OtpClipboardHelper.copyOtp(context, address, otpCode, force = false)
            }
            val autoArchiveMs = context.config.otpAutoArchiveMinutes * MINUTES_TO_MILLIS
            context.classifiedDB.insertPendingOtp(
                PendingOtpMessage(
                    messageId = newMessageId,
                    threadId = threadId,
                    otpCode = otpCode,
                    receivedAt = date,
                    autoClassifyAt = date + autoArchiveMs
                )
            )
        }

        if (context.shouldUnarchive()) {
            context.updateConversationArchivedStatus(threadId, false)
        }

        val bitmap = context.getNotificationBitmap(photoUri)
        refreshMessages()
        refreshConversations()
        context.showReceivedMessageNotification(
            messageId = newMessageId,
            isMms = false,
            address = address,
            senderName = senderName,
            body = body,
            threadId = threadId,
            bitmap = bitmap,
            otpCode = otpCode
        )
    }

    private companion object {
        const val MINUTES_TO_MILLIS = 60_000L
    }
}
