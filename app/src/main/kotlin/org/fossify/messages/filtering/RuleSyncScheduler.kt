package org.fossify.messages.filtering

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import org.fossify.messages.extensions.config
import org.fossify.messages.helpers.RULE_SYNC_JOB_ID
import org.fossify.messages.services.RuleSyncJobService
import java.util.Calendar

object RuleSyncScheduler {
    private const val UPLOAD_SYNC_HOUR = 2
    private const val UPLOAD_SYNC_MINUTE = 15
    private const val PULL_SYNC_HOUR = 4
    private const val PULL_SYNC_MINUTE = 0
    private const val MIN_DELAY_MS = 60_000L

    fun ensureScheduled(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (context.config.ruleSyncServerUrl.isBlank()) {
            scheduler.cancel(RULE_SYNC_JOB_ID)
            return
        }
        if (scheduler.getPendingJob(RULE_SYNC_JOB_ID) != null) return
        scheduleNext(context)
    }

    fun scheduleNext(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (context.config.ruleSyncServerUrl.isBlank()) {
            scheduler.cancel(RULE_SYNC_JOB_ID)
            return
        }

        val component = ComponentName(context, RuleSyncJobService::class.java)
        val latencyMs = millisUntilNextSyncWindow()
        // Omit setRequiresCharging and setOverrideDeadline so sync runs only on Wi-Fi regardless of charging.
        val jobInfo = JobInfo.Builder(RULE_SYNC_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setRequiresCharging(false)
            .setPersisted(true)
            .setMinimumLatency(latencyMs)
            .build()
        scheduler.schedule(jobInfo)
    }

    // Two daily windows close the loop in one night: 02:15 uploads samples before mini's 03:00 evolution,
    // and 04:00 pulls the newly evolved bundle.
    internal fun millisUntilNextSyncWindow(now: Calendar = Calendar.getInstance()): Long {
        val candidates = listOf(
            windowAt(now, dayOffset = 0, hour = UPLOAD_SYNC_HOUR, minute = UPLOAD_SYNC_MINUTE),
            windowAt(now, dayOffset = 0, hour = PULL_SYNC_HOUR, minute = PULL_SYNC_MINUTE),
            windowAt(now, dayOffset = 1, hour = UPLOAD_SYNC_HOUR, minute = UPLOAD_SYNC_MINUTE)
        )
        val nextTarget = candidates.first { it - now.timeInMillis >= MIN_DELAY_MS }
        return nextTarget - now.timeInMillis
    }

    private fun windowAt(base: Calendar, dayOffset: Int, hour: Int, minute: Int): Long {
        val target = (base.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, dayOffset)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return target.timeInMillis
    }
}
