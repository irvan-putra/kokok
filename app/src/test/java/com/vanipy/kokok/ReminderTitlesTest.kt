package com.vanipy.kokok

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What a reminder with no label of its own calls itself, and what happens when the countdown body
 * cannot be built. Both are the app's own words: a quota that says "stamps" and a timed reminder
 * that says "reminder" are the fallbacks a publisher's unlabelled entry lands on, and the system
 * chronometer is the notification that still counts down when the custom body cannot be made.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderTitlesTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private val originalBuild = CountdownLayout.build

    @Before
    fun reset() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
    }

    @After
    fun restore() {
        CountdownLayout.build = originalBuild
    }

    private fun post(def: ReminderModel.Reminder): Notification {
        ReminderStore.saveDefs(context, mapOf(def.id to def))
        ReminderReceiver().onReceive(context, Intent().putExtra("id", def.id))
        val posted = shadowOf(notifications).allNotifications
        assertTrue("the reminder has to post a notification", posted.isNotEmpty())
        return posted.last()
    }

    private fun title(notification: Notification) =
        notification.extras.getString(Notification.EXTRA_TITLE)

    @Test
    fun anUnlabelledQuotaCallsItselfStamps() {
        val quota = ReminderModel.Reminder(
            "q1", "", 9, 0, emptySet(), 10, false,
            ReminderModel.KIND_QUOTA, 5, ReminderModel.dateString(System.currentTimeMillis() + 86_400_000L,
                java.util.TimeZone.getDefault()),
            ReminderModel.dateString(System.currentTimeMillis(), java.util.TimeZone.getDefault()),
        )
        assertEquals("stamps", title(post(quota)))
    }

    @Test
    fun anUnlabelledTimedReminderCallsItselfReminder() {
        val timed = ReminderModel.Reminder("t1", "", 9, 0, emptySet(), 10, false)
        assertEquals("reminder", title(post(timed)))
    }

    @Test
    fun aCheckinWhoseBodyCannotBeBuiltStillCountsDownInTheSystemSlot() {
        CountdownLayout.build = { null }
        val checkin = ReminderModel.Reminder(
            "c1", "stand up", 9, 0, emptySet(), 10, false,
            ReminderModel.KIND_CHECKIN, 1, "", "",
        )
        val notification = post(checkin)
        assertTrue(
            "the fallback still has to count down",
            notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false),
        )
    }
}
