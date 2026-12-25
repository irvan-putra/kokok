package com.vanipy.kokok

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * What each kind says when it arrives. The check-in is the one that carries a deadline it can
 * count down to (tonight); the quota carries a count and a date instead, because a chronometer
 * pointed at March is a number nobody can use.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderKindsNotificationTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val nm get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val tz: TimeZone get() = TimeZone.getDefault()

    @Before
    fun reset() {
        ReminderStore.saveDefs(context, emptyMap())
        nm.cancelAll()
    }

    private fun today(offsetDays: Int = 0): String {
        val c = Calendar.getInstance(tz)
        c.add(Calendar.DAY_OF_YEAR, offsetDays)
        return ReminderModel.dateString(c.timeInMillis, tz)
    }

    private fun fire(def: ReminderModel.Reminder, state: ReminderModel.State) {
        ReminderStore.saveDefs(context, mapOf(def.id to def))
        ReminderStore.saveState(context, def.id, state)
        ReminderReceiver().onReceive(context, Intent().putExtra("id", def.id))
    }

    private fun posted(id: String): Notification? =
        shadowOf(nm).getNotification("rem:$id".hashCode())

    @Test
    fun aCheckinCarriesTonightAsItsDeadlineAndCountsItDown() {
        val state = ReminderModel.State()
        state.doneDates.add(today(-1))
        state.doneDates.add(today(-2))
        fire(ReminderModel.Reminder("duo", "Duolingo", 8, 0, emptySet(), 60, false,
            ReminderModel.KIND_CHECKIN, 0, "", ""), state)

        val n = posted("duo")
        assertNotNull(n)
        assertEquals("Duolingo", n!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        // the countdown is the body now, not the timestamp slot
        val body = CountdownLayout.viewsFor(context, "time left today · 2-day run", "",
            ReminderModel.endOfDay(System.currentTimeMillis(), tz))!!.apply(context, null)
        assertTrue(body.findViewById<android.widget.Chronometer>(R.id.n_chrono).isCountDown)
        assertEquals("later today", n.actions[0].title)
        assertEquals("done", n.actions[1].title)
    }

    @Test
    fun aQuotaCarriesTheCountAndTheDayItClosesWithoutChronometer() {
        val state = ReminderModel.State()
        for (d in listOf(today(-10), today(-6), today(-2), today(-1))) state.doneDates.add(d)
        fire(ReminderModel.Reminder("wing", "Wingstop", 8, 0, emptySet(), 60, false,
            ReminderModel.KIND_QUOTA, 6, "2027-03-01", "2026-12-01"), state)

        val n = posted("wing")
        assertNotNull(n)
        assertTrue(n!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            .endsWith("of 6 · closes 2027-03-01"))
        assertEquals(ReminderModel.endOfDate("2027-03-01", tz), n.`when`)
        assertFalse("a date months away is not a chronometer",
            n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals("later today", n.actions[0].title)
        assertEquals("stamp today", n.actions[1].title)
    }

    @Test
    fun aTimedReminderIsUnchangedByTheTwoNewKinds() {
        fire(ReminderModel.Reminder("li", "LinkedIn puzzles", 13, 5, emptySet(), 60, false),
            ReminderModel.State())

        val n = posted("li")
        assertNotNull(n)
        assertEquals("again in 60 min, or done",
            n!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertFalse(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals("again in 60 min", n.actions[0].title)
        assertEquals("done", n.actions[1].title)
    }

    @Test
    fun aCheckinWithNoLabelNamesItself() {
        fire(ReminderModel.Reminder("c", "", 8, 0, emptySet(), 60, false,
            ReminderModel.KIND_CHECKIN, 0, "", ""), ReminderModel.State())
        assertEquals("check-in",
            posted("c")!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test
    fun laterTodayOnACheckinCountsDownToWhenItComesBack() {
        val def = ReminderModel.Reminder("duo", "Duolingo", 8, 0, emptySet(), 60, false,
            ReminderModel.KIND_CHECKIN, 0, "", "")
        val state = ReminderModel.State()
        state.awaitingDate = today()
        fire(def, state)

        ReminderActionReceiver().onReceive(context,
            Intent(ReminderActionReceiver.ACTION_AGAIN).putExtra("id", "duo"))

        val n = posted("duo")
        assertNotNull(n)
        assertEquals("Duolingo", n!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test
    fun aSlottedCheckinCountsDownToTheSlotThatIsNext() {
        // A fixed instant, not the wall clock: the slot this test asserts on is the first of six
        // four hours apart from 08:00, so a run at any other hour failed for the time of day rather
        // than for the code. 08:30 in the machine's own zone is inside the first slot.
        val now = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 2, 8, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day = ReminderModel.dateString(now, tz)
        val def = ReminderModel.Reminder("smile", "Teeth", 8, 0, emptySet(), 60, false,
            ReminderModel.KIND_CHECKIN, 0, "", "", 6, 240,
            listOf("after waking", "after breakfast", "before sleep"))
        val state = ReminderModel.State()

        val first = ReminderReceiver.checkinBody(def, state, now, tz)
        assertEquals("after waking · 0 of 6 today", first.label)
        assertEquals("6 a day, 4h apart", first.detail)
        assertEquals("nothing done yet: the day is the deadline",
            ReminderModel.endOfDay(now, tz), first.deadline)

        state.counts[day] = 1
        state.lastMillis[day] = now
        val cooling = ReminderReceiver.checkinBody(def, state, now, tz)
        assertEquals("after breakfast · 1 of 6 today", cooling.label)
        assertEquals(now + 240 * 60_000L, cooling.deadline)

        state.counts[day] = 6
        val done = ReminderReceiver.checkinBody(def, state, now, tz)
        assertEquals("6 of 6 today", done.label.substringAfter(" · "))
        assertEquals(ReminderModel.endOfDay(now, tz), done.deadline)
    }
}
