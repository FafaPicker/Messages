package org.fossify.messages.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.extensions.rescheduleAllScheduledMessages
import org.fossify.messages.filtering.OtpLifecycleManager
import org.fossify.messages.filtering.RuleSyncScheduler

/**
 * Reschedules alarms after boot/package updates.
 */
class RescheduleAlarmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        ensureBackgroundThread {
            context.rescheduleAllScheduledMessages()
            OtpLifecycleManager.scheduleAlarm(context)
            RuleSyncScheduler.ensureScheduled(context)
            pendingResult.finish()
        }
    }
}
