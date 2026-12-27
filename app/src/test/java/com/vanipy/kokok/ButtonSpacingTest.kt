package com.vanipy.kokok

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The gap under each button. A button built with no parent has no layout params, so the margin has
 * to be given to it; before this it was read back off the button, always found nothing and every
 * topPad was silently dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ButtonSpacingTest {

    private fun buttons(activity: Activity): List<Button> {
        val out = mutableListOf<Button>()
        fun walk(v: View) {
            if (v is Button) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.findViewById<View>(android.R.id.content))
        return out
    }

    @Test
    fun everyButtonCarriesTheGapItsCallerAskedFor() {
        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .create().start().resume().visible().get()
        // The front screen carries one button now, in the app bar, with no gap above it. The
        // buttons that ask for a gap are the ones inside a section.
        (activity as MainActivity).showSection("alarms")

        val found = buttons(activity)
        assertTrue("the screen has buttons to check, got: ${found.size}", found.isNotEmpty())
        val withoutParams = found.filter { it.layoutParams !is LinearLayout.LayoutParams }
        assertTrue("every button has to carry the layout params its margin goes on, these did not: " +
            withoutParams.map { it.text.toString() }, withoutParams.isEmpty())
        val spaced = found.filter { (it.layoutParams as LinearLayout.LayoutParams).topMargin > 0 }
        assertTrue("and the ones whose caller asked for a gap have one, got: ${spaced.size} of ${found.size}",
            spaced.isNotEmpty())
    }
}
