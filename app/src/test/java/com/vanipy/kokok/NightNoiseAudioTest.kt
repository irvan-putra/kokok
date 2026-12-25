package com.vanipy.kokok

import android.Manifest
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/**
 * The night-noise service with a microphone that actually delivers samples: the level path runs, the
 * snoring model is scored on real audio, and a failing model is dropped mid-night rather than ending
 * the session.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightNoiseAudioTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalFactory = NightNoiseService.classifierFactory

    /** A microphone that returns a quiet tone, so the loop has something real to measure. */
    private val tone = object : ShadowAudioRecord.AudioRecordSource {
        private var phase = 0.0
        override fun readInShortArray(shortArray: ShortArray, offset: Int, size: Int, isBlocking: Boolean): Int {
            for (i in 0 until size) {
                phase += 2.0 * Math.PI * 220.0 / 16000.0
                shortArray[offset + i] = (Math.sin(phase) * 3000).toInt().toShort()
            }
            return size
        }
    }

    @Before
    fun reset() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseStore.clear(context)
        NightNoiseStore.file(context).delete()
        ShadowAudioRecord.setSource(tone)
        NightNoiseService.active = false
    }

    @After
    fun stop() {
        NightNoiseService.classifierFactory = originalFactory
        ShadowAudioRecord.clearSource()
        NightNoiseService.active = false
        NightNoiseStore.clear(context)
    }

    private fun runSession(withSnore: Boolean, millis: Long = 700) {
        val controller = Robolectric.buildService(NightNoiseService::class.java).create()
        controller.get().onStartCommand(Intent(context, NightNoiseService::class.java)
            .putExtra(NightNoiseService.EXTRA_SNORE, withSnore), 0, 1)
        Thread.sleep(millis)
        controller.destroy()
        Thread.sleep(300)
    }

    @Test
    fun levelsAreMeasuredFromRealSamples() {
        NightNoiseService.classifierFactory = { null }
        runSession(withSnore = false)
        assertFalse(NightNoiseService.active)
        assertTrue(NightNoiseStore.status(context).isNotEmpty())
    }

    @Test
    fun theSnoringModelIsScoredOnRealAudio() {
        var scored = 0
        NightNoiseService.classifierFactory = {
            object : SnoreClassifier {
                override fun score(window: FloatArray): Float { scored++; return 0.4f }
                override fun close() = Unit
            }
        }
        runSession(withSnore = true)
        assertFalse(NightNoiseService.active)
        assertTrue("the model was never given a window", scored > 0)
    }

    @Test
    fun aModelThatFailsMidNightIsDroppedAndTheSessionKeepsGoing() {
        var closed = false
        NightNoiseService.classifierFactory = {
            object : SnoreClassifier {
                override fun score(window: FloatArray): Float = throw IllegalStateException("model went away")
                override fun close() { closed = true }
            }
        }
        runSession(withSnore = true)
        // The session survives the model failing and ends by releasing the microphone, and the model
        // is closed rather than left holding the runtime. The failure message itself is only visible
        // while the session still runs, because ending it replaces the status.
        assertTrue(closed)
        assertTrue(NightNoiseStore.status(context).contains("Microphone released"))
        assertFalse(NightNoiseService.active)
    }
}
