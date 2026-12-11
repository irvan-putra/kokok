package com.vanipy.kokok

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent alarm + sync state in SharedPreferences. The application sets
 * the same ordinary context as actual signed 0.1.4. Runtime qualification showed
 * its data is credential-protected despite the old manifest default. Do not move
 * these files or claim pre-unlock recovery without an actual migration gate.
 */
object FeedStore {
    data class StoredAlarm @JvmOverloads constructor(
        val id: String,
        val label: String,
        val atMillis: Long,
        val snooze: Int,
        val status: String, // scheduled | fired | dismissed | canceled
        val local: Boolean = false, // created on-device (test alarm), not feed-managed
        val snoozed: Boolean = false, // locally selected next ring, never reset by feed refresh
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("feed", Context.MODE_PRIVATE)

    fun alarms(context: Context): MutableMap<String, StoredAlarm> {
        val raw = AlarmBootMirror.alarms(context)
        val obj = JSONObject(raw)
        val out = LinkedHashMap<String, StoredAlarm>()
        for (key in obj.keys()) {
            val a = obj.getJSONObject(key)
            out[key] = StoredAlarm(
                a.getString("id"),
                a.optString("label", ""),
                a.getLong("atMillis"),
                a.optInt("snooze", 9),
                a.getString("status"),
                a.optBoolean("local", false),
                a.optBoolean("snoozed", false),
            )
        }
        return out
    }

    fun saveAlarms(context: Context, alarms: Map<String, StoredAlarm>) {
        val obj = JSONObject()
        for ((key, a) in alarms) {
            obj.put(key, JSONObject()
                .put("id", a.id)
                .put("label", a.label)
                .put("atMillis", a.atMillis)
                .put("snooze", a.snooze)
                .put("status", a.status)
                .put("local", a.local)
                .put("snoozed", a.snoozed))
        }
        AlarmBootMirror.saveAlarms(context, obj.toString())
    }

    private fun alarmJson(a: StoredAlarm): JSONObject = JSONObject()
        .put("id", a.id)
        .put("label", a.label)
        .put("atMillis", a.atMillis)
        .put("snooze", a.snooze)
        .put("status", a.status)
        .put("local", a.local)
        .put("snoozed", a.snoozed)

    private fun alarmFrom(o: JSONObject): StoredAlarm = StoredAlarm(
        o.getString("id"),
        o.optString("label", ""),
        o.getLong("atMillis"),
        o.optInt("snooze", 9),
        o.getString("status"),
        o.optBoolean("local", false),
        o.optBoolean("snoozed", false),
    )

    /** Cleared alarm history, newest first, capped. Archived, never deleted. */
    fun alarmArchive(context: Context): List<StoredAlarm> {
        val arr = JSONArray(prefs(context).getString("alarmArchive", "[]") ?: "[]")
        val out = ArrayList<StoredAlarm>()
        for (i in 0 until arr.length()) out.add(alarmFrom(arr.getJSONObject(i)))
        return out
    }

    fun saveAlarmArchive(context: Context, list: List<StoredAlarm>) {
        val arr = JSONArray()
        for (a in list) arr.put(alarmJson(a))
        prefs(context).edit().putString("alarmArchive", arr.toString()).apply()
    }

    /** Ids of cleared history that must never ring again, with the time they were cleared for. */
    fun alarmTombstones(context: Context): Map<String, Long> {
        val obj = JSONObject(prefs(context).getString("alarmTombstones", "{}") ?: "{}")
        val out = LinkedHashMap<String, Long>()
        for (key in obj.keys()) out[key] = obj.optLong(key, 0L)
        return out
    }

    fun saveAlarmTombstones(context: Context, tombstones: Map<String, Long>) {
        val obj = JSONObject()
        for ((id, at) in tombstones) obj.put(id, at)
        prefs(context).edit().putString("alarmTombstones", obj.toString()).apply()
    }

    /**
     * Moves terminal alarms (dismissed, canceled, missed) out of the alarm list
     * into the archive, and tombstones their ids so a feed that still lists one
     * can never ring it again. Scheduled alarms, ringing alarms, reminders and
     * pairing are untouched. Returns how many records were archived.
     */
    fun clearAlarmHistory(context: Context): Int {
        val stored = alarms(context)
        val plan = AlarmHistory.plan(stored)
        if (plan.cleared.isEmpty()) return 0
        saveAlarms(context, plan.kept)
        saveAlarmArchive(context,
            AlarmHistory.mergeArchive(alarmArchive(context), plan.cleared, AlarmHistory.MAX_ARCHIVE))
        saveAlarmTombstones(context,
            AlarmHistory.mergeTombstones(alarmTombstones(context), plan.cleared, AlarmHistory.MAX_TOMBSTONES))
        return plan.cleared.size
    }

    /** Puts archived records back into the alarm list. Tombstones stay, so none can ring again. */
    fun restoreAlarmArchive(context: Context): Int {
        val archive = alarmArchive(context)
        if (archive.isEmpty()) return 0
        val stored = alarms(context)
        var restored = 0
        for ((id, record) in AlarmHistory.restored(archive)) {
            if (!stored.containsKey(id)) {
                stored[id] = record
                restored++
            }
        }
        saveAlarms(context, stored)
        saveAlarmArchive(context, emptyList())
        return restored
    }

    var Context.lastAppliedRev: Long
        get() = prefs(this).getLong("lastAppliedRev", 0L)
        set(v) = prefs(this).edit().putLong("lastAppliedRev", v).apply()

    var Context.feedUrl: String
        get() = prefs(this).getString("feedUrl", "") ?: ""
        set(v) = prefs(this).edit().putString("feedUrl", v).apply()

    var Context.verifyKeyset: String
        get() = prefs(this).getString("verifyKeyset", "") ?: ""
        set(v) = prefs(this).edit().putString("verifyKeyset", v).apply()

    var Context.appKeyset: String?
        get() = prefs(this).getString("appKeyset", null)
        set(v) = prefs(this).edit().putString("appKeyset", v).apply()

    var Context.lastSyncAt: Long
        get() = prefs(this).getLong("lastSyncAt", 0L)
        set(v) = prefs(this).edit().putLong("lastSyncAt", v).apply()

    var Context.lastSyncStatus: String
        get() = prefs(this).getString("lastSyncStatus", "") ?: ""
        set(v) = prefs(this).edit().putString("lastSyncStatus", v).apply()

    // Validators of the last feed that was applied, so the next sync can ask
    // "still the same?" and skip the download when the host answers 304.
    var Context.feedEtag: String
        get() = prefs(this).getString("feedEtag", "") ?: ""
        set(v) = prefs(this).edit().putString("feedEtag", v).apply()

    var Context.feedLastModified: String
        get() = prefs(this).getString("feedLastModified", "") ?: ""
        set(v) = prefs(this).edit().putString("feedLastModified", v).apply()
}
