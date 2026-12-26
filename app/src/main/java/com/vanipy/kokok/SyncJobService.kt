package com.vanipy.kokok

import android.app.job.JobParameters
import android.app.job.JobService

class SyncJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (!getSystemService(android.os.UserManager::class.java).isUserUnlocked) return false
        work.execute {
            try {
                fetchAndApplySafe()
                jobFinished(params, false)
            } catch (e: Exception) {
                with(FeedStore) { this@SyncJobService.lastSyncStatus = "sync failed: ${e.javaClass.simpleName}" }
                jobFinished(params, true)
            }
        }
        return true
    }

    private fun fetchAndApplySafe() {
        if (with(FeedStore) { this@SyncJobService.feedUrl }.isEmpty()) return
        Sync.fetchAndApply(this)
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        /**
         * Where the job's work runs. On a phone it is a thread of its own, so a slow feed never
         * blocks the main looper. A test swaps in an executor that runs inline, so the work reads
         * the state the test wrote instead of racing it across a thread boundary.
         */
        @Volatile
        internal var work: java.util.concurrent.Executor =
            java.util.concurrent.Executor { runnable -> Thread(runnable).start() }
    }
}
