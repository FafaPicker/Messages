package org.fossify.messages.services

import android.app.job.JobParameters
import android.app.job.JobService
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.messages.filtering.RuleSyncClient
import org.fossify.messages.filtering.RuleSyncScheduler

class RuleSyncJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val appContext = applicationContext
        ensureBackgroundThread {
            try {
                RuleSyncClient.syncNow(appContext)
            } finally {
                RuleSyncScheduler.scheduleNext(appContext)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
