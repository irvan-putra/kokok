package com.vanipy.kokok

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test
    fun theBodyCarriesABigChronometerCountingDownToTheDeadline() {
        val deadline = System.currentTimeMillis() + 8 * 60_000L
        CountdownNotification.show(context, "k", "wake", "rings again", "8 min snooze", deadline)

        val notif = posted("k".hashCode())
        assertEquals("wake", notif.extras.getCharSequence(Notification.EXTRA_TITLE).toString())

        // the number lives in the body as a Chronometer view, not in the timestamp slot
        val views = CountdownLayout.viewsFor(context, "rings again", "8 min snooze", deadline)
        assertNotNull("the countdown body must build", views)
        val body = views!!.apply(context, null)
        val chrono = body.findViewById<android.widget.Chronometer>(R.id.n_chrono)
        assertNotNull("the body must carry the ticking number", chrono)
        assertTrue(chrono!!.isCountDown)
        // the base is elapsedRealtime, so the number counts down the time left and not the epoch:
        // nine minutes left is nine minutes on the boot clock, never 1970 minus now
        assertEquals(540_000L,
            CountdownLayout.baseFor(deadline, deadline - 540_000L, 1_000L) - 1_000L)
        assertTrue("the body's base must be a boot-clock instant, not an epoch",
            chrono.base < System.currentTimeMillis())
        assertEquals("rings again",
            body.findViewById<android.widget.TextView>(R.id.n_label).text.toString())

        val channel = nm.getNotificationChannel(CountdownNotification.CHANNEL)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull("a countdown must not make a sound", channel.sound)
    }

    @Test
    fun aLayoutThatWillNotBuildFallsBackToTheSystemChronometer() {
        val deadline = System.currentTimeMillis() + 60_000L
        val saved = CountdownLayout.build
        try {
            CountdownLayout.build = { null }
            CountdownNotification.show(context, "k", "wake", "rings again", "", deadline)
        } finally {
            CountdownLayout.build = saved
        }
        val notif = posted("k".hashCode())
        assertEquals(deadline, notif.`when`)
        assertTrue(notif.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notif.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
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
        assertEquals("wake", notif.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        val body = CountdownLayout.viewsFor(context, "rings again", "", alarm.atMillis)!!
            .apply(context, null)
        val base = body.findViewById<android.widget.Chronometer>(R.id.n_chrono).base
        // a boot-clock base, so it is far below an epoch millisecond
        assertTrue("base should be elapsedRealtime-based, was " + base,
            base < System.currentTimeMillis())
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
        assertEquals("puzzles",
            posted("rem:p".hashCode()).extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }
    @Test
    fun aBodyThatThrowsWhileBuildingFallsBackToTheSystemChronometer() {
        // A layout that cannot be built is a real failure on a device the app cannot see. The
        // fallback is what keeps a countdown on screen, so it is proven rather than assumed.
        val deadline = System.currentTimeMillis() + 60_000L
        val saved = CountdownLayout.build
        try {
            CountdownLayout.build = { throw IllegalStateException("no layout") }
            assertNull("a body that cannot build must fall back",
                CountdownLayout.viewsFor(context, "rings again", "", deadline))
            CountdownNotification.show(context, "k3", "wake", "rings again", "", deadline)
        } finally {
            CountdownLayout.build = saved
        }
        val notif = posted("k3".hashCode())
        assertEquals(deadline, notif.`when`)
        assertTrue(notif.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notif.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
    }

    @Test
    fun aBodyThatThrowsWhileBeingFilledFallsBackToTheSystemChronometer() {
        val deadline = System.currentTimeMillis() + 60_000L
        val saved = CountdownLayout.build
        try {
            CountdownLayout.build = { ctx ->
                object : android.widget.RemoteViews(ctx.packageName, R.layout.notification_countdown) {
                    override fun setTextViewText(viewId: Int, text: CharSequence?) {
                        throw IllegalStateException("remote views refused the text")
                    }
                }
            }
            assertNull("a body that cannot be filled must fall back",
                CountdownLayout.viewsFor(context, "rings again", "", deadline))
        } finally {
            CountdownLayout.build = saved
        }
    }
}
