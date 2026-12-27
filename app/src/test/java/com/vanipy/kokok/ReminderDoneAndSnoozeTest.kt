package com.vanipy.kokok

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.TimeZone

/**
 * The two reminder states that only a real day can produce: an occurrence already done today, and
 * one waiting for its "again" fire. The receiver has to leave the first alone and park the next day,
 * and the screen has to say "again 09:15" rather than "waiting for you".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderDoneAndSnoozeTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val today get() = ReminderModel.dateString(System.currentTimeMillis(), TimeZone.getDefault())

    @Before
    fun reset() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
    }

    private fun reminder(id: String = "r1") =
        ReminderModel.Reminder(id, "stand up", 9, 15, emptySet(), 10, false)

    @Test
    fun anOccurrenceAlreadyDoneTodayIsNotPostedAgain() {
        ReminderStore.saveDefs(context, mapOf("r1" to reminder()))
        val state = ReminderStore.state(context, "r1")
        state.doneDates.add(today)
        ReminderStore.saveState(context, "r1", state)

        ReminderReceiver().onReceive(context, Intent().putExtra("id", "r1"))

        assertTrue("nothing is posted for a day already done", shadowOf(notifications).allNotifications.isEmpty())
        assertTrue("the next occurrence is still parked", shadowOf(alarms).scheduledAlarms.isNotEmpty())
    }

    @Test
    fun aSnoozedReminderSaysWhenItComesBack() {
        ReminderStore.saveDefs(context, mapOf("r1" to reminder()))
        val state = ReminderStore.state(context, "r1")
        state.awaitingDate = today
        state.snoozeUntilMillis = System.currentTimeMillis() + 3_600_000
        ReminderStore.saveState(context, "r1", state)

        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        activity.showSection("reminders")
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById(android.R.id.content))

        val row = texts.firstOrNull { it.contains("stand up") }
        assertTrue("the reminder has a row, got: $texts", row != null)
        assertTrue("a snoozed reminder says when it returns, got: $row", row!!.contains("(again "))
        assertFalse("and not that it is merely waiting", row.contains("waiting for you"))
    }
}
