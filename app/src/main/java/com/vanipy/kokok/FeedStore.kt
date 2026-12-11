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

    /**
     * Ids of alarms cleared from history. Ids only, capped, never shown in the
     * app: they exist so a feed that still lists one cannot ring it again.
     */
    fun alarmGuard(context: Context): Set<String> {
        val raw = (prefs(context).getString("alarmTombstones", null) ?: return LinkedHashSet()).trim()
        val out = LinkedHashSet<String>()
        if (raw.startsWith("{")) {
            // 0.5.1 stored id -> time pairs; keep the ids and drop the times.
            val obj = JSONObject(raw)
            for (key in obj.keys()) out.add(key)
        } else if (raw.startsWith("[")) {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.getString(i))
        }
        return out
    }

    fun saveAlarmGuard(context: Context, ids: Set<String>) {
        val arr = JSONArray()
        for (id in ids) arr.put(id)
        prefs(context).edit().putString("alarmTombstones", arr.toString()).apply()
    }

    /**
     * Deletes terminal alarms (dismissed, canceled, missed) from storage and
     * keeps only their ids in the capped guard, so a feed that still lists one
     * can never ring it again. Scheduled alarms, a ringing alarm, reminders and
     * pairing are untouched. Returns how many records were deleted.
     */
    fun clearAlarmHistory(context: Context): Int {
        val stored = alarms(context)
        val plan = AlarmHistory.plan(stored)
        if (plan.cleared.isEmpty()) return 0
        saveAlarms(context, plan.kept)
        saveAlarmGuard(context,
            AlarmHistory.mergeGuard(alarmGuard(context), plan.cleared, AlarmHistory.MAX_GUARD))
        // 0.5.1 kept a copy of cleared records under this key; 0.5.2 keeps no copy.
        prefs(context).edit().remove("alarmArchive").apply()
        return plan.cleared.size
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
