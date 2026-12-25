package com.vanipy.kokok

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The ringing screen: it shows the alarm it was opened for and sends the two answers as broadcasts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmActivityTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("feed", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
    }

    private fun buttons(activity: android.app.Activity): List<Button> {
        val out = mutableListOf<Button>()
        fun walk(v: View) {
            if (v is Button) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
    }

    private fun open(id: String, label: String?, snooze: Int) =
        Robolectric.buildActivity(AlarmActivity::class.java,
            Intent(context, AlarmActivity::class.java).putExtra("id", id).putExtra("snooze", snooze)
                .also { if (label != null) it.putExtra("label", label) })
            .create().start().resume().visible().get()

    @Test
    fun snoozeSendsTheSnoozeBroadcastAndCloses() {
        FeedStore.saveAlarms(context, mapOf("a" to FeedStore.StoredAlarm("a", "wake", System.currentTimeMillis(), 5, "fired")))
        val activity = open("a", "wake", 5)
        val snooze = buttons(activity).first { it.text.toString().startsWith("snooze") }
        assertEquals("snooze 5 min", snooze.text.toString())
        snooze.performClick()
        val sent = shadowOf(activity).broadcastIntents
        assertTrue(sent.any { it.component?.className == SnoozeReceiver::class.java.name })
        assertTrue(activity.isFinishing)
    }

    @Test
    fun dismissSendsTheDismissBroadcastAndCloses() {
        FeedStore.saveAlarms(context, mapOf("b" to FeedStore.StoredAlarm("b", "wake", System.currentTimeMillis(), 9, "fired")))
        val activity = open("b", null, 9)
        buttons(activity).first { it.text.toString() == "dismiss" }.performClick()
        val sent = shadowOf(activity).broadcastIntents
        assertTrue(sent.any { it.component?.className == DismissReceiver::class.java.name })
        assertTrue(activity.isFinishing)
    }

    @Test
    fun anAlarmTheStoreNoLongerHasStillShowsItsLabelFromTheIntent() {
        val activity = open("gone", "from the intent", 9)
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is android.widget.TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        assertTrue(texts.contains("from the intent"))
    }
}
