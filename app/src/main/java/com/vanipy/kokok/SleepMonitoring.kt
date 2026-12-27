package com.vanipy.kokok

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.SleepClassifyEvent
import com.google.android.gms.location.SleepSegmentEvent
import com.google.android.gms.location.SleepSegmentRequest

/** Optional SDK-gated path. It never calls the alarm scheduler, feed writer, mic or network. */
object SleepMonitoring {
    fun permission(c: Context) = Build.VERSION.SDK_INT >= 29 &&
        c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
    /** Whether Play services is usable here. Named so a test can answer it either way. */
    internal var playCode: (Context) -> Int = { c ->
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(c)
    }
    fun unavailable(c: Context): String? {
        if (Build.VERSION.SDK_INT < 29) return "Sleep estimates need Android 10 or later. Alarms still work."
        if (!SleepStore.unlocked(c)) return "Unlock phone before enabling sleep estimates."
        return try {
            val code = playCode(c)
            if (code == ConnectionResult.SUCCESS) null else "Google Play services unavailable or needs an update (code $code). Alarms unchanged."
        } catch (e: Exception) { "Sleep provider unavailable. Alarms unchanged." }
    }
    private fun callback(c: Context): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(c, 704, Intent(c, SleepUpdateReceiver::class.java).setAction(SleepUpdateReceiver.ACTION), flags)
    }
    /**
     * The two provider calls, named so a test can answer them: Google's service decides whether a
     * subscription succeeds, fails or throws, and on the CI image it answers one way and never the
     * other, so the arms below are driven here with the answer supplied.
     */
    internal var request: (Context, PendingIntent) -> com.google.android.gms.tasks.Task<Void> = { c, pi ->
        ActivityRecognition.getClient(c).requestSleepSegmentUpdates(pi, SleepSegmentRequest.getDefaultSleepSegmentRequest())
    }
    internal var remove: (Context, PendingIntent) -> com.google.android.gms.tasks.Task<Void> = { c, pi ->
        ActivityRecognition.getClient(c).removeSleepSegmentUpdates(pi)
    }

    fun register(c: Context, done: () -> Unit = {}) {
        if (!SleepStore.enabled(c)) { done(); return }
        val no = unavailable(c)
        if (no != null || !permission(c)) {
            SleepStore.status(c, no ?: "Physical activity permission not granted. Sleep updates unavailable.")
            done(); return
        }
        val generation = SleepStore.generation(c)
        try {
            request(c, callback(c))
                .addOnSuccessListener {
                    if (SleepStore.enabled(c) && SleepStore.generation(c) == generation)
                        SleepStore.status(c, "Subscribed. Waiting for provider estimates; timing and detection are not guaranteed.")
                    else if (!SleepStore.enabled(c)) unregister(c)
                    done()
                }.addOnFailureListener {
                    if (SleepStore.enabled(c) && SleepStore.generation(c) == generation)
                        SleepStore.status(c, "Subscription failed. No sleep estimate is promised. You can retry; alarms unchanged.")
                    done()
                }
        } catch (e: Exception) {
            SleepStore.status(c, "Sleep subscription unavailable. Alarms unchanged."); done()
        }
    }
    fun unregister(c: Context, done: () -> Unit = {}) {
        if (Build.VERSION.SDK_INT < 29) { done(); return }
        try {
            remove(c, callback(c))
                .addOnSuccessListener { done() }
                .addOnFailureListener {
                    if (!SleepStore.enabled(c)) SleepStore.status(c, "Off locally; provider removal failed. Incoming updates are ignored. Retry stop to remove subscription.")
                    done()
                }
        } catch (e: Exception) {
            if (!SleepStore.enabled(c)) SleepStore.status(c, "Off locally; provider removal unavailable. Incoming updates are ignored.")
            done()
        }
    }
}

class SleepUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION || !SleepStore.enabled(context) || !SleepMonitoring.permission(context)) return
        try {
            for (s in segments(intent)) SleepStore.segment(context, s.first, s.second, s.third)
            for (c in classifications(intent)) SleepStore.classification(context, c.first, c.second)
        } catch (e: Exception) { SleepStore.status(context, "Sleep update could not be read; no estimate invented.") }
    }

    companion object {
        const val ACTION = "com.vanipy.kokok.SLEEP_UPDATE"

        /**
         * What the provider put in the broadcast. Google defines the extras and the event types,
         * so these two reads are the boundary: the loop and the storing below them are ours and
         * are driven by a test with these replaced.
         */
        @Volatile internal var segments: (Intent) -> List<Triple<Long, Long, Int>> = { intent ->
            segmentTriples(SleepSegmentEvent.extractEvents(intent))
        }
        @Volatile internal var classifications: (Intent) -> List<Pair<Long, Int>> = { intent ->
            classificationPairs(SleepClassifyEvent.extractEvents(intent))
        }

        /**
         * What the provider's events are turned into. These take the event objects rather than the
         * broadcast, so a test can hand them events built the way the provider builds them, without
         * writing Google's private extras into a test that would rot the day those keys change.
         */
        internal fun segmentTriples(events: List<SleepSegmentEvent>): List<Triple<Long, Long, Int>> =
            events.map { Triple(it.startTimeMillis, it.endTimeMillis, it.status) }

        internal fun classificationPairs(events: List<SleepClassifyEvent>): List<Pair<Long, Int>> =
            events.map { it.timestampMillis to it.confidence }

    }
}

/** Post-unlock only, intentionally separate from direct-boot alarm recovery. */
class SleepRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_USER_UNLOCKED)) return
        AlarmBootMirror.prepare(context)
        if (!SleepStore.enabled(context)) return
        val result = goAsync()
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val finish = Runnable { if (finished.compareAndSet(false, true)) result.finish() }
        handler.postDelayed(finish, 8_000)
        SleepMonitoring.register(context) { handler.removeCallbacks(finish); finish.run() }
    }
}
