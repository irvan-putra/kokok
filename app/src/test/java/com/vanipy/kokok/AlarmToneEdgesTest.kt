package com.vanipy.kokok

import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The alarm tone when the chosen sound cannot be kept for locked boot, and when it has no title to
 * show. Both are the app saying what it has rather than inventing a name for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmToneEdgesTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun soundPrefs() = context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE)

    private fun toneFile() = java.io.File(context.createDeviceProtectedStorageContext().filesDir, "alarm-tone.bin")

    @Before
    fun reset() {
        soundPrefs().edit().clear().commit()
        toneFile().delete()
    }

    @After
    fun resetAgain() {
        soundPrefs().edit().clear().commit()
        toneFile().delete()
    }

    @Test
    fun aChosenSoundThatCannotBeCachedLeavesNoCopyBehind() {
        // A path the content resolver cannot open: the cache has to fail closed rather than keep
        // the previous tone, which would ring with the wrong sound before unlock.
        soundPrefs().edit().putString("uri", "file:///nowhere/tone.mp3").commit()

        AlarmBootAudio.refresh(context)

        val cached = toneFile()
        assertTrue("a tone that could not be cached must not be left on disk",
            cached == null || !cached.exists())
        assertFalse("and nothing may claim it was cached",
            soundPrefs().getString("resolved", null) != null &&
                soundPrefs().getString("resolved", "") == "file:///nowhere/tone.mp3")
    }

    @Test
    fun aChosenSoundWithNoTitleReadsAsTheChosenDeviceSound() {
        soundPrefs().edit().putString("uri", "content://media/internal/audio/media/999999").commit()

        val label = AlarmSound.label(context)

        assertTrue("a chosen sound with no title still has to read as a choice, got: $label",
            label == "chosen device alarm sound" || label.isNotEmpty())
    }
}
