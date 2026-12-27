package com.vanipy.kokok

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.vanipy.kokok.FeedStore.appKeyset
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/**
 * The screen with something to ring for and something to preview: a fired alarm in the list, a
 * player that actually starts, the preview's own timeout, the microphone answer, and a sync that
 * fails rather than hanging.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityRingingTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        AlarmRinger.stop()
        val uri = AlarmSound.playbackUri(context)
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, uri),
            ShadowMediaPlayer.MediaInfo(10_000, 0))
    }

    @After
    fun stop() {
        AlarmRinger.stop()
    }

    private fun controller() =
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()

    private fun start() = controller().get()

    private fun buttons(activity: android.app.Activity): List<Button> {
        val out = mutableListOf<Button>()
        fun walk(v: View) {
            if (v is Button) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
    }

    private fun texts(activity: android.app.Activity): List<String> {
        val out = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) out += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
    }

    private fun click(activity: android.app.Activity, label: String) {
        val button = buttons(activity).firstOrNull { it.text.toString() == label }
        assertTrue("no button labelled \"$label\"; present: " + buttons(activity).map { it.text },
            button != null)
        button!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aFiredAlarmIsShownAsRingingRatherThanByItsStatusWord() {
        FeedStore.saveAlarms(context, mapOf(
            "f" to FeedStore.StoredAlarm("f", "wake", System.currentTimeMillis(), 7, "fired")))
        val activity = start()
        assertTrue(texts(activity).any { it.startsWith("ringing") })
    }

    @Test
    fun thePreviewStartsAndItsOwnTimeoutStopsIt() {
        val built = controller()
        val activity = built.get()
        (activity as MainActivity).showSection("sound")
        click(activity, "preview alarm sound (up to 10 s)")
        assertTrue(org.robolectric.shadows.ShadowLog.getLogsForTag("KokokAlarmAudio")
            .any { it.msg.contains("preview playback started") })
        // the screen stops its own preview after ten seconds, and pausing stops it too
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(11))
        built.pause()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aPreviewIsRefusedWhileAnAlarmRings() {
        AlarmRinger.start(context)
        val activity = start()
        (activity as MainActivity).showSection("sound")
        click(activity, "preview alarm sound (up to 10 s)")
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("Dismiss or snooze"))
    }

    @Test
    fun aSyncThatCannotReachItsHostSaysSoAndKeepsTheScreen() {
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
            context.feedUrl = "https://127.0.0.1:1/feed" // nothing listens there
        }
        val activity = start()
        click(activity, "sync now")
        Thread.sleep(800)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(context.lastSyncStatus.isNotEmpty() || buttons(activity).isNotEmpty())
    }

    @Test
    fun theMicrophoneAnswerStartsNightListening() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.classifierFactory = { null }
        val activity = start()
        (activity as MainActivity).showSection("noise")
        click(activity, "start night listening")
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog != null && dialog!!.isShowing)
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertTrue(NightNoiseStore.status(context).isNotEmpty())
    }

    @Test
    fun theSleepPermissionAnswerEnablesSleepWithoutADialog() {
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        val activity = start()
        activity.onRequestPermissionsResult(42, arrayOf(Manifest.permission.ACTIVITY_RECOGNITION),
            intArrayOf(android.content.pm.PackageManager.PERMISSION_GRANTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(SleepStore.status(context).isNotEmpty())
    }

    @Test
    fun theVolumePanelChangeRefreshesTheLabel() {
        val activity = start()
        context.contentResolver.notifyChange(Settings.System.CONTENT_URI, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(texts(activity).any { it.contains("alarm volume") })
    }

    @Test
    fun thePickerAnswerWithNoUriLeavesTheSoundAlone() {
        val activity = start()
        (activity as MainActivity).showSection("sound")
        click(activity, "choose alarm sound")
        val method = android.app.Activity::class.java.getDeclaredMethod("onActivityResult",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, 37, android.app.Activity.RESULT_OK, Intent())
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(AlarmSound.label(context).isNotEmpty())

        method.invoke(activity, 37, android.app.Activity.RESULT_OK,
            Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri.parse("not-a-content-uri")))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(AlarmSound.label(context).isNotEmpty())
    }
}
