package com.vanipy.kokok

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri

/** Local choice only. No write to the phone's global default or alarm stream. */
object AlarmSound {
    private fun prefs(context: Context) = context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE)
    fun selected(context: Context): Uri? = AlarmBootMirror.sound(context)?.let(Uri::parse)
    fun playbackUri(context: Context): Uri = selected(context)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
    fun save(context: Context, uri: Uri) {
        require(uri.scheme == "content") { "Choose a device alarm sound" }
        require(prefs(context).edit().putString("uri", uri.toString()).commit()) { "Sound could not be saved" }
        AlarmBootMirror.sound(context)
        AlarmBootAudio.refresh(context)
    }
    fun useDefault(context: Context) { prefs(context).edit().remove("uri").commit(); AlarmBootMirror.sound(context); AlarmBootAudio.refresh(context) }
    /**
     * The system's default alarm tone and the ringtone object behind a uri. Named so a test can
     * answer the ways this can go: no default at all, a tone with no title, and a lookup that throws.
     */
    internal var defaultAlarmUri: (Context) -> android.net.Uri? =
        { c -> RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_ALARM) }

    internal var ringtoneTitle: (Context, android.net.Uri) -> String? =
        { c, uri -> RingtoneManager.getRingtone(c, uri)?.getTitle(c) }

    fun label(context: Context): String {
        val uri = selected(context)
        val actual = uri ?: defaultAlarmUri(context)
        val title = try { actual?.let { ringtoneTitle(context, it) } } catch (e: Exception) { null }
        return if (uri == null) "phone default alarm sound" + (title?.let { ": $it" } ?: "")
        else title ?: "chosen device alarm sound"
    }
}
