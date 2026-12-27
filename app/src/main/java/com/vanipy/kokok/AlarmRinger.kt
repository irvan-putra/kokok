package com.vanipy.kokok

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager

/** Process-wide ringing state so receivers and the activity share one player. */
object AlarmRinger {
    private var player: MediaPlayer? = null
    private var vibrator: android.os.Vibrator? = null

    /**
     * The buzz that runs beside the sound. A phone can refuse it or have no vibrator at all, so the
     * call is behind this seam: a test swaps it for one that throws and proves the alarm still rings
     * on the sound path, and the real one is the only thing that touches the vibrator service.
     */
    @Volatile
    internal var buzz: (Context) -> android.os.Vibrator? = { ctx ->
        val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
        // minSdk is 26, so the waveform API is the only one any install of this app can reach.
        vib.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0))
        vib
    }

    /**
     * The player the ring is played through. A phone's MediaPlayer is the only one that can prepare
     * here, so the construction is behind this seam: a test hands in a player that prepares and one
     * that refuses, which is how the second-start guard and the release after a failed creation are
     * reached without a device.
     */
    @Volatile
    internal var newPlayer: () -> MediaPlayer = { MediaPlayer() }

    fun isRinging(): Boolean = player != null

    fun start(context: Context) {
        if (player != null) return
        var next: MediaPlayer? = null
        try {
            val created = newPlayer()
            next = created
            created.apply {
                AlarmBootAudio.setDataSource(context, this)
                // alarm audio attributes: routes to the alarm volume channel, not
                // media volume, and lets the OS treat it as an alarm
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                isLooping = true
                prepare()
                start()
                android.util.Log.i("KokokAlarmAudio", "playback started; looping=true")
            }
            player = next
        } catch (e: Exception) {
            next?.release()
            player = null // sound is best-effort; the full-screen UI still alarms
        }
        // vibration runs regardless of the sound path
        try {
            vibrator = buzz(context)
        } catch (e: Exception) {
            android.util.Log.w("KokokAlarmAudio", "vibration failed, ringing without it: " + e.javaClass.simpleName)
        }
    }

    fun stop() {
        player?.stop()
        player?.release()
        player = null
        vibrator?.cancel()
        vibrator = null
    }
}
