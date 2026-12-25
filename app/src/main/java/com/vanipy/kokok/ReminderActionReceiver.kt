package com.vanipy.kokok

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.TimeZone

/** Handles the two reminder actions. "done" ends the awaiting occurrence for
 *  good; "again" (including swiping the notification away) re-fires it after
 *  the reminder's snooze minutes. */
class ReminderActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val def = ReminderStore.defs(context)[id] ?: return
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(("rem:$id").hashCode())

        val now = System.currentTimeMillis()
        val state = ReminderStore.state(context, id)
        when (intent.action) {
            ACTION_DONE -> {
                if (state.awaitingDate.isNotEmpty()) {
                    val day = state.awaitingDate
                    // count it before marking the day, so the first completion of the day is
                    // 1 and not 2; the instant is what the cooldown runs from
                    state.counts[day] = state.countOn(day) + 1
                    state.lastMillis[day] = now
                    state.doneDates.add(day)
                }
                state.awaitingDate = ""
                state.snoozeUntilMillis = 0
            }
            ACTION_AGAIN -> {
                val today = ReminderModel.dateString(now, TimeZone.getDefault())
                // only an occurrence still awaiting the user can come back
                if (state.awaitingDate == today) {
                    state.snoozeUntilMillis = now + def.snoozeMinutes * 60_000L
                    // replaces the fired notification with the same reminder counting
                    // down to the next fire, the way a puzzle app shows its deadline
                    val againText = if (def.isCheckin || def.isQuota) "later today"
                    else "rings again in ${def.snoozeMinutes} min"
                    CountdownNotification.show(context, "rem:$id",
                        def.label.ifEmpty { if (def.isCheckin) "check-in" else "reminder" },
                        againText, "tap to open kokok", state.snoozeUntilMillis)
                }
            }
            else -> return
        }
        ReminderStore.saveState(context, id, state)
        ReminderScheduler.scheduleNext(context, def)
    }

    companion object {
        const val ACTION_DONE = "com.vanipy.kokok.REMINDER_DONE"
        const val ACTION_AGAIN = "com.vanipy.kokok.REMINDER_AGAIN"
    }
}
