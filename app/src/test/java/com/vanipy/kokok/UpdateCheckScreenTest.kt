package com.vanipy.kokok

import android.app.DownloadManager
import android.content.Context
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

/**
 * "check for update" as the screen drives it, with the release check answered by the test instead of
 * by github.com: no run of this repository's checks may call an external site. Both answers are
 * covered - no newer release, and a release the app then hands to the system download manager.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCheckScreenTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun buttons(root: View): List<Button> {
        val out = mutableListOf<Button>()
        fun walk(v: View) {
            if (v is Button) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun clickCheck(activity: MainActivity) {
        buttons(activity.findViewById(android.R.id.content))
            .first { it.text.toString() == "check for update" }
            .performClick()
        // the check runs on its own thread; let it finish before asking what the screen said
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(25)
        }
    }

    @Test
    fun noNewerReleaseSaysSo() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        (activity as MainActivity).showSection("about")
        activity.checkForUpdate = { _, _ -> null }
        clickCheck(activity)
        assertEquals("no newer release found", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun aNewerReleaseIsHandedToTheSystemDownloadManager() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        (activity as MainActivity).showSection("about")
        activity.checkForUpdate = { _, _ -> UpdateChecker.Update("9.9.9", "https://example.invalid/kokok-v9.9.9.apk") }
        clickCheck(activity)
        assertEquals("downloading kokok 9.9.9", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        val downloads = shadowOf(context.getSystemService(DownloadManager::class.java)).requestCount
        assertTrue("the APK download has to be requested, got $downloads", downloads == 1)
    }
}
