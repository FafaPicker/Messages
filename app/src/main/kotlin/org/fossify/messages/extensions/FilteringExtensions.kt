@file:Suppress("TooManyFunctions")
package org.fossify.messages.extensions

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import org.fossify.messages.filtering.MessageCategory
import org.fossify.messages.filtering.SpamClassifier
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.models.Message
import org.fossify.messages.models.UserSpamFeedback

private const val MAX_THREAD_CACHE_LIMIT = 500
private const val MESSAGE_INSERT_BATCH_SIZE = 30
private const val SMS_READ_UPDATE_BATCH_SIZE = 100

fun Context.markSmsIdsReadBatch(ids: List<Long>) {
    if (ids.isEmpty()) return
    val values = ContentValues().apply {
        put(Sms.READ, 1)
        put(Sms.SEEN, 1)
    }
    ids.chunked(SMS_READ_UPDATE_BATCH_SIZE).forEach { chunk ->
        val placeholders = chunk.joinToString(",") { "?" }
        val args = Array(chunk.size) { idx -> chunk[idx].toString() }
        runCatching {
            contentResolver.update(Sms.CONTENT_URI, values, "${Sms._ID} IN ($placeholders)", args)
        }
        messagesDB.markSmsReadBatch(chunk)
    }
}

fun Context.doesSmsExist(messageId: Long): Boolean {
    return runCatching {
        contentResolver.query(
            Sms.CONTENT_URI,
            arrayOf(Sms._ID),
            "${Sms._ID} = ?",
            arrayOf(messageId.toString()),
            null
        )?.use { it.moveToFirst() }
    }.getOrNull() == true
}

@Suppress("SpreadOperator")
fun Context.ensureThreadMessagesCached(threadId: Long, includeBlocked: Boolean = true) {
    if (threadId <= 0L) return
    val conversation = getConversations(threadId = threadId, includeBlocked = includeBlocked).firstOrNull()
    if (conversation != null) {
        runCatching { insertOrUpdateConversation(conversation) }
    }
    val providerMessages = getMessages(
        threadId = threadId,
        includeScheduledMessages = false,
        limit = MAX_THREAD_CACHE_LIMIT,
        includeBlocked = includeBlocked
    )
    providerMessages.chunked(MESSAGE_INSERT_BATCH_SIZE).forEach { chunk ->
        messagesDB.insertMessages(*chunk.toTypedArray())
    }
}

fun Context.classifyExistingMessage(
    message: Message,
    category: MessageCategory,
    reason: String,
    expireAt: Long?,
    recordSpamFeedback: Boolean = false
) {
    ensureThreadMessagesCached(message.threadId, includeBlocked = true)
    markMessageRead(message.id, message.isMMS)
    classifiedDB.deletePendingOtp(message.id)
    classifiedDB.insertClassified(
        ClassifiedMessage(
            id = message.id,
            threadId = message.threadId,
            category = category.value,
            reason = reason,
            classifiedAt = System.currentTimeMillis(),
            expireAt = expireAt,
            isMMS = message.isMMS
        )
    )
    if (recordSpamFeedback && category == MessageCategory.SPAM && message.isReceivedMessage()) {
        recordUserFeedback(message, SpamClassifier.USER_LABEL_SPAM)
    }
}

fun Context.classifyThreadIncomingAsSpam(threadId: Long, reason: String) {
    ensureThreadMessagesCached(threadId, includeBlocked = true)
    val incomingMessages = messagesDB.getNonRecycledThreadMessages(threadId)
        .filter { it.isReceivedMessage() }
    val now = System.currentTimeMillis()
    incomingMessages.forEach { message ->
        markMessageRead(message.id, message.isMMS)
        classifiedDB.deletePendingOtp(message.id)
        classifiedDB.insertClassified(
            ClassifiedMessage(
                id = message.id,
                threadId = threadId,
                category = MessageCategory.SPAM.value,
                reason = reason,
                classifiedAt = now,
                expireAt = null,
                isMMS = message.isMMS
            )
        )
    }
    incomingMessages.maxByOrNull { it.date }?.let { latest ->
        recordUserFeedback(latest, SpamClassifier.USER_LABEL_SPAM)
    }
    notificationManagerCompatCancel(threadId)
}

fun Context.restoreClassifiedMessages(
    threadId: Long,
    messagesToRestore: List<Message>,
    recordHamFeedback: Boolean
) {
    if (messagesToRestore.isEmpty()) return
    if (recordHamFeedback) {
        messagesToRestore.forEach { recordUserFeedback(it, SpamClassifier.USER_LABEL_HAM) }
    }
    val (mmsList, smsList) = messagesToRestore.partition { it.isMMS }
    if (smsList.isNotEmpty()) {
        classifiedDB.deleteClassifiedBatchByType(smsList.map { it.id }, isMms = false)
    }
    if (mmsList.isNotEmpty()) {
        classifiedDB.deleteClassifiedBatchByType(mmsList.map { it.id }, isMms = true)
    }
    refreshConversationFromProvider(threadId)
}

fun Context.restoreAllClassifiedForThread(threadId: Long, category: MessageCategory) {
    val entries = classifiedDB.getClassifiedForThread(threadId).filter { it.category == category.value }
    if (entries.isEmpty()) return
    if (category == MessageCategory.SPAM) {
        val targetKeys = entries.map { it.id to it.isMMS }.toHashSet()
        val msgs = messagesDB.getThreadMessages(threadId).filter { (it.id to it.isMMS) in targetKeys }
        msgs.forEach { recordUserFeedback(it, SpamClassifier.USER_LABEL_HAM) }
    }
    classifiedDB.deleteByThreadAndCategory(threadId, category.value)
    refreshConversationFromProvider(threadId)
}

fun Context.deleteClassifiedMessagesForThread(threadId: Long, category: MessageCategory) {
    val messages = messagesDB.getThreadMessagesByCategory(threadId, category.value)
    messages.forEach { message ->
        deleteMessage(message.id, message.isMMS)
    }
    classifiedDB.deleteByThreadAndCategory(threadId, category.value)
    if (!hasAnyProviderMessages(threadId)) {
        conversationsDB.deleteThreadId(threadId)
        messagesDB.deleteThreadMessages(threadId)
    } else {
        refreshConversationFromProvider(threadId)
    }
}

fun Context.emptyClassifiedMessages(category: MessageCategory) {
    val entries = classifiedDB.getAllByCategory(category.value)
    val affectedThreadIds = HashSet<Long>()
    entries.forEach { entry ->
        deleteMessage(entry.id, entry.isMMS)
        affectedThreadIds.add(entry.threadId)
    }
    affectedThreadIds.forEach { threadId ->
        if (!hasAnyProviderMessages(threadId)) {
            conversationsDB.deleteThreadId(threadId)
            messagesDB.deleteThreadMessages(threadId)
        } else {
            refreshConversationFromProvider(threadId)
        }
    }
}

fun Context.hasAnyProviderMessages(threadId: Long): Boolean {
    val selection = "${Sms.THREAD_ID} = ?"
    val args = arrayOf(threadId.toString())
    val hasSms = runCatching {
        contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID), selection, args, null)?.use { it.moveToFirst() }
    }.getOrNull() == true
    if (hasSms) return true

    return runCatching {
        contentResolver.query(Mms.CONTENT_URI, arrayOf(Mms._ID), selection, args, null)?.use { it.moveToFirst() }
    }.getOrNull() == true
}

fun Context.refreshConversationFromProvider(threadId: Long) {
    val updated = getConversations(threadId = threadId, includeBlocked = true).firstOrNull()
    if (updated != null) {
        runCatching { insertOrUpdateConversation(updated) }
    } else {
        conversationsDB.deleteThreadId(threadId)
    }
}

fun Context.loadUserFeedbackMaps(): Pair<Map<String, String>, Map<String, String>> {
    val signatures = HashMap<String, String>()
    val addresses = HashMap<String, String>()
    classifiedDB.getAllFeedbackOrdered().forEach { row ->
        if (row.signature.isNotEmpty()) {
            signatures[row.signature] = row.userLabel
        }
        val normalized = SpamClassifier.normalizeAddress(row.address)
        if (normalized.isNotEmpty()) {
            addresses[normalized] = row.userLabel
        }
    }
    return signatures to addresses
}

fun Context.getTwoWayThreadIds(): Set<Long> {
    val result = HashSet<Long>()
    val selection = "${Sms.TYPE} != ?"
    val args = arrayOf(Sms.MESSAGE_TYPE_INBOX.toString())
    runCatching {
        contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms.THREAD_ID), selection, args, null)?.use { cursor ->
            val threadCol = cursor.getColumnIndexOrThrow(Sms.THREAD_ID)
            while (cursor.moveToNext()) {
                result.add(cursor.getLong(threadCol))
            }
        }
    }
    return result
}

private fun Context.recordUserFeedback(message: Message, label: String) {
    val address = message.senderPhoneNumber.ifBlank {
        message.participants.firstOrNull()?.phoneNumbers?.firstOrNull()?.normalizedNumber.orEmpty()
    }
    val signature = SpamClassifier.extractSignature(message.body)
    classifiedDB.insertFeedback(
        UserSpamFeedback(
            messageId = message.id,
            address = address,
            signature = signature,
            body = message.body,
            userLabel = label,
            createdAt = System.currentTimeMillis(),
            synced = false
        )
    )
}

private fun Context.notificationManagerCompatCancel(threadId: Long) {
    val mgr = getSystemService(android.app.NotificationManager::class.java)
    mgr?.cancel(threadId.hashCode())
}
