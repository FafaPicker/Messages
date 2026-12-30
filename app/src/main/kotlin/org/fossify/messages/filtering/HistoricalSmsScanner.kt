package org.fossify.messages.filtering

import android.content.Context
import android.provider.Telephony.Sms
import org.fossify.commons.extensions.getLongValue
import org.fossify.commons.extensions.getStringValue
import org.fossify.commons.extensions.queryCursor
import org.fossify.messages.extensions.classifiedDB
import org.fossify.messages.extensions.config
import org.fossify.messages.extensions.ensureThreadMessagesCached
import org.fossify.messages.extensions.getConversations
import org.fossify.messages.extensions.getTwoWayThreadIds
import org.fossify.messages.extensions.insertOrUpdateConversation
import org.fossify.messages.extensions.loadUserFeedbackMaps
import org.fossify.messages.extensions.markSmsIdsReadBatch
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.models.PendingOtpMessage

data class HistoricalScanSummary(
    val spamCount: Int,
    val usedOtpCount: Int,
    val pendingOtpCount: Int
)

object HistoricalSmsScanner {
    private const val MINUTES_TO_MILLIS = 60_000L
    private const val DAYS_30_MILLIS = 30L * 24L * 3_600_000L
    private const val HOURS_24_MILLIS = 24L * 3_600_000L
    private const val DB_FLUSH_BATCH_SIZE = 100

    @Synchronized
    fun scanAllHistoricalSync(context: Context): HistoricalScanSummary {
        val now = System.currentTimeMillis()
        val otpArchiveWindowMs = context.config.otpAutoArchiveMinutes * MINUTES_TO_MILLIS
        val twoWayThreads = context.getTwoWayThreadIds()
        val feedbackMaps = context.loadUserFeedbackMaps()
        val existingClassifiedIds = runCatching {
            context.classifiedDB.getAllClassifiedSmsIds().toHashSet()
        }.getOrDefault(emptySet())
        val cachedThreads = HashSet<Long>()
        val contactCache = HashMap<String, Boolean>()

        // Pre-seed conversation rows so classified/mixed threads stay queryable immediately.
        context.getConversations(includeBlocked = true).forEach { conversation ->
            runCatching { context.insertOrUpdateConversation(conversation) }
        }

        var spamCount = 0
        var usedOtpCount = 0
        var pendingOtpCount = 0
        val batchBuffer = ScanBatchBuffer(context)

        val projection = arrayOf(Sms._ID, Sms.THREAD_ID, Sms.ADDRESS, Sms.BODY, Sms.DATE)
        val selection = "${Sms.TYPE} = ?"
        val selectionArgs = arrayOf(Sms.MESSAGE_TYPE_INBOX.toString())

        context.queryCursor(
            uri = Sms.CONTENT_URI,
            projection = projection,
            selection = selection,
            selectionArgs = selectionArgs,
            sortOrder = "${Sms.DATE} DESC",
            showErrors = false
        ) { cursor ->
            val id = cursor.getLongValue(Sms._ID)
            val address = cursor.getStringValue(Sms.ADDRESS).orEmpty()
            val body = cursor.getStringValue(Sms.BODY).orEmpty()
            if (id in existingClassifiedIds || address.isBlank() || body.isBlank()) return@queryCursor

            val threadId = cursor.getLongValue(Sms.THREAD_ID)
            val dateMs = cursor.getLongValue(Sms.DATE)
            val decision = evaluateCandidate(
                context = context,
                address = address,
                body = body,
                threadId = threadId,
                twoWayThreads = twoWayThreads,
                feedbackMaps = feedbackMaps,
                contactCache = contactCache,
                allowOtpDetection = true
            )

            when (decision) {
                is IncomingFilterDecision.Otp -> {
                    if (now - dateMs < otpArchiveWindowMs) {
                        batchBuffer.addPendingOtp(
                            PendingOtpMessage(
                                messageId = id,
                                threadId = threadId,
                                otpCode = decision.code,
                                receivedAt = dateMs,
                                autoClassifyAt = dateMs + otpArchiveWindowMs
                            )
                        )
                        pendingOtpCount++
                    } else {
                        cacheThreadOnce(context, threadId, cachedThreads)
                        // Historical OTPs keep expireAt = null so first-run testing never auto-deletes old data.
                        batchBuffer.addClassified(
                            ClassifiedMessage(
                                id = id,
                                threadId = threadId,
                                category = MessageCategory.USED_OTP.value,
                                reason = "存量历史验证码",
                                classifiedAt = now,
                                expireAt = null,
                                isMMS = false
                            )
                        )
                        usedOtpCount++
                    }
                }

                is IncomingFilterDecision.Spam -> {
                    cacheThreadOnce(context, threadId, cachedThreads)
                    batchBuffer.addClassified(
                        ClassifiedMessage(
                            id = id,
                            threadId = threadId,
                            category = MessageCategory.SPAM.value,
                            reason = decision.reason,
                            classifiedAt = now,
                            expireAt = null,
                            isMMS = false
                        )
                    )
                    spamCount++
                }

                IncomingFilterDecision.Normal -> Unit
            }
        }
        batchBuffer.flush()

        context.config.initialHistoricalScanDone = true
        if (context.config.lastSyncedSmsDateMs == 0L) {
            // Limit initial server sync to the last 30 days instead of flooding the LLM with years of old SMS.
            context.config.lastSyncedSmsDateMs = now - DAYS_30_MILLIS
        }
        return HistoricalScanSummary(
            spamCount = spamCount,
            usedOtpCount = usedOtpCount,
            pendingOtpCount = pendingOtpCount
        )
    }

    @Synchronized
    fun scanRecentUnclassifiedSpamSync(context: Context): Int {
        val now = System.currentTimeMillis()
        val sinceMs = now - HOURS_24_MILLIS
        val twoWayThreads = context.getTwoWayThreadIds()
        val feedbackMaps = context.loadUserFeedbackMaps()
        val existingClassifiedIds = runCatching {
            context.classifiedDB.getAllClassifiedSmsIds().toHashSet()
        }.getOrDefault(emptySet())
        val cachedThreads = HashSet<Long>()
        val contactCache = HashMap<String, Boolean>()
        val classifiedBatch = ArrayList<ClassifiedMessage>()
        val readSmsIds = ArrayList<Long>()

        val projection = arrayOf(Sms._ID, Sms.THREAD_ID, Sms.ADDRESS, Sms.BODY, Sms.DATE)
        val selection = "${Sms.TYPE} = ? AND ${Sms.DATE} >= ?"
        val selectionArgs = arrayOf(Sms.MESSAGE_TYPE_INBOX.toString(), sinceMs.toString())

        context.queryCursor(
            uri = Sms.CONTENT_URI,
            projection = projection,
            selection = selection,
            selectionArgs = selectionArgs,
            sortOrder = "${Sms.DATE} DESC",
            showErrors = false
        ) { cursor ->
            val id = cursor.getLongValue(Sms._ID)
            if (id in existingClassifiedIds) return@queryCursor

            val threadId = cursor.getLongValue(Sms.THREAD_ID)
            val address = cursor.getStringValue(Sms.ADDRESS).orEmpty()
            val body = cursor.getStringValue(Sms.BODY).orEmpty()
            if (address.isBlank() || body.isBlank()) return@queryCursor

            val decision = evaluateCandidate(
                context = context,
                address = address,
                body = body,
                threadId = threadId,
                twoWayThreads = twoWayThreads,
                feedbackMaps = feedbackMaps,
                contactCache = contactCache,
                allowOtpDetection = true
            )
            if (decision is IncomingFilterDecision.Spam) {
                cacheThreadOnce(context, threadId, cachedThreads)
                readSmsIds.add(id)
                classifiedBatch.add(
                    ClassifiedMessage(
                        id = id,
                        threadId = threadId,
                        category = MessageCategory.SPAM.value,
                        reason = "规则更新补扫:${decision.reason}",
                        classifiedAt = now,
                        expireAt = null,
                        isMMS = false
                    )
                )
            }
        }
        if (classifiedBatch.isNotEmpty()) {
            context.markSmsIdsReadBatch(readSmsIds)
            context.classifiedDB.insertClassifiedBatch(classifiedBatch)
        }
        return classifiedBatch.size
    }

    private fun evaluateCandidate(
        context: Context,
        address: String,
        body: String,
        threadId: Long,
        twoWayThreads: Set<Long>,
        feedbackMaps: Pair<Map<String, String>, Map<String, String>>,
        contactCache: HashMap<String, Boolean>,
        allowOtpDetection: Boolean
    ): IncomingFilterDecision {
        val isContact = contactCache.getOrPut(address) {
            SpamFilterService.isKnownContact(context, address)
        }
        val (userSignatures, userAddresses) = feedbackMaps
        val signature = SpamClassifier.extractSignature(body)
        val normalizedAddress = SpamClassifier.normalizeAddress(address)
        val hasExplicitSpamOverride =
            userSignatures[signature] == SpamClassifier.USER_LABEL_SPAM ||
                userAddresses[normalizedAddress] == SpamClassifier.USER_LABEL_SPAM

        if (isContact && !hasExplicitSpamOverride && !allowOtpDetection) {
            return IncomingFilterDecision.Normal
        }

        return SpamFilterService.evaluateIncoming(
            context = context,
            address = address,
            body = body,
            threadId = threadId,
            twoWayThreadIds = twoWayThreads,
            feedbackMaps = feedbackMaps,
            allowOtpDetection = allowOtpDetection,
            knownContactOverride = isContact
        )
    }

    private fun cacheThreadOnce(context: Context, threadId: Long, cachedThreads: MutableSet<Long>) {
        if (cachedThreads.add(threadId)) {
            context.ensureThreadMessagesCached(threadId, includeBlocked = true)
        }
    }

    private class ScanBatchBuffer(private val context: Context) {
        private val classifiedBatch = ArrayList<ClassifiedMessage>(DB_FLUSH_BATCH_SIZE)
        private val pendingOtpBatch = ArrayList<PendingOtpMessage>(DB_FLUSH_BATCH_SIZE)
        private val readSmsIds = ArrayList<Long>(DB_FLUSH_BATCH_SIZE)

        fun addClassified(entry: ClassifiedMessage) {
            readSmsIds.add(entry.id)
            classifiedBatch.add(entry)
            if (classifiedBatch.size >= DB_FLUSH_BATCH_SIZE) flush()
        }

        fun addPendingOtp(entry: PendingOtpMessage) {
            pendingOtpBatch.add(entry)
            if (pendingOtpBatch.size >= DB_FLUSH_BATCH_SIZE) flush()
        }

        fun flush() {
            if (readSmsIds.isNotEmpty()) {
                context.markSmsIdsReadBatch(readSmsIds)
                readSmsIds.clear()
            }
            if (classifiedBatch.isNotEmpty()) {
                context.classifiedDB.insertClassifiedBatch(classifiedBatch)
                classifiedBatch.clear()
            }
            if (pendingOtpBatch.isNotEmpty()) {
                context.classifiedDB.insertPendingOtpBatch(pendingOtpBatch)
                pendingOtpBatch.clear()
            }
        }
    }
}
