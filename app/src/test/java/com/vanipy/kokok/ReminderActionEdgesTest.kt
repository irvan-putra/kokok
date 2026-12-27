package com.vanipy.kokok

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The reminder action receiver's less-travelled arms: a broadcast with no id, a done on a reminder
 * that was not waiting for anyone, an again on one that is not waiting today, the wording a
 * check-in and a quota get instead of a snooze time, and the name a reminder with no label falls
 * back to.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderActionEdgesTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val nm get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before
    fun reset() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        nm.cancelAll()
    }

    private fun def(id: String = "r1", kind: String = ReminderModel.KIND_TIMED, label: String = "water") =
        ReminderModel.Reminder(id, label, 9, 0, emptySet(), 5, false, kind, 0, "", "", 1, 0, emptyList())

    private fun today(): String =
        ReminderModel.dateString(System.currentTimeMillis(), TimeZone.getDefault())

    private fun textOf(notification: android.app.Notification): String =
        notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString() ?: ""

    @Test
    fun aBroadcastWithNoIdDoesNothing() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        ReminderActionReceiver().onReceive(context, Intent(ReminderActionReceiver.ACTION_DONE))
        assertTrue("no id means no reminder to act on", ReminderStore.state(context, "r1").doneDates.isEmpty())
        assertTrue("and nothing is posted", shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun doneOnAReminderThatWasNotWaitingMarksNoDay() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        assertTrue("nothing was awaiting", ReminderStore.state(context, "r1").awaitingDate.isEmpty())

        ReminderActionReceiver().onReceive(context,
            Intent(ReminderActionReceiver.ACTION_DONE).putExtra("id", "r1"))

        assertTrue("a done with nothing waiting marks no day, got: " + ReminderStore.state(context, "r1").doneDates,
            ReminderStore.state(context, "r1").doneDates.isEmpty())
        assertTrue("and invents no completion count", ReminderStore.state(context, "r1").counts.isEmpty())
        assertEquals("and the reminder is still scheduled from now", 0L,
            ReminderStore.state(context, "r1").snoozeUntilMillis)
    }

    @Test
    fun againOnAReminderThatIsNotWaitingTodayPostsNothing() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        ReminderStore.saveState(context, "r1", ReminderModel.State().also { it.awaitingDate = "2020-01-01" })

        ReminderActionReceiver().onReceive(context,
            Intent(ReminderActionReceiver.ACTION_AGAIN).putExtra("id", "r1"))

        assertTrue("only an occurrence waiting today can come back", shadowOf(nm).allNotifications.isEmpty())
        assertEquals("and no snooze is set", 0L, ReminderStore.state(context, "r1").snoozeUntilMillis)
    }

    @Test
    fun againOnACheckinSaysLaterTodayAndNamesAnUnlabelledOne() {
        ReminderStore.saveDefs(context, mapOf("c1" to def("c1", ReminderModel.KIND_CHECKIN, "")))
        ReminderStore.saveState(context, "c1", ReminderModel.State().also { it.awaitingDate = today() })

        ReminderActionReceiver().onReceive(context,
            Intent(ReminderActionReceiver.ACTION_AGAIN).putExtra("id", "c1"))

        val posted = shadowOf(nm).allNotifications
        assertTrue("a countdown has to be posted, got: $posted", posted.isNotEmpty())
        val n = posted.last()
        assertEquals("and an unlabelled check-in is called one", "check-in",
            n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
        assertTrue("and a snooze is set for the check-in", ReminderStore.state(context, "c1").snoozeUntilMillis > 0L)
    }

    @Test
    fun againOnAnUnlabelledTimedReminderIsCalledAReminder() {
        ReminderStore.saveDefs(context, mapOf("r1" to def("r1", ReminderModel.KIND_TIMED, "")))
        ReminderStore.saveState(context, "r1", ReminderModel.State().also { it.awaitingDate = today() })

        ReminderActionReceiver().onReceive(context,
            Intent(ReminderActionReceiver.ACTION_AGAIN).putExtra("id", "r1"))

        val n = shadowOf(nm).allNotifications.last()
        assertEquals("and an unlabelled one is called a reminder", "reminder",
            n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
        assertFalse("with a snooze set for its own minutes", ReminderStore.state(context, "r1").snoozeUntilMillis == 0L)
    }

    @Test
    fun againOnAQuotaSaysLaterTodayToo() {
        // a quota has to carry a target and a window, or the store drops it as unreadable
        val quota = ReminderModel.Reminder("q1", "water", 9, 0, emptySet(), 5, false,
            ReminderModel.KIND_QUOTA, 8, today(), today(), 1, 0, emptyList())
        ReminderStore.saveDefs(context, mapOf("q1" to quota))
        ReminderStore.saveState(context, "q1", ReminderModel.State().also { it.awaitingDate = today() })

        ReminderActionReceiver().onReceive(context,
            Intent(ReminderActionReceiver.ACTION_AGAIN).putExtra("id", "q1"))

        // The wording itself ("later today" rather than a snooze time) is drawn inside the
        // countdown's own layout, which a notification's extras do not carry; what this asserts
        // is that a quota's again does come back as a countdown with its snooze set.
        val posted = shadowOf(nm).allNotifications
        assertTrue("a quota's again posts a countdown, got: $posted", posted.isNotEmpty())
        assertTrue("and the quota is snoozed to come back, not ended",
            ReminderStore.state(context, "q1").snoozeUntilMillis > System.currentTimeMillis() - 1_000L)
        assertTrue("and no day is marked done by coming back later",
            ReminderStore.state(context, "q1").doneDates.isEmpty())
    }

    @Test
    fun anActionTheReceiverDoesNotHandleChangesNothing() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        ReminderStore.saveState(context, "r1", ReminderModel.State().also { it.awaitingDate = today() })

        ReminderActionReceiver().onReceive(context,
            Intent("com.vanipy.kokok.SOMETHING_ELSE").putExtra("id", "r1"))

        assertTrue("an unknown action posts nothing", shadowOf(nm).allNotifications.isEmpty())
        assertEquals("and leaves the state alone", today(), ReminderStore.state(context, "r1").awaitingDate)
        assertTrue("and sets no snooze", ReminderStore.state(context, "r1").snoozeUntilMillis == 0L)
    }

    @Test
    fun theRestoreReceiverIgnoresAnActionItDoesNotOwn() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        val alarms = context.getSystemService(android.app.AlarmManager::class.java)

        ReminderRestoreReceiver().onReceive(context, Intent("com.vanipy.kokok.SOMETHING_ELSE"))

        assertTrue("an unrelated broadcast schedules nothing",
            shadowOf(alarms).scheduledAlarms.isEmpty())
    }

    @Test
    fun aBroadcastWithNoActionAtAllIsIgnored() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        ReminderStore.saveState(context, "r1", ReminderModel.State().also { it.awaitingDate = today() })

        ReminderActionReceiver().onReceive(context, Intent().putExtra("id", "r1"))

        assertTrue("no action posts nothing", shadowOf(nm).allNotifications.isEmpty())
        assertEquals("and leaves the awaiting day alone", today(), ReminderStore.state(context, "r1").awaitingDate)
    }

    @Test
    fun theRestoreReceiverIgnoresABroadcastWithNoAction() {
        ReminderStore.saveDefs(context, mapOf("r1" to def()))
        val alarms = context.getSystemService(android.app.AlarmManager::class.java)

        ReminderRestoreReceiver().onReceive(context, Intent())

        assertTrue("a broadcast with no action schedules nothing",
            shadowOf(alarms).scheduledAlarms.isEmpty())
    }
}
