package com.vanipy.kokok

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
 * The receivers as Android calls them: one intent in, the store and the scheduler out. Each test
 * names the intent the OS would deliver and asserts on what the receiver left behind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceiverDriveTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val today get() = ReminderModel.dateString(System.currentTimeMillis(), TimeZone.getDefault())

    private fun reminder(id: String = "r1", ring: Boolean = false) = ReminderModel.Reminder(
        id, "stand up", 9, 30, emptySet(), 10, ring)

    private fun saveReminder(def: ReminderModel.Reminder) {
        ReminderStore.saveDefs(context, mapOf(def.id to def))
    }

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        NightNoiseService.active = false
    }

    @Test
    fun aReminderPostsItsNotificationAndParksTheNextOccurrence() {
        saveReminder(reminder())
        ReminderReceiver().onReceive(context, Intent().putExtra("id", "r1"))
        assertEquals(today, ReminderStore.state(context, "r1").awaitingDate)
        assertEquals(1, shadowOf(notifications).allNotifications.size)
        assertTrue(shadowOf(alarms).scheduledAlarms.isNotEmpty())
    }

    @Test
    fun aRingingReminderBecomesALocalAlarmForTheRinger() {
        saveReminder(reminder(ring = true))
        ReminderReceiver().onReceive(context, Intent().putExtra("id", "r1"))
        val occurrence = FeedStore.alarms(context)["rem:r1@$today"]
        assertNotNull(occurrence)
        assertEquals("fired", occurrence!!.status)
        assertTrue(occurrence.local)
        assertNotNull(shadowOf(context).nextStartedService)
    }

    @Test
    fun aReminderDoneTodayOnlySchedulesItsNextOccurrence() {
        saveReminder(reminder())
        val state = ReminderStore.state(context, "r1").apply { doneDates.add(today) }
        ReminderStore.saveState(context, "r1", state)
        ReminderReceiver().onReceive(context, Intent().putExtra("id", "r1"))
        assertEquals(0, shadowOf(notifications).allNotifications.size)
        assertTrue(FeedStore.alarms(context).isEmpty())
    }

    @Test
    fun anEarlyAgainFireIsADuplicateAndIsIgnored() {
        saveReminder(reminder())
        val until = System.currentTimeMillis() + 600_000
        val state = ReminderStore.state(context, "r1").apply {
            awaitingDate = today
            snoozeUntilMillis = until
        }
        ReminderStore.saveState(context, "r1", state)
        ReminderReceiver().onReceive(context, Intent().putExtra("id", "r1"))
        assertEquals(until, ReminderStore.state(context, "r1").snoozeUntilMillis)
        assertEquals(0, shadowOf(notifications).allNotifications.size)
    }

    @Test
    fun anUnknownReminderIdDoesNothing() {
        ReminderReceiver().onReceive(context, Intent().putExtra("id", "nope"))
        ReminderReceiver().onReceive(context, Intent())
        assertEquals(0, shadowOf(notifications).allNotifications.size)
    }

    @Test
    fun reminderActionsMarkDoneAndComeBackAgain() {
        saveReminder(reminder())
        val awaiting = ReminderStore.state(context, "r1").apply { awaitingDate = today }
        ReminderStore.saveState(context, "r1", awaiting)

        ReminderActionReceiver().onReceive(context, Intent(ReminderActionReceiver.ACTION_AGAIN)
            .putExtra("id", "r1"))
        assertTrue(ReminderStore.state(context, "r1").snoozeUntilMillis > System.currentTimeMillis())

        ReminderActionReceiver().onReceive(context, Intent(ReminderActionReceiver.ACTION_DONE)
            .putExtra("id", "r1"))
        val after = ReminderStore.state(context, "r1")
        assertTrue(after.doneDates.contains(today))
        assertEquals("", after.awaitingDate)
        assertEquals(0L, after.snoozeUntilMillis)

        ReminderActionReceiver().onReceive(context, Intent("something.else").putExtra("id", "r1"))
        ReminderActionReceiver().onReceive(context, Intent(ReminderActionReceiver.ACTION_DONE)
            .putExtra("id", "unknown"))
    }

    @Test
    fun snoozeMovesTheAlarmAndDismissEndsIt() {
        val now = System.currentTimeMillis()
        FeedStore.saveAlarms(context, mapOf(
            "a" to FeedStore.StoredAlarm("a", "wake", now, 7, "fired")))
        SnoozeReceiver().onReceive(context, Intent().putExtra("id", "a").putExtra("snooze", 5))
        val snoozed = FeedStore.alarms(context)["a"]!!
        assertEquals("scheduled", snoozed.status)
        assertTrue(snoozed.snoozed)
        assertTrue(snoozed.atMillis > now)

        DismissReceiver().onReceive(context, Intent().putExtra("id", "a"))
        assertEquals("dismissed", FeedStore.alarms(context)["a"]!!.status)

        SnoozeReceiver().onReceive(context, Intent().putExtra("id", "missing"))
        DismissReceiver().onReceive(context, Intent().putExtra("id", "missing"))
        SnoozeReceiver().onReceive(context, Intent())
        DismissReceiver().onReceive(context, Intent())
    }

    @Test
    fun anAlarmIntentMarksItFiredAndOnlyAScheduledOne() {
        val now = System.currentTimeMillis()
        FeedStore.saveAlarms(context, mapOf(
            "s" to FeedStore.StoredAlarm("s", "wake", now, 7, "scheduled"),
            "d" to FeedStore.StoredAlarm("d", "done", now, 7, "dismissed")))
        AlarmReceiver().onReceive(context, Intent().putExtra("id", "s").putExtra("label", "wake"))
        assertEquals("fired", FeedStore.alarms(context)["s"]!!.status)
        AlarmReceiver().onReceive(context, Intent().putExtra("id", "d"))
        assertEquals("dismissed", FeedStore.alarms(context)["d"]!!.status)
        AlarmReceiver().onReceive(context, Intent().putExtra("id", "absent"))
        AlarmReceiver().onReceive(context, Intent())
    }

    @Test
    fun bootReschedulesEveryScheduledAlarmAndRingsPastDueOnesNow() {
        val now = System.currentTimeMillis()
        FeedStore.saveAlarms(context, mapOf(
            "later" to FeedStore.StoredAlarm("later", "wake", now + 3_600_000, 7, "scheduled"),
            "late" to FeedStore.StoredAlarm("late", "missed", now - 3_600_000, 7, "scheduled"),
            "done" to FeedStore.StoredAlarm("done", "done", now + 3_600_000, 7, "dismissed")))
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(2, shadowOf(alarms).scheduledAlarms.size)

        val before = shadowOf(alarms).scheduledAlarms.size
        BootReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        BootReceiver().onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))
        BootReceiver().onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        BootReceiver().onReceive(context, Intent("unrelated.action"))
        BootReceiver().onReceive(context, Intent()) // an intent with no action at all
        assertTrue(shadowOf(alarms).scheduledAlarms.size >= before)
    }

    @Test
    fun reminderRestoreSchedulesEachReminderAfterEveryActionItWatches() {
        saveReminder(reminder("a"))
        saveReminder(reminder("b", ring = true))
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                "android.intent.action.USER_UNLOCKED", Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, "unrelated.action")) {
            ReminderRestoreReceiver().onReceive(context, Intent(action))
        }
        assertTrue(shadowOf(alarms).scheduledAlarms.isNotEmpty())
    }

}
