package com.vanipy.kokok

import android.media.MediaPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The two arms a phone reaches and a JVM does not: a second start while a ring is already playing,
 * and the release of a player whose creation or preparation failed. The player is handed in through
 * the seam, one that prepares and one that refuses, so both are driven rather than noted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmRingerPlayerTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val original = AlarmRinger.newPlayer

    @After
    fun restore() {
        AlarmRinger.newPlayer = original
        AlarmRinger.stop()
    }

    private class WorkingPlayer : MediaPlayer() {
        var released = false
        override fun prepare() {}
        override fun start() {}
        override fun setDataSource(path: String) {}
        override fun setDataSource(context: android.content.Context, uri: android.net.Uri) {}
        override fun setAudioAttributes(attributes: android.media.AudioAttributes) {}
        override fun setLooping(looping: Boolean) {}
        override fun isPlaying(): Boolean = true
        override fun release() { released = true }
    }

    private class RefusingPlayer : MediaPlayer() {
        var released = false
        override fun prepare() { throw IllegalStateException("no audio device") }
        override fun setDataSource(path: String) {}
        override fun setDataSource(context: android.content.Context, uri: android.net.Uri) {}
        override fun setAudioAttributes(attributes: android.media.AudioAttributes) {}
        override fun setLooping(looping: Boolean) {}
        override fun release() { released = true }
    }

    @Test
    fun aSecondStartIsRefusedWhileTheRingIsAlreadyPlaying() {
        var made = 0
        AlarmRinger.newPlayer = { made++; WorkingPlayer() }

        AlarmRinger.start(context)
        assertTrue("the first start has to ring", AlarmRinger.isRinging())
        AlarmRinger.start(context)

        assertEquals("a second start must not make a second player", 1, made)
        assertTrue("and the first one keeps ringing", AlarmRinger.isRinging())
    }

    @Test
    fun aPlayerThatCannotPrepareIsReleasedAndLeavesNothingRinging() {
        val refusing = RefusingPlayer()
        AlarmRinger.newPlayer = { refusing }

        AlarmRinger.start(context)

        assertFalse("a ring that could not start leaves nothing ringing", AlarmRinger.isRinging())
        assertTrue("and the player it made has to be released", refusing.released)
    }

    @Test
    fun aPlayerThatCannotEvenBeMadeLeavesNothingRinging() {
        AlarmRinger.newPlayer = { throw IllegalStateException("no audio device at all") }

        AlarmRinger.start(context)

        assertFalse("a ring with no player at all must not claim to be ringing", AlarmRinger.isRinging())
    }
}
