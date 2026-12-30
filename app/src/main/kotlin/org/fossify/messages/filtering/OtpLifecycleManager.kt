package org.fossify.messages.filtering

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.extensions.classifiedDB
import org.fossify.messages.extensions.config
import org.fossify.messages.extensions.conversationsDB
import org.fossify.messages.extensions.deleteMessage
import org.fossify.messages.extensions.doesSmsExist
import org.fossify.messages.extensions.ensureThreadMessagesCached
import org.fossify.messages.extensions.hasAnyProviderMessages
import org.fossify.messages.extensions.markMessageRead
import org.fossify.messages.extensions.messagesDB
import org.fossify.messages.extensions.refreshConversationFromProvider
import org.fossify.messages.helpers.ACTION_LIFECYCLE_SWEEP
import org.fossify.messages.helpers.LIFECYCLE_SWEEP_REQUEST_CODE
import org.fossify.messages.helpers.refreshConversations
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.receivers.LifecycleSweepReceiver

object OtpLifecycleManager {
    private const val MIN_SWEEP_INTERVAL_MS = 5 * 60 * 1000L
    private const val HOURS_TO_MILLIS = 3_600_000L
    private const val SWEEP_ALARM_INTERVAL_MS = AlarmManager.INTERVAL_HALF_DAY / 2

    fun scheduleAlarm(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, LifecycleSweepReceiver::class.java).apply {
            action = ACTION_LIFECYCLE_SWEEP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getBroadcast(context, LIFECYCLE_SWEEP_REQUEST_CODE, intent, flags)
        val firstTriggerAt = SystemClock.elapsedRealtime() + SWEEP_ALARM_INTERVAL_MS
        alarmManager.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            firstTriggerAt,
            SWEEP_ALARM_INTERVAL_MS,
            pendingIntent
        )
    }

    fun sweepIfNeeded(context: Context) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (now - appContext.config.lastLifecycleSweepMs < MIN_SWEEP_INTERVAL_MS) return
        runSweepSync(appContext)
    }

    fun sweepAsync(context: Context) {
        val appContext = context.applicationContext
        ensureBackgroundThread {
            sweepIfNeeded(appContext)
        }
    }

    @Synchronized
    fun runSweepSync(context: Context): Boolean {
        val now = System.currentTimeMillis()
        context.config.lastLifecycleSweepMs = now
        val affectedThreads = HashSet<Long>()
        val notificationManager = context.getSystemService(NotificationManager::class.java)

        val duePending = runCatching { context.classifiedDB.getDuePendingOtps(now) }.getOrDefault(emptyList())
        duePending.forEach { pending ->
            runCatching {
                val stillExists = context.doesSmsExist(pending.messageId)
                val inRecycleBin = context.messagesDB.isMessageInRecycleBin(pending.messageId)
                context.classifiedDB.deletePendingOtp(pending.messageId)
                if (!stillExists || inRecycleBin) {
                    return@runCatching
                }
                context.ensureThreadMessagesCached(pending.threadId, includeBlocked = true)
                context.markMessageRead(pending.messageId, isMMS = false)
                context.classifiedDB.insertClassified(
                    ClassifiedMessage(
                        id = pending.messageId,
                        threadId = pending.threadId,
                        category = MessageCategory.USED_OTP.value,
                        reason = "验证码超时自动归类",
                        classifiedAt = now,
                        expireAt = now + context.config.usedOtpExpireHours * HOURS_TO_MILLIS,
                        isMMS = false
                    )
                )
                affectedThreads.add(pending.threadId)
                if (!hasUnreadNormalMessages(context, pending.threadId)) {
                    notificationManager?.cancel(pending.threadId.hashCode())
                }
            }
        }

        if (context.config.autoDeleteExpiredOtp) {
            val expired = runCatching { context.classifiedDB.getExpiredUsedOtps(now) }.getOrDefault(emptyList())
            expired.forEach { item ->
                runCatching {
                    context.deleteMessage(item.id, item.isMMS)
                    affectedThreads.add(item.threadId)
                }
            }
        }

        affectedThreads.forEach { threadId ->
            if (!context.hasAnyProviderMessages(threadId)) {
                context.conversationsDB.deleteThreadId(threadId)
                context.messagesDB.deleteThreadMessages(threadId)
            } else {
                context.refreshConversationFromProvider(threadId)
            }
        }

        if (affectedThreads.isNotEmpty()) {
            refreshConversations()
            return true
        }
        return false
    }

    private fun hasUnreadNormalMessages(context: Context, threadId: Long): Boolean {
        return context.messagesDB.getNonRecycledThreadMessages(threadId).any { it.isReceivedMessage() && !it.read }
    }
}
