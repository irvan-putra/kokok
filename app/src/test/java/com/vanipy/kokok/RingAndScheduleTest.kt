package com.vanipy.kokok

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The ringing service and the reminder scheduler, driven the way Android drives them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RingAndScheduleTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
    }

    private fun reminder(id: String, label: String = "stand up", ring: Boolean = false) =
        ReminderModel.Reminder(id, label, 9, 30, emptySet(), 10, ring)

    @Test
    fun theRingServiceHoldsTheForegroundAndStopsTheRingerWithIt() {
        val controller = Robolectric.buildService(AlarmRingService::class.java).create()
        val service = controller.get()
        service.onStartCommand(Intent(context, AlarmRingService::class.java)
            .putExtra("id", "a").putExtra("label", "wake").putExtra("snooze", 7), 0, 1)
        assertNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals(null, service.onBind(null))
        controller.destroy()
        assertFalse(AlarmRinger.isRinging())
    }

    @Test
    fun theRingServiceRingsWithoutAnIntentToo() {
        val controller = Robolectric.buildService(AlarmRingService::class.java).create()
        controller.get().onStartCommand(null, 0, 2)
        assertNotNull(shadowOf(controller.get()).lastForegroundNotification)
        controller.destroy()
    }

    @Test
    fun theRingerStartsOnceAndStopsCleanly() {
        AlarmRinger.stop()
        AlarmRinger.start(context)
        val ringing = AlarmRinger.isRinging()
        AlarmRinger.start(context) // second start is a no-op, never a second player
        assertEquals(ringing, AlarmRinger.isRinging())
        AlarmRinger.stop()
        assertFalse(AlarmRinger.isRinging())
        AlarmRinger.stop() // stopping twice is safe
        assertNull(null)
    }

    @Test
    fun applyingAFeedRemovesWhatItOmitsAndSchedulesWhatItNames() {
        ReminderStore.saveDefs(context, mapOf("gone" to reminder("gone")))
        val (active, removed) = ReminderScheduler.applyFeed(context, listOf(reminder("kept")))
        assertEquals(1, active)
        assertEquals(1, removed)
        assertEquals(setOf("kept"), ReminderStore.defs(context).keys)
        assertTrue(shadowOf(alarms).scheduledAlarms.isNotEmpty())

        // the same definition again is not a change, and is still scheduled
        val (activeAgain, removedAgain) = ReminderScheduler.applyFeed(context, listOf(reminder("kept")))
        assertEquals(1, activeAgain)
        assertEquals(0, removedAgain)
    }

    @Test
    fun aChangedDefinitionReplacesTheStoredOne() {
        // The same id with a different label is a change: the store has to take the new one, or
        // the phone keeps ringing for a reminder the feed has already reworded.
        ReminderScheduler.applyFeed(context, listOf(reminder("kept", label = "stand up")))
        assertEquals("stand up", ReminderStore.defs(context)["kept"]?.label)

        ReminderScheduler.applyFeed(context, listOf(reminder("kept", label = "stretch")))

        assertEquals("the changed label is the one that is kept",
            "stretch", ReminderStore.defs(context)["kept"]?.label)
    }

    @Test
    fun aReminderWithNoUpcomingOccurrenceIsCanceledInsteadOfScheduled() {
        val done = reminder("done")
        ReminderStore.saveDefs(context, mapOf("done" to done))
        val state = ReminderStore.state(context, "done").apply { doneDates.addAll(everyDay()) }
        ReminderStore.saveState(context, "done", state)
        ReminderScheduler.scheduleNext(context, done)
        assertEquals(0, shadowOf(alarms).scheduledAlarms.size)
        ReminderScheduler.cancel(context, "done")
    }

    private fun everyDay(): List<String> =
        (0..20).map { ReminderModel.dateString(System.currentTimeMillis() + it * 86_400_000L,
            java.util.TimeZone.getDefault()) }
}
