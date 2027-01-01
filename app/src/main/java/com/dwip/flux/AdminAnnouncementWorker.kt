package com.dwip.flux

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.dwip.flux.data.AdminAnnouncementNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Periodic background check of the admin announcement feed, posted as a
 * normal status-bar notification when a new notice appears.
 *
 * Scheduling is idempotent. Runs every 6 hours (JobInfo minimum interval for
 * JobScheduler is 15 minutes; 6h matches the foreground update poll).
 * While the app is open, MainActivity's 6h loop also calls
 * [AdminAnnouncementNotifier.checkAndNotify] directly, so this job covers the
 * "app not running" case.
 */
class AdminAnnouncementJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        scope.launch {
            runCatching { AdminAnnouncementNotifier.checkAndNotify(applicationContext) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

object AdminAnnouncementScheduler {
    private const val JOB_ID = 0x464C55 // "FLU"
    const val INTERVAL_MS = 6L * 60L * 60L * 1000L

    /** Schedules the 6h periodic check (no-op if already scheduled). */
    fun schedule(context: Context) {
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null) return
            val component = ComponentName(context, AdminAnnouncementJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(INTERVAL_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            scheduler.schedule(info)
        }
    }
}
