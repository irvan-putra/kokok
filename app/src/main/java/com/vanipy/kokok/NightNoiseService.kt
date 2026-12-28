package com.vanipy.kokok

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Optional night listening. The user starts it by hand in the app, it shows a
 *  persistent notification, and it turns the microphone into one number per half
 *  second. Audio lives in one short in-memory buffer that is zeroed after each read:
 *  it is never written to disk, never sent anywhere and never passed on. With the
 *  experimental snoring option it is also scored on-phone by a bundled sound model. It stops
 *  on the user's stop, when any alarm fires, after 10 hours, or when Android ends it.
 *  It never touches alarm scheduling. */
class NightNoiseService : Service() {
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var reason = "Stopped because an alarm rang."
    /**
     * The lock the session holds the process with. Named rather than private so a test can hand the
     * service a lock it does not hold: past the cap Android has already dropped it.
     */
    internal var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { reason = "Stopped by you."; stopSelf(); return START_NOT_STICKY }
        if (thread != null) return START_NOT_STICKY
        startInForeground()
        if (!permission(this) || !NightNoiseStore.unlocked(this)) {
            NightNoiseStore.setStatus(this, "Not started: microphone permission or phone unlock missing. Nothing was recorded.")
            stopSelf(); return START_NOT_STICKY
        }
        val record = try { recorderFactory(this) } catch (e: Exception) { null }
        if (record == null) {
            NightNoiseStore.setStatus(this, "Not started: the microphone is unavailable right now. Nothing was recorded.")
            stopSelf(); return START_NOT_STICKY
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kokok:night-noise").apply { acquire(MAX_MS + 10 * 60_000L) }
        active = true
        running = true
        val start = clock()
        val wantSnore = intent?.getBooleanExtra(EXTRA_SNORE, false) == true
        val classifier = if (wantSnore) classifierFactory(this) else null
        NightNoiseStore.beginSession(this, start, snore = classifier != null)
        NightNoiseStore.setStatus(this, when {
            classifier != null -> "Listening for sound levels and an experimental snoring estimate. Nothing is recorded or uploaded."
            wantSnore -> "Listening for sound levels only: the snoring model could not load. Nothing is recorded or uploaded."
            else -> "Listening for sound levels. Nothing is recorded or uploaded."
        })
        thread = Thread({ loop(record, start, classifier) }, "kokok-night-noise").also { it.start() }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "night listening", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 705,
            Intent(this, NightNoiseService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("kokok is measuring night sound levels")
            .setContentText("Levels only. Nothing is recorded. Any alarm stops this.")
            .setOngoing(true)
            .addAction(0, "stop", stop)
            .build()
        if (sdkInt >= 30) startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NOTIF_ID, notif)
    }

    /** What the listening loop needs from the microphone, so a test can hand it a failing one. */
    internal interface NightRecorder {
        fun read(buffer: ShortArray): Int
        fun stop()
        fun release()
    }

    private class MicrophoneRecorder(private val record: AudioRecord) : NightRecorder {
        override fun read(buffer: ShortArray) = record.read(buffer, 0, buffer.size)
        override fun stop() { record.stop() }
        override fun release() { record.release() }
    }

    private fun openRecorder(): NightRecorder? {
        val min = minBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val r = newAudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        r.startRecording()
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return null }
        return MicrophoneRecorder(r)
    }

    private fun loop(record: NightRecorder, start: Long, classifier: SnoreClassifier?) {
        val buf = ShortArray(RATE / 2)
        val agg = NightNoiseModel.Aggregator()
        val windower = NightNoiseModel.SnoreWindower()
        val snoreAgg = NightNoiseModel.SnoreAggregator()
        val window = FloatArray(NightNoiseModel.WINDOW)
        var clf = classifier
        try {
            while (running && clock() - start < MAX_MS) {
                val n = record.read(buf)
                if (n < 0) { reason = "Stopped: the microphone stopped delivering audio."; break }
                if (n == 0) { Thread.sleep(50); continue }
                val db = NightNoiseModel.dbfs(buf, n)
                val done = agg.add(clock(), db)
                if (done != null) NightNoiseStore.appendMinute(this, start, done)
                val c = clf
                if (c != null) {
                    windower.push(buf, n)
                    try {
                        while (windower.next(window)) {
                            val sd = snoreAgg.add(clock(), c.score(window).toDouble())
                            if (sd != null) NightNoiseStore.appendSnore(this, start, sd)
                        }
                    } catch (e: Throwable) {
                        // the snoring model failing must not end the level session
                        clf = null
                        NightNoiseStore.setStatus(this, "Listening for sound levels only: the snoring model failed mid-night. Nothing is recorded or uploaded.")
                    }
                }
                java.util.Arrays.fill(buf, 0)
            }
            if (running && clock() - start >= MAX_MS) reason = "Stopped after the 10 hour limit."
        } catch (e: Exception) {
            reason = "Stopped: listening failed. Levels up to then are kept."
        } finally {
            java.util.Arrays.fill(buf, 0)
            windower.wipe()
            java.util.Arrays.fill(window, 0f)
            try { classifier?.close() } catch (e: Throwable) {}
            try { record.stop() } catch (e: Exception) {}
            record.release()
            try {
                val last = agg.flush()
                if (last != null) NightNoiseStore.appendMinute(this, start, last)
                val lastSnore = snoreAgg.flush()
                if (lastSnore != null) NightNoiseStore.appendSnore(this, start, lastSnore)
                NightNoiseStore.endSession(this, start, clock(), reason + " Microphone released.")
            } catch (e: Exception) {}
            active = false
            if (running) { running = false; stopSelf() }
        }
    }

    override fun onDestroy() {
        running = false
        thread?.let { try { it.join(3000) } catch (e: InterruptedException) {} }
        thread = null
        active = false
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL = "night-noise"
        const val EXTRA_SNORE = "snore"
        /**
         * The clock the session measures itself by. Named so a test can make a minute pass, and ten
         * hours with it, without the test taking either: a phone reads the real clock, unchanged.
         */
        @Volatile internal var clock: () -> Long = { System.currentTimeMillis() }

        /** Replaceable in tests; returns null when the snoring model cannot load. */
        @Volatile var classifierFactory: (Context) -> SnoreClassifier? = { YamnetSnoreClassifier.open(it) }
        /**
         * How the microphone is asked for its buffer and made. Named so a test can answer the three
         * ways it refuses: no buffer at all, one that never initialised, and one that never started
         * recording. A phone uses the real calls, unchanged.
         */
        internal var minBufferSize: (Int, Int, Int) -> Int =
            { rate, channel, encoding -> AudioRecord.getMinBufferSize(rate, channel, encoding) }

        internal var newAudioRecord: (Int, Int, Int, Int, Int) -> AudioRecord =
            { source, rate, channel, encoding, buffer ->
                AudioRecord(source, rate, channel, encoding, buffer)
            }

        /** Replaceable in tests; null is the microphone being unavailable, which the service reports. */
        @Volatile internal var recorderFactory: (NightNoiseService) -> NightRecorder? = { it.openRecorder() }
        /** The SDK level the foreground call is chosen by; a phone sets nothing, a test sets 29. */
        internal var sdkInt: Int = Build.VERSION.SDK_INT
        const val ACTION_STOP = "com.vanipy.kokok.NIGHT_NOISE_STOP"
        private const val NOTIF_ID = 705
        private const val RATE = 16000
        const val MAX_MS = 10L * 60 * 60 * 1000
        @Volatile var active = false

        fun permission(c: Context) =
            c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Called when an alarm fires so the microphone is never open while an alarm rings. */
        fun stop(c: Context) { try { c.stopService(Intent(c, NightNoiseService::class.java)) } catch (e: Exception) {} }
    }
}
