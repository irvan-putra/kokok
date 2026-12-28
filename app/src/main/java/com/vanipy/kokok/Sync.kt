package com.vanipy.kokok

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import com.vanipy.kokok.FeedStore.lastAppliedRev
import com.vanipy.kokok.FeedStore.lastSyncAt
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.feedEtag
import com.vanipy.kokok.FeedStore.feedLastModified
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.verifyKeyset
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches the signed+encrypted feed and applies it fail-closed.
 * HTTPS only, redirects are NOT followed. Publication of a feed is never a
 * confirmation that an alarm rang or even synced; the app shows what it applied.
 */
object Sync {
    private const val JOB_ID = 41

    /**
     * True in a build that may also read the emulator's loopback, false in a shipped one. Named so
     * a test drives the rule a release build follows - the loopback refused - without building a
     * release APK: a phone reads the build's own flag and changes nothing.
     */
    @Volatile
    internal var debugBuild: Boolean = BuildConfig.DEBUG

    fun scheduleJob(context: Context) {
        // Pairing and feed keys stay credential-private. Resume network work
        // only after unlock; local alarm recovery never depends on this job.
        if (!context.getSystemService(android.os.UserManager::class.java).isUserUnlocked) return
        val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, SyncJobService::class.java))
            .setPeriodic(30 * 60_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build()
        js.schedule(job)
    }

    /** Result counts for user-visible status. */
    data class Outcome(val rev: Int, val scheduled: Int, val canceled: Int, val rangNow: Int)

    /**
     * The validator to send, if any: the ETag when the host gave one, the date
     * only without it, and nothing when no feed has been applied yet. A host
     * that supports neither simply never answers 304, which costs a download,
     * never correctness.
     */
    fun conditionalHeader(etag: String, lastModified: String, haveAppliedFeed: Boolean): Pair<String, String>? {
        if (!haveAppliedFeed) return null
        if (etag.isNotEmpty()) return "If-None-Match" to etag
        if (lastModified.isNotEmpty()) return "If-Modified-Since" to lastModified
        return null
    }

    @Synchronized
    fun fetchAndApply(context: Context): Outcome {
        val url = context.feedUrl
        // https only; debug builds also accept the emulator host loopback for synthetic tests
        val syntheticHost = debugBuild && url.startsWith("http://10.0.2.2")
        require(url.startsWith("https://") || syntheticHost) { "feed URL must be https" }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conditionalHeader(context.feedEtag, context.feedLastModified, context.lastAppliedRev > 0)
            ?.let { (name, value) -> conn.setRequestProperty(name, value) }
        val code = conn.responseCode
        if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
            // Nothing changed on the host: the alarms on this phone came from
            // this same feed, so no bytes are downloaded and nothing is
            // re-applied (his review choice 2026-12-11: cache unchanged feeds).
            val now = System.currentTimeMillis()
            context.lastSyncAt = now
            context.lastSyncStatus = "unchanged since the last sync: nothing downloaded (HTTP 304)"
            return Outcome(context.lastAppliedRev.toInt(), 0, 0, 0)
        }
        if (code != 200) throw java.io.IOException("feed fetch HTTP $code")
        val etag = conn.getHeaderField("ETag") ?: ""
        val lastModified = conn.getHeaderField("Last-Modified") ?: ""
        val envelope = conn.inputStream.readBytes().toString(Charsets.UTF_8)

        val feedJson = FeedCrypto.openEnvelope(envelope, context.verifyKeyset, Keys.handle(context))
        val feed = FeedModel.parse(feedJson)

        val stored = FeedStore.alarms(context)
        val now = System.currentTimeMillis()
        val plan = FeedModel.apply(feed, context.lastAppliedRev, stored, FeedStore.alarmGuard(context), now)

        for (id in plan.toCancel) {
            Scheduler.cancel(context, id)
            stored.remove(id)
        }
        for (a in plan.toSchedule) {
            stored[a.id] = FeedStore.StoredAlarm(a.id, a.label, a.atMillis, a.snooze, "scheduled")
            Scheduler.schedule(context, a)
        }
        for (a in plan.toRingNow) {
            stored[a.id] = FeedStore.StoredAlarm(a.id, a.label, a.atMillis, a.snooze, "scheduled")
            Scheduler.schedule(context, FeedModel.Alarm(a.id, a.label, now + 1_000, a.snooze))
        }
        FeedStore.saveAlarms(context, stored)
        val reminders = ReminderScheduler.applyFeed(context, feed.reminders)
        context.feedEtag = etag
        context.feedLastModified = lastModified
        context.lastAppliedRev = feed.rev.toLong()
        context.lastSyncAt = now
        val outcome = Outcome(feed.rev, plan.toSchedule.size, plan.toCancel.size, plan.toRingNow.size)
        context.lastSyncStatus = "applied rev ${outcome.rev}: ${outcome.scheduled} scheduled, " +
            "${outcome.canceled} canceled" +
            (if (outcome.rangNow > 0) ", ${outcome.rangNow} rang immediately (late)" else "") +
            "; ${reminders.first} reminders active" +
            (if (reminders.second > 0) ", ${reminders.second} removed" else "")
        return outcome
    }
}
