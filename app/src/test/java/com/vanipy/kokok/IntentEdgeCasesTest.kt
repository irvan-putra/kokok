package com.vanipy.kokok

import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.widget.TextView
import android.view.View
import android.view.ViewGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The screens and the ringer when the intent brings nothing: a ring started with no intent at all,
 * an alarm screen opened without an id or a label, a countdown with an empty title, and the sound
 * label before anything was chosen. Each is a real way the app is entered, not a synthetic case.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IntentEdgeCasesTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancelAll()
    }

    @After
    fun stopRinging() {
        AlarmRinger.stop()
    }

    @Test
    fun aRingWithNoIntentAtAllStillGoesToTheForeground() {
        val controller = Robolectric.buildService(AlarmRingService::class.java).create()
        controller.get().onStartCommand(null, 0, 1)
        assertNotNull(
            "a ring started with no intent still has to be in the foreground",
            shadowOf(controller.get()).lastForegroundNotification,
        )
        controller.destroy()
    }

    @Test
    fun aRingWithAnIntentThatCarriesNothingStillGoesToTheForeground() {
        val controller = Robolectric.buildService(AlarmRingService::class.java).create()
        controller.get().onStartCommand(Intent(context, AlarmRingService::class.java), 0, 1)
        assertNotNull(
            "an intent with no extras has to ring the same way",
            shadowOf(controller.get()).lastForegroundNotification,
        )
        controller.destroy()
    }

    @Test
    fun anAlarmScreenOpenedWithNoIdAndNoLabelStillShows() {
        val activity = Robolectric.buildActivity(AlarmActivity::class.java,
            Intent(context, AlarmActivity::class.java)).create().start().resume().visible().get()
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById(android.R.id.content))
        assertTrue("the screen has to show something, got: $texts", texts.isNotEmpty())
        assertTrue("with no id and no label the label is empty, got: $texts", texts.contains(""))
    }

    @Test
    fun anAlarmScreenFallsBackToTheStoredLabelWhenTheIntentHasNone() {
        FeedStore.saveAlarms(context, mapOf("a" to FeedStore.StoredAlarm("a", "wake", System.currentTimeMillis(), 5, "fired")))
        val activity = Robolectric.buildActivity(AlarmActivity::class.java,
            Intent(context, AlarmActivity::class.java).putExtra("id", "a"))
            .create().start().resume().visible().get()
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById(android.R.id.content))
        assertTrue("the stored label is the one to show, got: $texts", texts.contains("wake"))
    }

    @Test
    fun aCountdownWithAnEmptyTitleFallsBackToTheAppName() {
        CountdownNotification.show(context, "k", "", "detail", "8 min", System.currentTimeMillis() + 480_000L)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val posted = shadowOf(nm).allNotifications
        assertTrue("a countdown has to be posted", posted.isNotEmpty())
        assertEquals("an empty title reads as the app name", "kokok",
            posted.last().extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
    }

    @Test
    fun theSoundLabelBeforeAnyChoiceNamesThePhoneDefault() {
        assertTrue("nothing chosen yet is the phone default, got: " + AlarmSound.label(context),
            AlarmSound.label(context).startsWith("phone default alarm sound"))
    }

    @Test
    fun aChosenSoundWithNoTitleIsStillNamed() {
        // A content uri the ringtone manager has nothing for is what a file removed from under the
        // choice looks like; the label still has to name something instead of failing.
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit()
            .putString("uri", "content://media/internal/audio/media/999999").commit()
        val label = AlarmSound.label(context)
        assertTrue("a chosen sound with no title is named, got: $label",
            label == "chosen device alarm sound" || label.isNotEmpty())
    }

    @Test
    fun aSoundThatIsNotAContentUriIsRefused() {
        try {
            AlarmSound.save(context, Uri.parse("file:///sdcard/not-a-tone.mp3"))
            org.junit.Assert.fail("only a device alarm sound may be chosen")
        } catch (e: IllegalArgumentException) {
            assertTrue("the refusal says what to choose, got: ${e.message}",
                e.message!!.contains("Choose a device alarm sound"))
        }
    }
}
