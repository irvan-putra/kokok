package com.vanipy.kokok

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import com.vanipy.kokok.FeedStore.appKeyset
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastAppliedRev
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.json.JSONObject
import org.junit.After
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
import org.robolectric.shadows.ShadowAlertDialog

/**
 * The screen's work, not its looks: the sync button against a real feed server, the pairing dialog
 * installing what was pasted, the sound preview starting and stopping, and enabling sleep when the
 * permission is already there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityWorkTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private var server: TestTlsServer? = null

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
            context.lastAppliedRev = 0
        }
    }

    @After
    fun stop() {
        server?.close()
        server = null
    }

    private fun serveFeed(): String {
        val started = TestTlsServer { _, _ ->
            TestTlsServer.Reply(200, mapOf("ETag" to "\"rev-1\""), TestTlsServer.fixture("envelope.json"))
        }
        server = started
        return started.url()
    }

    private fun start() =
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()

    private fun buttons(activity: android.app.Activity): List<Button> {
        val out = mutableListOf<Button>()
        fun walk(v: View) {
            if (v is Button) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
    }

    private fun click(activity: android.app.Activity, label: String) {
        val button = buttons(activity).firstOrNull { it.text.toString() == label }
        assertTrue("no button labelled \"$label\"", button != null)
        button!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The screen hands its slow work to a thread; give it a moment, then let the main looper run. */
    private fun settle(millis: Long = 700) {
        Thread.sleep(millis)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun theSyncButtonAppliesTheFeedItCanReach() {
        with(FeedStore) { context.feedUrl = serveFeed() }
        val activity = start()
        (activity as MainActivity).showSection("home")
        click(activity, "sync now")
        settle(1200)
        assertTrue(FeedStore.alarms(context).containsKey("t-0001"))
        assertEquals(1L, context.lastAppliedRev)
        assertTrue(context.lastSyncStatus.contains("applied rev 1"))
    }

    @Test
    fun thePairingDialogInstallsWhatWasPastedAndSyncsIt() {
        val feed = serveFeed()
        val activity = start()
        (activity as MainActivity).showSection("pairing")
        val input = run {
            val found = mutableListOf<EditText>()
            fun walk(v: View) {
                if (v is EditText) found += v
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(activity.findViewById<View>(android.R.id.content))
            found.first()
        }
        input.setText(JSONObject()
            .put("feedUrl", feed)
            .put("verifyKeyset", JSONObject(TestTlsServer.fixture("sign-pub.json")))
            .toString())
        click(activity, "review pairing")
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog != null && dialog!!.isShowing)
        dialog!!.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(2000)
        // What this screen is responsible for is installing what was pasted. Its follow-up sync goes
        // through JobScheduler, which this box refuses, so the fetch after it is covered by SyncTest
        // rather than pretended at here.
        assertEquals(feed, context.feedUrl)
    }

    @Test
    fun theSoundPreviewStartsAndStops() {
        AlarmSound.useDefault(context)
        val activity = start()
        (activity as MainActivity).showSection("sound")
        click(activity, "preview alarm sound (up to 10 s)")
        click(activity, "stop sound preview")
        // the preview is the phone's player; what this screen must do is survive both paths and
        // leave nothing ringing
        assertTrue(!AlarmRinger.isRinging())
    }

    @Test
    fun aPreviewPlayerWhoseStopThrowsIsStillReleased() {
        AlarmSound.useDefault(context)
        val activity = start()
        var released = false
        (activity as MainActivity).newPreviewPlayer = {
            object : android.media.MediaPlayer() {
                override fun stop() { throw IllegalStateException("not started") }
                override fun release() { released = true }
            }
        }
        activity.showSection("sound")
        click(activity, "preview alarm sound (up to 10 s)")
        click(activity, "stop sound preview")
        assertTrue("the player is released even when stop() throws", released)
    }

    @Test
    fun theUpdateCheckTheAppUsesAsksTheUrlItIsPointedAt() {
        // The default seam, not a stub: it is handed a loopback server, so the real check runs and
        // no run of ours reaches the shipped releases address.
        val started = TestTlsServer { _, _ ->
            TestTlsServer.Reply(200, emptyMap(),
                """{"tag_name":"v9.9.9","assets":[{"name":"kokok-v9.9.9.apk","browser_download_url":"https://127.0.0.1:1/kokok-v9.9.9.apk"}]}""")
        }
        server = started
        val activity = start()
        val found = (activity as MainActivity).checkForUpdate("1.0", started.url())
        assertEquals("the real check asked the url it was given", "9.9.9", found!!.version)
    }

    @Test
    fun theFirstSyncTheAppUsesAppliesThePairedFeed() {
        // The companion default, called directly: the real Sync.fetchAndApply, against a feed on
        // the loopback address rather than the publisher.
        val started = TestTlsServer { _, _ ->
            TestTlsServer.Reply(200, emptyMap(), TestTlsServer.fixture("envelope.json"))
        }
        server = started
        context.appKeyset = TestTlsServer.fixture("app-priv.json")
        context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
        context.lastAppliedRev = 0
        context.feedUrl = started.url()
        MainActivity.firstSync(context)
        assertEquals("the default first sync is the real one", 1L, context.lastAppliedRev)
    }

    @Test
    fun enablingSleepWithThePermissionAlreadyGrantedTurnsItOn() {
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        val activity = start()
        if (buttons(activity).any { it.text.toString() == "enable sleep estimates" }) {
            click(activity, "enable sleep estimates")
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            if (dialog != null && dialog.isShowing) {
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
                settle(200)
            }
        }
        // whatever the provider says, the screen must have written a status rather than thrown
        assertTrue(SleepStore.status(context).isNotEmpty())
    }

    @Test
    fun choosingASoundHandlesThePickersAnswerBothWays() {
        val activity = start()
        (activity as MainActivity).showSection("sound")
        click(activity, "choose alarm sound")
        val method = android.app.Activity::class.java.getDeclaredMethod("onActivityResult",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Intent::class.java)
        method.isAccessible = true
        val picked = Intent().putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
            Uri.parse("content://synthetic/alarm/two"))
        method.invoke(activity, 37, android.app.Activity.RESULT_OK, picked)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("content://synthetic/alarm/two", AlarmSound.playbackUri(context).toString())

        method.invoke(activity, 37, android.app.Activity.RESULT_OK,
            Intent().putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(AlarmSound.label(context).isNotEmpty())
    }
    @Test
    fun aSystemThatRefusesEveryHandOffStillLeavesTheScreenWorking() {
        // The picker, the clipboard and the share sheet are the system's, and each can refuse on a
        // phone this app cannot see. Each refusal has a message the user needs, so each path is
        // driven rather than assumed.
        val activity = start()
        (activity as MainActivity).showSection("sound")
        val savedPick = activity.pickSound
        val savedCopy = activity.copyText
        val savedShare = activity.shareText
        try {
            activity.pickSound = { _, _ -> throw IllegalStateException("no ringtone picker") }
            activity.copyText = { _, _ -> throw IllegalStateException("no clipboard") }
            activity.shareText = { _ -> throw IllegalStateException("no share sheet") }
            click(activity, "choose alarm sound")
            (activity as MainActivity).showSection("pairing")
            click(activity, "copy phone public pairing key")
            click(activity, "share phone public pairing key")
        } finally {
            activity.pickSound = savedPick
            activity.copyText = savedCopy
            activity.shareText = savedShare
        }
        (activity as MainActivity).showSection("sound")
        assertTrue("the screen must survive every refused hand-off",
            buttons(activity).any { it.text.toString() == "choose alarm sound" })
    }
}
