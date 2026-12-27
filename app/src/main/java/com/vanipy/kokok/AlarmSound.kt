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
    /**
     * The chosen tone's own name, from the content provider rather than from a Ringtone object:
     * a provider answers a query in a test, where RingtoneManager cannot hand one over at all.
     */
    private fun displayName(context: Context, uri: Uri): String? = try {
        context.contentResolver
            .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (e: Exception) { null }

    fun save(context: Context, uri: Uri) {
        require(uri.scheme == "content") { "Choose a device alarm sound" }
        val name = displayName(context, uri)
        require(prefs(context).edit().putString("uri", uri.toString())
            .putString("name", name).commit()) { "Sound could not be saved" }
        AlarmBootMirror.sound(context)
        AlarmBootAudio.refresh(context)
    }
    fun useDefault(context: Context) {
        prefs(context).edit().remove("uri").remove("name").commit()
        AlarmBootMirror.sound(context); AlarmBootAudio.refresh(context)
    }
    /**
     * What the screen shows for the current choice. The name comes from what was stored when the
     * tone was chosen, so an alarm saved before names were stored still reads as a choice rather
     * than an empty line, and nothing here reaches for a Ringtone.
     */
    fun label(context: Context): String {
        val uri = selected(context) ?: return "phone default alarm sound"
        return prefs(context).getString("name", null) ?: "chosen device alarm sound"
    }
}
