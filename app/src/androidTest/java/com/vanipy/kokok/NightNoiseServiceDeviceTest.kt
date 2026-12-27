package com.vanipy.kokok

import android.Manifest
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Night listening on a device: the microphone, the foreground service and the loop that turns audio
 * into one loudness number per minute only exist on a phone. A JVM test can only read the store.
 *
 * The assertions are what the screen would say: a started session reads as listening, and a stopped
 * one says who stopped it.
 */
@RunWith(AndroidJUnit4::class)
class NightNoiseServiceDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before
    fun grantTheMicrophone() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.RECORD_AUDIO,
        )
        stopListening()
    }

    /**
     * Stop and wait until the service is really gone. A stop is asynchronous, and starting a second
     * session before the first one is torn down returns early without calling startForeground, which
     * Android then reports as a foreground service that never started.
     */
    private fun stopListening() {
        val deadline = System.currentTimeMillis() + 15_000
        while (NightNoiseService.active && System.currentTimeMillis() < deadline) {
            context.startService(
                Intent(context, NightNoiseService::class.java).setAction(NightNoiseService.ACTION_STOP),
            )
            Thread.sleep(250)
        }
        awaitStatus { it.startsWith("Stopped") }
        Thread.sleep(500)
    }

    private fun awaitStatus(seconds: Long = 20, matches: (String) -> Boolean): String {
        val deadline = System.currentTimeMillis() + seconds * 1000
        var status = NightNoiseStore.status(context)
        while (System.currentTimeMillis() < deadline) {
            status = NightNoiseStore.status(context)
            if (matches(status)) return status
            Thread.sleep(250)
        }
        return status
    }

    @Test
    fun startingItListensAndStoppingItSaysWhoStoppedIt() {
        context.startForegroundService(
            Intent(context, NightNoiseService::class.java).putExtra(NightNoiseService.EXTRA_SNORE, false),
        )
        val listening = awaitStatus { it.startsWith("Listening for sound levels") }
        assertTrue("a started session has to read as listening, got: $listening",
            listening.startsWith("Listening for sound levels"))

        context.startService(
            Intent(context, NightNoiseService::class.java).setAction(NightNoiseService.ACTION_STOP),
        )
        val stopped = awaitStatus { it.startsWith("Stopped") }
        assertTrue("the stop has to be attributed, got: $stopped", stopped.startsWith("Stopped by you."))
    }

    @Test
    fun theSnoringOptionScoresThroughTheBundledModel() {
        context.startForegroundService(
            Intent(context, NightNoiseService::class.java).putExtra(NightNoiseService.EXTRA_SNORE, true),
        )
        val status = awaitStatus { it.startsWith("Listening") }
        assertTrue(
            "with the model loaded the session says it scores too, got: $status",
            status.startsWith("Listening for sound levels and an experimental snoring estimate."),
        )
        context.startService(
            Intent(context, NightNoiseService::class.java).setAction(NightNoiseService.ACTION_STOP),
        )
        awaitStatus { it.startsWith("Stopped") }
    }
}
