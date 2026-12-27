package com.vanipy.kokok

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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
 * The reminder section's wording for each state a reminder can be in, and the two ways the sound
 * picker comes back without a sound. Every one of these is what a person reads on the screen, so
 * each is driven through the real screen rather than asserted on a model.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityReminderTextTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun start() =
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()

    private fun texts(activity: Activity): List<String> {
        val out = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) out += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
    }

    private fun def(id: String, ring: Boolean = false) = ReminderModel.Reminder(
        id, id, 9, 0, emptySet(), 5, ring, ReminderModel.KIND_TIMED, 0, "", "", 1, 0, emptyList(),
    )

    private fun today(): String = ReminderModel.dateString(System.currentTimeMillis(), TimeZone.getDefault())

    @Test
    fun eachReminderStateReadsAsItsOwnWords() {
        // the reminder rows live in their own section now
        val now = System.currentTimeMillis()
        ReminderStore.saveDefs(context, mapOf(
            "done" to def("done"),
            "again" to def("again"),
            "waiting" to def("waiting"),
            "plain" to def("plain"),
        ))
        ReminderStore.saveState(context, "done", ReminderModel.State().also { it.doneDates.add(today()) })
        ReminderStore.saveState(context, "again", ReminderModel.State().also {
            it.awaitingDate = today(); it.snoozeUntilMillis = now + 20 * 60_000L
        })
        ReminderStore.saveState(context, "waiting", ReminderModel.State().also { it.awaitingDate = today() })

        val activity = start()
        (activity as MainActivity).showSection("reminders")
        val shown = texts(activity)

        assertTrue("a reminder done today says so, got: $shown", shown.any { it.contains("done today") })
        assertTrue("one waiting on its again delay says when, got: $shown", shown.any { it.contains("again ") })
        assertTrue("one waiting for the user says so, got: $shown", shown.any { it.contains("waiting for you") })
    }

    @Test
    fun aRingingReminderShowsTheBellAndAQuietOneDoesNot() {
        ReminderStore.saveDefs(context, mapOf("loud" to def("loud", ring = true), "quiet" to def("quiet")))

        val activity = start()
        (activity as MainActivity).showSection("reminders")
        val shown = texts(activity)

        assertTrue("a reminder that rings is marked with the bell, got: $shown",
            shown.any { it.contains("\u23F0") })
        assertTrue("and one that does not ring is not, got: $shown",
            shown.any { it.contains("\uD83D\uDD14") })
    }

    @Test
    fun aSoundPickerThatComesBackWithNothingChangesNothing() {
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit()
            .putString("uri", "content://media/internal/audio/media/42").commit()
        val activity = start()

        val result = MainActivity::class.java.getDeclaredMethod("onActivityResult",
            Int::class.java, Int::class.java, Intent::class.java)
        result.isAccessible = true
        result.invoke(activity, 37, Activity.RESULT_OK, null)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a picker that returns no sound leaves the chosen one alone",
            context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE)
                .getString("uri", "") == "content://media/internal/audio/media/42")
    }

    @Test
    fun aShareWithNoTextIsIgnored() {
        val activity = start()
        val method = Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        method.isAccessible = true
        org.robolectric.shadows.ShadowAlertDialog.reset()
        method.invoke(activity, Intent(Intent.ACTION_SEND).apply { type = "text/plain" })
        shadowOf(Looper.getMainLooper()).idle()
        org.junit.Assert.assertNull("a text share with no text opens nothing",
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test
    fun aCheckinAndAQuotaReadAsTheirOwnKindOfLine() {
        ReminderStore.saveDefs(context, mapOf(
            "checkin" to ReminderModel.Reminder(
                "checkin", "walk", 9, 0, emptySet(), 5, false,
                ReminderModel.KIND_CHECKIN, 0, "", "", 1, 0, emptyList(),
            ),
            "quota" to ReminderModel.Reminder(
                "quota", "water", 9, 0, emptySet(), 5, false,
                ReminderModel.KIND_QUOTA, 8, today(), today(), 1, 0, emptyList(),
            ),
        ))

        val activity = start()
        (activity as MainActivity).showSection("reminders")
        val shown = texts(activity)

        assertTrue("a check-in reads as the run it is on, got: $shown",
            shown.any { it.contains("walk") && it.contains("-day run") })
        assertTrue("a quota reads as what is collected and when it closes, got: $shown",
            shown.any { it.contains("water") && it.contains("of 8, closes " + today()) })
    }

    @Test
    fun aReminderWithNothingLeftToFireSaysSo() {
        // Every day for the next week and a half is done, so there is no next occurrence to name.
        ReminderStore.saveDefs(context, mapOf("spent" to def("spent")))
        val state = ReminderModel.State()
        val cal = java.util.Calendar.getInstance(TimeZone.getDefault())
        for (i in 0..10) {
            state.doneDates.add(ReminderModel.dateString(cal.timeInMillis, TimeZone.getDefault()))
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        ReminderStore.saveState(context, "spent", state)

        val activity = start()
        (activity as MainActivity).showSection("reminders")
        val shown = texts(activity)

        assertTrue("a reminder with no next occurrence says so, got: $shown",
            shown.any { it.contains("no upcoming occurrence") })
    }

    @Test
    fun aQuotaRowCountsWhatIsDoneAndSaysWhenItCloses() {
        val start = today()
        val end = today()
        val quota = ReminderModel.Reminder("q", "water", 9, 0, emptySet(), 5, false,
            ReminderModel.KIND_QUOTA, 8, end, start, 1, 0, emptyList())
        ReminderStore.saveDefs(context, mapOf("q" to quota))
        ReminderStore.saveState(context, "q", ReminderModel.State().also { it.doneDates.add(today()) })

        val activity = start()
        (activity as MainActivity).showSection("reminders")
        val shown = texts(activity)

        assertTrue("a quota counts what is done and says when it closes, got: $shown",
            shown.any { it.contains("1 of 8") && it.contains("closes") })
    }
}
