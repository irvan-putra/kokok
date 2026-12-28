package com.vanipy.kokok

import android.content.Context
import android.content.Intent
import com.vanipy.kokok.FeedStore.feedUrl
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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
 * The states the first screen has to show and the first pass did not reach: a locked phone, a
 * night-noise session already running, a phone that already excludes kokok from battery limits, an
 * alarm volume at zero, and a share that is not text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityStatesTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        NightNoiseService.active = false
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(true)
    }

    private fun start() =
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()

    private fun texts(activity: android.app.Activity): List<String> {
        val out = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) out += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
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

    @Test
    fun aLockedPhoneSeesBothSectionsLockedRatherThanWrongNumbers() {
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        val activity = start()
        (activity as MainActivity).showSection("sleep")
        assertTrue(texts(activity).any { it.contains("Unlock phone to view or change sleep estimates") })
        (activity as MainActivity).showSection("noise")
        assertTrue(texts(activity).any { it.contains("Unlock phone to view or change night noise levels") })
    }

    @Test
    fun aRunningNightNoiseSessionOffersStopInsteadOfStart() {
        NightNoiseService.active = true
        val activity = start()
        (activity as MainActivity).showSection("noise")
        assertTrue(buttons(activity).any { it.text.toString() == "stop night listening" })
        buttons(activity).first { it.text.toString() == "stop night listening" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(activity)
    }

    @Test
    fun aPhoneThatAlreadyExcludesKokokSaysSoAndOffersNoButton() {
        shadowOf(context.getSystemService(PowerManager::class.java))
            .setIgnoringBatteryOptimizations(context.packageName, true)
        val activity = start()
        (activity as MainActivity).showSection("about")
        assertTrue(texts(activity).any { it.contains("battery optimization excluded") })
        assertTrue(buttons(activity).none { it.text.toString().startsWith("exclude from battery") })
    }

    @Test
    fun aSilentAlarmVolumeIsNamedNotJustNumbered() {
        context.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        val activity = start()
        assertTrue(texts(activity).any { it.contains("(silent)") })
    }

    @Test
    fun aShareThatIsNotTextIsIgnored() {
        val activity = start()
        val method = android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_TEXT, "not a pairing")
        })
        shadowOf(Looper.getMainLooper()).idle()
        // no dialog was opened for a share this screen does not handle
        org.robolectric.shadows.ShadowAlertDialog.reset()
        method.invoke(activity, Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_TEXT, "not a pairing")
        })
        shadowOf(Looper.getMainLooper()).idle()
        org.junit.Assert.assertNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test
    fun anUnpairedPhoneOffersReviewRatherThanReplacement() {
        with(FeedStore) { context.feedUrl = "" }
        val activity = start()
        (activity as MainActivity).showSection("pairing")
        assertTrue(buttons(activity).any { it.text.toString() == "review pairing" })
        assertTrue(texts(activity).any { it.contains("not paired") })
    }

    @Test
    fun aNightNoiseStartThatFailsIsExplainedRatherThanSwallowed() {
        val activity = start()
        activity.startListening = { throw IllegalStateException("no foreground service here") }
        activity.startListeningForNightNoise()
        assertTrue(
            "the screen has to say the start failed, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Could not start listening."),
        )
    }

    @Test
    fun aNightNoiseStartHandsTheServiceTheSnoreChoice() {
        val activity = start()
        var asked: Intent? = null
        activity.startListening = { asked = it }
        activity.startListeningForNightNoise()
        assertNotNull("the start has to reach the service", asked)
        assertEquals(NightNoiseService::class.java.name, asked!!.component!!.className)
    }

    @Test
    fun enablingSleepWithoutPlayServicesSaysWhyAndStops() {
        val original = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SERVICE_MISSING }
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            activity.enableSleep()

            val said = org.robolectric.shadows.ShadowToast.getTextOfLatestToast() ?: ""
            assertTrue("the screen has to say the provider is missing, got: $said",
                said.contains("Google Play services"))
            assertTrue("and nothing may be switched on", !SleepStore.enabled(context))
        } finally {
            SleepMonitoring.playCode = original
        }
    }

    @Test
    fun theSleepConfirmationContinuesIntoTheSwitch() {
        val original = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SERVICE_MISSING }
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            // Continue is the button that switches the estimate on: pressing it has to reach
            // enableSleep(), which is what says why it stopped when the provider is missing.
            activity.confirmEnableSleep()
                .getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val said = org.robolectric.shadows.ShadowToast.getTextOfLatestToast() ?: ""
            assertTrue("the confirmation has to lead into the switch, got: $said",
                said.contains("Google Play services"))
        } finally {
            SleepMonitoring.playCode = original
        }
    }

    @Test
    fun enablingSleepWithoutThePermissionAsksForItInsteadOfSwitchingOn() {
        val original = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            activity.enableSleep()

            assertTrue("the switch waits for the permission", !SleepStore.enabled(context))
        } finally {
            SleepMonitoring.playCode = original
            shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    @Test
    fun theSleepScreenSaysWhenThePermissionWentAway() {
        val original = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        SleepStore.setEnabled(context, true)
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            activity.showSection("sleep")
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("the screen has to say the permission is missing, got: " + SleepStore.status(context),
                SleepStore.status(context).startsWith("Physical activity permission missing"))
        } finally {
            SleepMonitoring.playCode = original
            SleepStore.setEnabled(context, false)
            shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    @Test
    fun enablingSleepWithThePermissionAlreadyGrantedSwitchesItOn() {
        val original = SleepMonitoring.playCode
        val originalRequest = SleepMonitoring.request
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        SleepMonitoring.request = { _, _ -> com.google.android.gms.tasks.Tasks.forResult(null) }
        shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            activity.enableSleep()
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("with the permission in hand the switch goes on", SleepStore.enabled(context))
        } finally {
            SleepMonitoring.playCode = original
            SleepMonitoring.request = originalRequest
            SleepStore.setEnabled(context, false)
        }
    }

    @Test
    fun theSleepScreenLeavesTheStatusAloneWhenNothingIsSwitchedOn() {
        val original = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        SleepStore.setEnabled(context, false)
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        val before = SleepStore.status(context)
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            activity.showSection("sleep")
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("a permission that was never needed is not reported, got: " + SleepStore.status(context),
                SleepStore.status(context) == before)
        } finally {
            SleepMonitoring.playCode = original
            shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    @Test
    fun theSleepScreenLeavesTheStatusAloneWhenThePermissionIsStillThere() {
        val original = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        SleepStore.setEnabled(context, true)
        shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        val before = SleepStore.status(context)
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            activity.showSection("sleep")
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("with the permission present nothing is said about it, got: " + SleepStore.status(context),
                SleepStore.status(context) == before)
        } finally {
            SleepMonitoring.playCode = original
            SleepStore.setEnabled(context, false)
        }
    }
}
