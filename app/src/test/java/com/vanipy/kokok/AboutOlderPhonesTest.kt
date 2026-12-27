package com.vanipy.kokok

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The about section on a phone older than the API levels the permission questions exist on: the
 * same screen, with the questions it cannot ask answered "not applicable" rather than crashing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AboutOlderPhonesTest {

    @Test
    fun theAboutSectionRendersBeforeTheNewerPermissionQuestionsExist() {
        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .create().start().resume().visible().get()
        activity.showSection("about")

        val shown = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) shown += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById(android.R.id.content))

        assertTrue("the setup rows still render on an older phone, got: $shown",
            shown.any { it.contains("exact alarms") || it.contains("notifications") })
        assertTrue("and check for update is still there", shown.any { it.contains("check for update") })
    }

    @Test
    @Config(sdk = [30])
    fun theAboutSectionRendersBeforeExactAlarmsExist() {
        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .create().start().resume().visible().get()
        activity.showSection("about")

        val shown = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) shown += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById(android.R.id.content))

        assertTrue("the setup rows render on API 30 too, got: $shown",
            shown.any { it.contains("exact alarms") || it.contains("notifications") })
    }
}
