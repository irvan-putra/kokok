package com.vanipy.kokok

import android.content.Context
import android.os.UserManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Night noise levels: one-minute averages and peaks only, never audio. Kept in a
 *  credential-protected file apart from the alarm store, the sleep store and the feed. */
object NightNoiseStore {
    const val MAX_NIGHTS = 14
    internal fun file(c: Context): java.io.File {
        check(!c.isDeviceProtectedStorage) { "Night noise records require credential-protected context" }
        return java.io.File(c.filesDir, "night-noise-private.json")
    }
    fun unlocked(c: Context) = c.getSystemService(UserManager::class.java).isUserUnlocked

    private fun load(c: Context): JSONObject = try {
        JSONObject(android.util.AtomicFile(file(c)).readFully().toString(Charsets.UTF_8))
    } catch (e: java.io.FileNotFoundException) { JSONObject() }
    catch (e: Exception) { JSONObject().put("status", "Stored night noise data could not be read.") }

    /** The atomic file the store writes through. A test swaps it for one whose write fails, which is
     *  the only way to see the rollback: a full disk cannot be asked for on demand. */
    internal var atomicFor: (java.io.File) -> android.util.AtomicFile = { android.util.AtomicFile(it) }

    // Every caller has already refused a locked phone, so the write itself does not check again.
    private fun save(c: Context, data: JSONObject) {
        val target = file(c); target.parentFile!!.mkdirs()
        val atomic = atomicFor(target)
        val stream = atomic.startWrite()
        try { stream.write(data.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }

    @Synchronized fun status(c: Context): String =
        if (unlocked(c)) load(c).optString("status", "Off. Not listening. No sound levels collected by kokok.")
        else "Unlock phone to view night noise records."

    @Synchronized fun setStatus(c: Context, message: String) {
        if (!unlocked(c)) return
        save(c, load(c).put("status", message))
    }

    @Synchronized fun beginSession(c: Context, start: Long, snore: Boolean = false) {
        if (!unlocked(c)) return
        val d = load(c)
        val old = d.optJSONArray("nights") ?: JSONArray()
        val list = (0 until old.length()).map { old.getJSONObject(it) }.toMutableList()
        list.add(0, JSONObject().put("start", start).put("end", 0L).put("minutes", JSONArray())
            .put("snore", snore).put("snoreMinutes", JSONArray()))
        d.put("nights", JSONArray(list.take(MAX_NIGHTS)))
        save(c, d)
    }

    @Synchronized fun appendMinute(c: Context, start: Long, m: NightNoiseModel.Minute) {
        if (!unlocked(c)) return
        val d = load(c)
        val nights = d.optJSONArray("nights") ?: return
        for (i in 0 until nights.length()) {
            val n = nights.getJSONObject(i)
            if (n.optLong("start") == start) {
                n.getJSONArray("minutes").put(JSONArray().put(m.minute)
                    .put(Math.round(m.avgDb * 10) / 10.0).put(Math.round(m.maxDb * 10) / 10.0))
                save(c, d); return
            }
        }
    }

    @Synchronized fun appendSnore(c: Context, start: Long, m: NightNoiseModel.SnoreMinute) {
        if (!unlocked(c)) return
        val d = load(c)
        val nights = d.optJSONArray("nights") ?: return
        for (i in 0 until nights.length()) {
            val n = nights.getJSONObject(i)
            if (n.optLong("start") == start) {
                val a = n.optJSONArray("snoreMinutes") ?: JSONArray().also { n.put("snoreMinutes", it) }
                a.put(JSONArray().put(m.minute).put(Math.round(m.fraction * 100) / 100.0).put(Math.round(m.peak * 100) / 100.0))
                save(c, d); return
            }
        }
    }

    @Synchronized fun endSession(c: Context, start: Long, end: Long, message: String) {
        if (!unlocked(c)) return
        val d = load(c)
        val nights = d.optJSONArray("nights")
        if (nights != null) for (i in 0 until nights.length()) {
            val n = nights.getJSONObject(i)
            if (n.optLong("start") == start) n.put("end", end)
        }
        save(c, d.put("status", message))
    }

    /** A session the app still lists as open while the service is not running was ended by the phone. */
    @Synchronized fun closeStale(c: Context) {
        if (!unlocked(c)) return
        val d = load(c)
        val nights = d.optJSONArray("nights") ?: return
        var changed = false
        for (i in 0 until nights.length()) {
            val n = nights.getJSONObject(i)
            if (n.optLong("end") == 0L) {
                val mins = n.getJSONArray("minutes")
                val last = if (mins.length() > 0) (mins.getJSONArray(mins.length() - 1).getLong(0) + 1) * 60000L else n.getLong("start")
                n.put("end", last); changed = true
            }
        }
        if (changed) save(c, d.put("status", "Stopped. Android or a restart ended the last session before you did; levels up to then are kept."))
    }

    @Synchronized fun clear(c: Context) {
        if (!unlocked(c)) return
        save(c, load(c).also { it.remove("nights") })
    }

    private fun minutes(n: JSONObject): List<NightNoiseModel.Minute> {
        val a = n.optJSONArray("minutes") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONArray(it) }
            .map { NightNoiseModel.Minute(it.getLong(0), it.getDouble(1), it.getDouble(2)) }
    }

    private fun snoreMinutes(n: JSONObject): List<NightNoiseModel.SnoreMinute> {
        val a = n.optJSONArray("snoreMinutes") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONArray(it) }
            .map { NightNoiseModel.SnoreMinute(it.getLong(0), it.getDouble(1), it.getDouble(2)) }
    }

    @Synchronized fun summary(c: Context): String {
        if (!unlocked(c)) return "Unlock phone to view night noise records."
        val d = load(c)
        val df = SimpleDateFormat("EEE d MMM HH:mm", Locale.US)
        val out = StringBuilder("kokok night noise levels. Sound levels only, no recordings, no words. Any snoring figure is an experimental on-phone estimate from a general sound model, never trained on your voice. No sleep detection.\n")
        out.append(status(c)).append('\n')
        val nights = d.optJSONArray("nights")
        if (nights == null || nights.length() == 0) out.append("No night recorded.\n")
        else for (i in 0 until nights.length()) {
            val n = nights.getJSONObject(i)
            val s = NightNoiseModel.summarize(minutes(n))
            val end = n.optLong("end")
            out.append(df.format(Date(n.getLong("start")))).append(if (end == 0L) " (still open)" else " to " + df.format(Date(end))).append(": ")
            if (s.minutes == 0) out.append("no levels recorded.\n")
            else out.append(s.minutes).append(" min, typical ").append(Math.round(s.medianDb)).append(" dBFS, ")
                .append(s.louderPeriods).append(" louder period(s) (").append(s.louderMinutes).append(" min, at least ")
                .append(NightNoiseModel.LOUD_MARGIN_DB.toInt()).append(" dB above typical), loudest ").append(Math.round(s.loudestDb)).append(" dBFS.\n")
            if (n.optBoolean("snore", false)) {
                val sn = NightNoiseModel.summarizeSnore(snoreMinutes(n))
                out.append("   Experimental snoring estimate: ").append(sn.snoringMinutes).append(" snoring-like minute(s) in ")
                    .append(sn.periods).append(" stretch(es) out of ").append(sn.minutes).append(" analyzed. May be wrong in both directions.\n")
            }
        }
        out.append("dBFS is relative to this phone's microphone, not calibrated room noise. A silent minute can mean another app held the microphone. Alarm times are unchanged.")
        return out.toString()
    }
}
