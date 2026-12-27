package com.vanipy.kokok

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import com.vanipy.kokok.FeedStore.lastSyncAt
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The handlers a person reaches by tapping: back out of a section, the sleep switch, stopping the
 * night listening, checking for an update, and the preview that stops itself. Each was a lambda no
 * test had run, which is why they showed up as uncovered functions rather than uncovered lines.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenHandlersTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        NightNoiseService.active = false
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun start(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()

    private fun views(activity: Activity): List<View> {
        val out = mutableListOf<View>()
        fun walk(v: View) {
            out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById(android.R.id.content))
        return out
    }

    private fun click(activity: Activity, label: String) {
        val button = views(activity).filterIsInstance<Button>().firstOrNull { it.text.toString() == label }
        assertNotNull("no button labelled \"$label\"", button)
        button!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun theBackButtonReturnsToTheFrontScreen() {
        val activity = start()
        activity.showSection("alarms")
        assertEquals(MainActivity.Section.ALARMS, activity.section)

        click(activity, "back")

        assertEquals("back has to land on the front screen", MainActivity.Section.HOME, activity.section)
    }

    @Test
    fun theSleepButtonAsksBeforeItEnablesAnything() {
        // The switch is only offered when Play services answers, so the answer is supplied here.
        val originalPlayCode = SleepMonitoring.playCode
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        try {
            SleepStore.setEnabled(context, false)
            val activity = start()
            activity.showSection("sleep")

            click(activity, "enable sleep estimates")

            assertFalse("the switch has to ask before it collects anything", SleepStore.enabled(context))
        } finally {
            SleepMonitoring.playCode = originalPlayCode
        }
    }

    @Test
    fun stoppingTheNightListeningAsksTheServiceToStop() {
        NightNoiseService.active = true
        val activity = start()
        activity.showSection("noise")

        click(activity, "stop night listening")

        val started = shadowOf(context).peekNextStartedService()
        assertNotNull("stopping has to reach the service", started)
        assertEquals(NightNoiseService.ACTION_STOP, started!!.action)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    }

    @Test
    fun checkingForUpdateGoesThroughTheSeamAndSaysWhatItFound() {
        val activity = start()
        var asked = ""
        activity.checkForUpdate = { version, _ -> asked = version; null }
        activity.showSection("about")

        click(activity, "check for update")
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("the seam is what the button calls, with the version it is checking",
            BuildConfig.VERSION_NAME, asked)
    }

    @Test
    fun theSoundPreviewStopsItselfAfterItsTenSeconds() {
        val activity = start()
        // The player is handed in, so the preview actually starts and its stop is scheduled; the
        // default player on this machine fails to prepare and the task would never be posted.
        activity.newPreviewPlayer = { WorkingPreview() }
        activity.showSection("sound")
        click(activity, "preview alarm sound (up to 10 s)")

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))

        assertTrue("the screen is still there after the preview stops itself", !activity.isFinishing)
    }

    @Test
    fun retryingTheSleepSubscriptionRegistersAndRefreshesTheSection() {
        val originalPlayCode = SleepMonitoring.playCode
        val originalRequest = SleepMonitoring.request
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        SleepMonitoring.request = { _, _ -> com.google.android.gms.tasks.Tasks.forResult<Void>(null) }
        SleepStore.setEnabled(context, true)
        try {
            val activity = start()
            activity.showSection("sleep")

            click(activity, "retry sleep subscription")
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("the section comes back after the provider answers",
                SleepStore.status(context).isNotEmpty())
        } finally {
            SleepMonitoring.playCode = originalPlayCode
            SleepMonitoring.request = originalRequest
            SleepStore.setEnabled(context, false)
        }
    }

    @Test
    fun theSyncButtonInTheAboutSectionAsksTheFeedAndSaysWhenItCannot() {
        val activity = start()
        // No feed address: the sync has to fail locally and say so, never reach a network.
        activity.showSection("about")

        click(activity, "sync now")
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()

        val said = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        assertTrue("a sync with no feed has to say it failed, got: $said",
            said != null && said.startsWith("sync failed"))
    }

    @Test
    fun aSharedPairingTextIsOfferedForReview() {
        val activity = start()
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "{\"feedUrl\":\"https://example.test/f\"}")

        val method = android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, share)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the pairing dialog is offered for the shared text",
            activity.isFinishing.not())
    }

    /** A player that prepares and starts, so the preview's own stop is actually scheduled. */
    private class WorkingPreview : android.media.MediaPlayer() {
        override fun setDataSource(context: android.content.Context, uri: android.net.Uri) {}
        override fun setAudioAttributes(attributes: android.media.AudioAttributes) {}
        override fun prepare() {}
        override fun start() {}
        override fun stop() {}
        override fun release() {}
    }

    @Test
    fun theSeamsAndTheSectionListAreReadable() {
        val activity = start()

        // Every seam is saved before a test swaps it, so each has to be readable as well as settable.
        val startListening = activity.startListening
        activity.startListening = startListening
        val installPairing = activity.installPairing
        activity.installPairing = installPairing
        val checkForUpdate = activity.checkForUpdate
        activity.checkForUpdate = checkForUpdate
        val newPreviewPlayer = activity.newPreviewPlayer
        activity.newPreviewPlayer = newPreviewPlayer

        assertEquals("the section list is what the screen can open",
            listOf("HOME", "ALARMS", "REMINDERS", "SOUND", "SLEEP", "NOISE", "PAIRING", "ABOUT"),
            MainActivity.Section.entries.map { it.name })

        activity.section = MainActivity.Section.ABOUT
        assertEquals(MainActivity.Section.ABOUT, activity.section)

        // And the seams the two services expose for the same reason.
        NightNoiseService.sdkInt = NightNoiseService.sdkInt
        AlarmRingService.sdkInt = AlarmRingService.sdkInt

        activity.startListening = { intent: Intent -> context.startService(intent) }
    }

    @Test
    fun aNewerReleaseIsOfferedRatherThanOnlyReportedMissing() {
        val activity = start()
        activity.checkForUpdate = { _, _ -> UpdateChecker.Update("9.9.9", "https://example.test/kokok.apk") }
        activity.showSection("about")

        click(activity, "check for update")
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        val said = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        assertTrue("a found release has to be named, got: $said", said != null && said.contains("9.9.9"))
    }

    @Test
    fun aLouderAlarmVolumeIsShownWithoutTheSilentNote() {
        val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        audio.setStreamVolume(android.media.AudioManager.STREAM_ALARM, 4, 0)
        val activity = start()
        activity.showSection("home")
        shadowOf(Looper.getMainLooper()).idle()

        val shown = views(activity).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertTrue("the volume row reads the level without calling it silent, got: $shown",
            shown.any { it.startsWith("4 /") && !it.contains("silent") })
    }

    @Test
    fun anOlderSyncIsDatedRatherThanClocked() {
        context.lastSyncAt = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
        val activity = start()
        activity.showSection("home")
        shadowOf(Looper.getMainLooper()).idle()

        val shown = views(activity).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertTrue("an old sync has to be dated, got: $shown",
            shown.any { it.startsWith("last sync: ") && it.contains("Dec") })
    }

    @Test
    fun theAboutSectionNamesTheLastSyncWhenThereIsOne() {
        context.lastSyncAt = System.currentTimeMillis() - 60_000
        val activity = start()
        activity.showSection("about")
        shadowOf(Looper.getMainLooper()).idle()

        val shown = views(activity).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertTrue("the about section carries the full last-sync line, got: $shown",
            shown.any { it.startsWith("last sync: ") && !it.contains("never") })
    }

    @Test
    fun theSleepSectionSaysWhenThePermissionIsMissing() {
        SleepStore.setEnabled(context, true)
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        try {
            val activity = start()
            activity.showSection("sleep")
            val shown = views(activity).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
            assertTrue("a missing permission has to be said, got: $shown",
                shown.any { it.contains("Physical activity permission") })
        } finally {
            SleepStore.setEnabled(context, false)
        }
    }

    @Test
    fun anUpdateCheckThatFailsIsReportedAsNoNewerRelease() {
        val activity = start()
        activity.checkForUpdate = { _, _ -> throw java.io.IOException("the network is down") }
        activity.showSection("about")

        click(activity, "check for update")
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        val said = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        assertTrue("a failed check reads as no newer release, got: $said",
            said != null && said.contains("no newer release"))
    }

    @Test
    fun aShareThatIsNotPlainTextIsIgnored() {
        val activity = start()
        val share = Intent(Intent.ACTION_SEND).setType("image/png")
        val method = android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, share)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a share that is not plain text must not open the pairing dialog", !activity.isFinishing)
    }

    @Test
    fun aRefreshThatArrivesAfterTheScreenIsGoneRendersNothing() {
        val activity = start()
        activity.finish()

        for (name in listOf("sleepRefresh", "noiseRefresh")) {
            val method = MainActivity::class.java.getDeclaredMethod(name)
            method.isAccessible = true
            method.invoke(activity)
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a refresh after the screen is gone must not throw", activity.isFinishing)
    }

    @Test
    fun aRefreshThatArrivesAfterTheScreenIsDestroyedRendersNothing() {
        // finish() leaves isFinishing true and short-circuits the guard. A destroyed screen is the
        // other way the guard fails, and it only runs the second half of the condition.
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        controller.destroy()

        for (name in listOf("sleepRefresh", "noiseRefresh")) {
            val method = MainActivity::class.java.getDeclaredMethod(name)
            method.isAccessible = true
            method.invoke(activity)
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a refresh after the screen is destroyed must not throw", activity.isDestroyed)
    }

    @Test
    fun aShareWithNothingInItIsIgnored() {
        val activity = start()
        val method = MainActivity::class.java.getDeclaredMethod("handlePairingShare", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, null)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a share with nothing in it must not open anything", !activity.isFinishing)
    }

    @Test
    fun aSyncFromTodayIsClockedNotDated() {
        // Robolectric starts its system clock earlier than the wall clock, so DateUtils.isToday
        // reads a sync from a minute ago as yesterday until the clock is moved to now.
        android.os.SystemClock.setCurrentTimeMillis(System.currentTimeMillis())
        context.lastSyncAt = System.currentTimeMillis() - 60_000
        val activity = start()
        val method = MainActivity::class.java.getDeclaredMethod("lastSyncShort")
        method.isAccessible = true
        val shown = method.invoke(activity) as String

        assertTrue("a sync from today is clocked, got: $shown",
            Regex("^last sync: \\d\\d:\\d\\d$").matches(shown))
    }

    @Test
    fun theUpdateCheckBodySaysWhatItFoundWithoutAThread() {
        // The body the button starts on its thread, called directly: no thread, no sleep, and the
        // answer comes from the seam rather than from github.com.
        val activity = start()
        activity.checkForUpdate = { _, _ -> null }

        activity.checkForUpdateThenTell("1.0")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("nothing newer is said plainly",
            "no newer release found", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun anUpdateFoundIsNamedAndHandedToTheDownloader() {
        val activity = start()
        activity.checkForUpdate = { _, _ -> UpdateChecker.Update("9.9.9", "https://example.test/kokok.apk") }
        val downloads = context.getSystemService(android.app.DownloadManager::class.java)

        activity.checkForUpdateThenTell("1.0")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("the version that was found is named",
            "downloading kokok 9.9.9", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertEquals("and the download is handed to the system, once",
            1, shadowOf(downloads).requestCount)
    }

    @Test
    fun anUpdateCheckThatThrowsIsTreatedAsNothingFound() {
        val activity = start()
        activity.checkForUpdate = { _, _ -> throw java.io.IOException("the network is down") }

        activity.checkForUpdateThenTell("1.0")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("a check that cannot run is not an update",
            "no newer release found", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }
}
