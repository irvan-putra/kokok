package com.vanipy.kokok

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import java.util.TimeZone

/**
 * Fires when the OS delivers a scheduled reminder occurrence. Default path is
 * a heads-up notification with "again in N min" and "done" actions; swiping it
 * away also means "again" (a reminder you dismiss without acting on comes
 * back). ring=true hands the occurrence to the full kokok ringer instead.
 * Delivery from an exact alarm puts the app on the temporary allowlist, so
 * starting the foreground ring service here is the supported route.
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val def = ReminderStore.defs(context)[id] ?: return
        val now = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        val today = ReminderModel.dateString(now, tz)
        val state = ReminderStore.state(context, id)
        if (state.doneDates.contains(today)) {
            ReminderScheduler.scheduleNext(context, def)
            return
        }
        // an "again" fire that arrives early is a duplicate, not a new occurrence
        if (state.awaitingDate == today && state.snoozeUntilMillis > now) return
        state.awaitingDate = today
        state.snoozeUntilMillis = 0
        ReminderStore.saveState(context, id, state)

        if (def.ring) ringNow(context, def, today, now) else notify(context, def, state, now)
        // parks the next occurrence (tomorrow or later); "again" reschedules sooner
        ReminderScheduler.scheduleNext(context, def)
    }

    /**
     * One notification, three scores. A timed reminder is due now and offers "again". A check-in
     * has no hour: it carries the end of today as its deadline, counts that down in place, and
     * says what the run is worth. A quota carries its count and the day its window closes, and
     * does not count down, because a chronometer on a date months away reads as a number nobody
     * can use.
     */
    private fun notify(context: Context, def: ReminderModel.Reminder, state: ReminderModel.State,
                       now: Long) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(
            CHANNEL, "reminders", NotificationManager.IMPORTANCE_HIGH))

        val tz = TimeZone.getDefault()
        val openPi = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val againPi = actionIntent(context, def.id, ReminderActionReceiver.ACTION_AGAIN)
        val donePi = actionIntent(context, def.id, ReminderActionReceiver.ACTION_DONE)

        val title = def.label.ifEmpty {
            when {
                def.isCheckin -> "check-in"
                def.isQuota -> "stamps"
                else -> "reminder"
            }
        }
        val text = when {
            def.isCheckin -> ReminderModel.streak(state.doneDates, now, tz)
                .toString() + "-day run · time left today"
            def.isQuota -> ReminderModel.quotaCount(state.doneDates, def.windowStart, def.windowEnd)
                .toString() + " of " + def.target + " · closes " + def.windowEnd
            else -> "again in ${def.snoozeMinutes} min, or done"
        }
        // a check-in's deadline is tonight; a quota's is the day its window closes; a timed
        // reminder is due as it arrives
        val deadline = when {
            def.isCheckin -> ReminderModel.endOfDay(now, tz)
            def.isQuota -> ReminderModel.endOfDate(def.windowEnd, tz)
            else -> now
        }
        val againLabel = if (def.isCheckin || def.isQuota) "later today"
        else "again in ${def.snoozeMinutes} min"
        val doneLabel = if (def.isQuota) "stamp today" else "done"

        val builder = android.app.Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .setWhen(deadline)
            .setShowWhen(true)
            .setAutoCancel(false)
            .setContentIntent(openPi)
            // swiping the notification away means "remind me again", never "done"
            .setDeleteIntent(againPi)
            .addAction(0, againLabel, againPi)
            .addAction(0, doneLabel, donePi)
        if (def.isCheckin) {
            val body = checkinBody(def, state, now, tz)
            if (!CountdownLayout.apply(builder, context, body.label, body.detail, body.deadline)) {
                CountdownLayout.systemChronometer(builder, body.deadline)
            }
        }
        nm.notify(("rem:${def.id}").hashCode(), builder.build())
    }

    private fun ringNow(context: Context, def: ReminderModel.Reminder, today: String, now: Long) {
        // a ringing reminder occurrence becomes a local alarm so the existing
        // ringer, snooze and dismiss flow owns it verbatim; the local flag
        // keeps it outside feed cancellation
        val occId = "rem:${def.id}@$today"
        val alarms = FeedStore.alarms(context)
        alarms[occId] = FeedStore.StoredAlarm(occId, def.label, now, def.snoozeMinutes, "fired", local = true)
        FeedStore.saveAlarms(context, alarms)

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kokok:ring").acquire(60_000)
        context.startForegroundService(Intent(context, AlarmRingService::class.java)
            .putExtra("id", occId).putExtra("label", def.label).putExtra("snooze", def.snoozeMinutes))
    }

    private fun actionIntent(context: Context, id: String, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, ("rem:$id").hashCode() xor action.hashCode(),
            Intent(context, ReminderActionReceiver::class.java)
                .setAction(action)
                .putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val CHANNEL = "reminders"

        /** What a check-in's body says, and what its number counts down to. */
        class CheckinBody(val label: String, val detail: String, val deadline: Long)

        /**
         * The label and the number for a check-in. A slotted one counts down to whatever comes
         * first: the end of the cooldown that unlocks the next slot, or the end of the day once
         * the day's completions are used up. A plain one counts down to the end of the day.
         */
        fun checkinBody(def: ReminderModel.Reminder, state: ReminderModel.State, now: Long,
                        tz: TimeZone): CheckinBody {
            val endOfDay = ReminderModel.endOfDay(now, tz)
            val doneToday = state.countOn(ReminderModel.dateString(now, tz))
            val available = ReminderModel.nextAvailableMillis(def, state, now, tz)
            val cooling = available > now && available < endOfDay
            val slot = ReminderModel.slotName(def, state, now, tz)
            val what = when {
                slot.isNotEmpty() -> slot
                cooling -> "next one"
                else -> "time left today"
            }
            val score = if (def.isSlotted()) "$doneToday of ${def.perDay} today"
            else ReminderModel.streak(state.doneDates, now, tz).toString() + "-day run"
            val detail = if (def.isSlotted()) "${def.perDay} a day, ${def.minGapMinutes / 60}h apart"
            else "done keeps the run"
            return CheckinBody("$what · $score", detail, if (cooling) available else endOfDay)
        }
    }
}
