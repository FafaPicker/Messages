package org.fossify.messages.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.R
import org.fossify.messages.extensions.classifiedDB
import org.fossify.messages.extensions.config
import org.fossify.messages.extensions.ensureThreadMessagesCached
import org.fossify.messages.extensions.markMessageRead
import org.fossify.messages.extensions.refreshConversationFromProvider
import org.fossify.messages.filtering.MessageCategory
import org.fossify.messages.filtering.OtpClipboardHelper
import org.fossify.messages.helpers.ACTION_COPY_OTP
import org.fossify.messages.helpers.EXTRA_OTP_CODE
import org.fossify.messages.helpers.MESSAGE_ID
import org.fossify.messages.helpers.THREAD_ID
import org.fossify.messages.helpers.refreshConversations
import org.fossify.messages.helpers.refreshMessages
import org.fossify.messages.models.ClassifiedMessage

class CopyOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_COPY_OTP) return
        val threadId = intent.getLongExtra(THREAD_ID, 0L)
        val messageId = intent.getLongExtra(MESSAGE_ID, 0L)
        val otpCode = intent.getStringExtra(EXTRA_OTP_CODE).orEmpty()
        if (otpCode.isBlank()) return

        val appContext = context.applicationContext
        OtpClipboardHelper.copyOtp(appContext, threadId.toString(), otpCode, force = true)
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.otp_copied_toast, otpCode),
                Toast.LENGTH_SHORT
            ).show()
        }
        appContext.notificationManager.cancel(threadId.hashCode())

        val pending = goAsync()
        ensureBackgroundThread {
            try {
                if (messageId > 0L) {
                    val now = System.currentTimeMillis()
                    appContext.ensureThreadMessagesCached(threadId, includeBlocked = true)
                    appContext.markMessageRead(messageId, isMMS = false)
                    appContext.classifiedDB.deletePendingOtp(messageId)
                    appContext.classifiedDB.insertClassified(
                        ClassifiedMessage(
                            id = messageId,
                            threadId = threadId,
                            category = MessageCategory.USED_OTP.value,
                            reason = "验证码已复制",
                            classifiedAt = now,
                            expireAt = now + appContext.config.usedOtpExpireHours * HOURS_TO_MILLIS,
                            isMMS = false
                        )
                    )
                    appContext.refreshConversationFromProvider(threadId)
                    refreshMessages()
                    refreshConversations()
                }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val HOURS_TO_MILLIS = 3_600_000L
    }
}
