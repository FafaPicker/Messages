package org.fossify.messages.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.filtering.OtpLifecycleManager

class LifecycleSweepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        ensureBackgroundThread {
            try {
                OtpLifecycleManager.runSweepSync(appContext)
            } finally {
                pending.finish()
            }
        }
    }
}
