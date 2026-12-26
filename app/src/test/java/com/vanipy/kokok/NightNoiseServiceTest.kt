package com.vanipy.kokok

import android.Manifest
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The night-noise service as Android drives it: a start, a stop, a refusal, and a session that ends
 * with the microphone released. The recorder and the snoring model are the phone's, so the tests
 * take the paths that do not need them and assert on what the service told the store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightNoiseServiceTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalFactory = NightNoiseService.classifierFactory

    @After
    fun restore() {
        NightNoiseService.classifierFactory = originalFactory
        NightNoiseService.active = false
        NightNoiseStore.clear(context)
    }

    private fun start(intent: Intent?): org.robolectric.android.controller.ServiceController<NightNoiseService> {
        val controller = Robolectric.buildService(NightNoiseService::class.java).create()
        controller.get().onStartCommand(intent, 0, 1)
        return controller
    }

    @Test
    fun stopActionSaysWhoStoppedItAndEndsTheService() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = start(Intent(context, NightNoiseService::class.java)
            .setAction(NightNoiseService.ACTION_STOP))
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun refusesWithoutMicrophonePermission() {
        shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = start(null)
        assertTrue(NightNoiseStore.status(context).contains("Not started"))
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertFalse(NightNoiseService.active)
        controller.destroy()
    }

    @Test
    fun aSessionEndsWithTheMicrophoneReleased() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // The snoring model cannot load on a machine with no model file: the session still runs.
        NightNoiseService.classifierFactory = { null }
        val controller = start(Intent(context, NightNoiseService::class.java)
            .putExtra(NightNoiseService.EXTRA_SNORE, true))
        Thread.sleep(150)
        controller.destroy()
        Thread.sleep(250)
        assertFalse(NightNoiseService.active)
        assertTrue(NightNoiseStore.status(context).isNotEmpty())
    }

    @Test
    fun aSessionWithASnoringModelIsStartedAndTheModelIsClosed() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        var closed = false
        NightNoiseService.classifierFactory = {
            object : SnoreClassifier {
                override fun score(window: FloatArray): Float = 0.5f
                override fun close() { closed = true }
            }
        }
        val controller = start(Intent(context, NightNoiseService::class.java)
            .putExtra(NightNoiseService.EXTRA_SNORE, true))
        Thread.sleep(120)
        controller.destroy()
        Thread.sleep(200)
        assertTrue(closed)
        assertFalse(NightNoiseService.active)
    }

    @Test
    fun aSecondStartWhileRunningIsIgnoredAndDestroyReleasesTheLock() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.classifierFactory = { null }
        val controller = start(null)
        controller.get().onStartCommand(null, 0, 2) // already running: no second session
        Thread.sleep(100)
        controller.destroy()
        Thread.sleep(200)
        assertFalse(NightNoiseService.active)
    }

    @Test
    fun bindReturnsNothingAndStopIsSafeToCall() {
        val controller = Robolectric.buildService(NightNoiseService::class.java).create()
        assertEquals(null, controller.get().onBind(null))
        NightNoiseService.stop(context)
        controller.destroy()
    }
    @Test
    fun aStoreThatCannotWriteStillEndsTheSessionAndReleasesTheMicrophone() {
        // The teardown writes what it measured. If that write fails the session must still end:
        // a store that cannot write is not a reason to leave the microphone held.
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.classifierFactory = { null }
        val controller = start(null)
        Thread.sleep(150)
        val saved = NightNoiseStore.atomicFor
        try {
            NightNoiseStore.atomicFor = { throw java.io.IOException("disk full") }
            controller.destroy()
            Thread.sleep(300)
        } finally {
            NightNoiseStore.atomicFor = saved
        }
        assertFalse("a failed write must not leave the session open", NightNoiseService.active)
    }
}
