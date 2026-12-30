package org.fossify.messages.filtering

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

object OtpClipboardHelper {
    private const val DUPLICATE_WINDOW_MILLIS = 10 * 60 * 1000L
    private const val CLIP_LABEL = "verification code"

    private val recentCopies = LinkedHashMap<String, Long>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun copyOtp(context: Context, senderKey: String, code: String, force: Boolean = false): Boolean {
        if (code.isBlank()) return false
        if (!force && !recordIfFresh(senderKey, code)) return false

        val appContext = context.applicationContext
        val copyAction = {
            // Deliberately omit EXTRA_IS_SENSITIVE so IME clipboard strips display the OTP in plaintext.
            val clipData = ClipData.newPlainText(CLIP_LABEL, code)
            appContext.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clipData)
            Unit
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            copyAction()
        } else {
            mainHandler.post(copyAction)
        }
        return true
    }

    @Synchronized
    private fun recordIfFresh(senderKey: String, code: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        recentCopies.entries.removeAll { now - it.value > DUPLICATE_WINDOW_MILLIS }

        val key = "$senderKey:$code"
        if (recentCopies.containsKey(key)) return false

        recentCopies[key] = now
        return true
    }
}
