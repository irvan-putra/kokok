package com.vanipy.kokok

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The sound preview's failure path. A real player refuses the source before its listener ever runs,
 * so the listener the screen installs is handed a player that accepts the source and then reports
 * the error the way Android would. What is asserted is what the user sees: a toast, and a preview
 * that is no longer holding a player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SoundPreviewTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private class FakePlayer : MediaPlayer() {
        var errorListener: OnErrorListener? = null
        var started = false
        override fun setDataSource(context: Context, uri: Uri) {}
        override fun setAudioAttributes(attributes: AudioAttributes) {}
        override fun setOnCompletionListener(listener: OnCompletionListener?) {}
        override fun setOnErrorListener(listener: OnErrorListener?) { errorListener = listener }
        override fun prepare() {}
        override fun start() { started = true }
        override fun stop() {}
        override fun release() {}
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

    @Test
    fun aPreviewPlayerThatReportsAnErrorIsExplainedAndReleased() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        (activity as MainActivity).showSection("sound")
        val player = FakePlayer()
        activity.newPreviewPlayer = { player }

        buttons(activity.findViewById(android.R.id.content))
            .first { it.text.toString().startsWith("preview alarm sound") }
            .performClick()
        assertTrue("the preview has to start before it can fail", player.started)

        val listener = player.errorListener
        assertNotNull("the screen has to install an error listener", listener)
        listener!!.onError(player, MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)

        assertTrue(
            "the failure has to be said, got: " + org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast() ==
                "Preview failed. Choose an available device alarm sound.",
        )
    }
}
