package com.vanipy.kokok

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.TimeZone

/**
 * The countdown notification is only correct if SystemUI is handed the three things it
 * reads to draw a live timer: the deadline as `when`, usesChronometer, and
 * chronometerCountDown. These assert the flags the framework itself renders from, so the
 * test fails if the notification would show a static timestamp instead of a countdown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CountdownNotificationTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val nm get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before
    fun reset() {
        FeedStore.saveAlarms(context, emptyMap())
        ReminderStore.saveDefs(context, emptyMap())
        nm.cancelAll()
    }

    private fun posted(id: Int): Notification {
        val n = shadowOf(nm).getNotification(id)
        assertTrue("no notification posted with id $id", n != null)
        return n!!
    }

    private fun assertCountsDownTo(notif: Notification, deadline: Long) {
        assertEquals(deadline, notif.`when`)
        assertTrue(notif.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notif.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
    }

    @Test
    fun theDeadlineIsTheSystemChronometersAndItIsSilent() {
        val deadline = System.currentTimeMillis() + 8 * 60_000L
        CountdownNotification.show(context, "k", "wake", "rings again in 8 min", deadline)

        val notif = posted("k".hashCode())
        assertCountsDownTo(notif, deadline)
        assertEquals("wake", notif.extras.getCharSequence(Notification.EXTRA_TITLE).toString())

        val channel = nm.getNotificationChannel(CountdownNotification.CHANNEL)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull("a countdown must not make a sound", channel.sound)
    }

    @Test
    fun snoozingAnAlarmPostsTheCountdownToItsReRing() {
        val now = System.currentTimeMillis()
        val stored = FeedStore.alarms(context)
        stored["a"] = FeedStore.StoredAlarm("a", "wake", now, 9, "fired")
        FeedStore.saveAlarms(context, stored)

        SnoozeReceiver().onReceive(context, Intent()
            .putExtra("id", "a")
            .putExtra("snooze", 9))

        val notif = posted("a".hashCode())
        val alarm = FeedStore.alarms(context)["a"]!!
        assertEquals("scheduled", alarm.status)
        assertCountsDownTo(notif, alarm.atMillis)
    }

    @Test
    fun againOnAReminderPostsTheCountdownToItsNextFire() {
        val now = System.currentTimeMillis()
        val def = ReminderModel.Reminder("p", "puzzles", 11, 55, emptySet(), 60, false)
        ReminderStore.saveDefs(context, mapOf("p" to def))
        val state = ReminderModel.State()
        state.awaitingDate = ReminderModel.dateString(now, TimeZone.getDefault())
        ReminderStore.saveState(context, "p", state)

        ReminderActionReceiver().onReceive(context, Intent(ReminderActionReceiver.ACTION_AGAIN)
            .putExtra("id", "p"))

        val saved = ReminderStore.state(context, "p")
        assertTrue(saved.snoozeUntilMillis > now)
        assertCountsDownTo(posted("rem:p".hashCode()), saved.snoozeUntilMillis)
    }
}
