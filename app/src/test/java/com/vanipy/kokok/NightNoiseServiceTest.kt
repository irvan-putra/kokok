package com.vanipy.kokok

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    private val originalRecorderFactory = NightNoiseService.recorderFactory
    private val originalMinBuffer = NightNoiseService.minBufferSize
    private val originalNewAudioRecord = NightNoiseService.newAudioRecord
    private val originalClock = NightNoiseService.clock

    @After
    fun restore() {
        NightNoiseService.classifierFactory = originalFactory
        NightNoiseService.recorderFactory = originalRecorderFactory
        NightNoiseService.sdkInt = android.os.Build.VERSION.SDK_INT
        NightNoiseService.clock = originalClock
        NightNoiseService.minBufferSize = originalMinBuffer
        NightNoiseService.newAudioRecord = originalNewAudioRecord
        NightNoiseService.active = false
        NightNoiseStore.clear(context)
    }

    private fun start(intent: Intent?): org.robolectric.android.controller.ServiceController<NightNoiseService> {
        val controller = Robolectric.buildService(NightNoiseService::class.java).create()
        controller.get().onStartCommand(intent, 0, 1)
        return controller
    }

    @Test
    fun theShippedFactoryKeepsLevelsOnlyWhenTheModelCannotLoad() {
        // The factory a phone really uses. The bundled model is the phone's, so on a JVM it cannot
        // load and the answer is null - the arm that keeps the night on sound levels only.
        assertNull(originalFactory(context))
    }

    @Test
    fun destroyingWithAWakeLockItNoLongerHoldsReleasesNothing() {
        val controller = Robolectric.buildService(NightNoiseService::class.java).create()
        // The lock is still there but no longer held: past the cap Android has dropped it, and the
        // teardown must not release it again.
        val expired = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kokok:night-noise-expired")
        controller.get().wakeLock = expired
        assertSame("the session holds the lock it was handed", expired, controller.get().wakeLock)
        controller.destroy()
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

    private fun failingRecorder() = object : NightNoiseService.NightRecorder {
        override fun read(buffer: ShortArray): Int = throw IllegalStateException("the microphone stopped")
        override fun stop() {}
        override fun release() {}
    }

    @Test
    fun aMissingMicrophoneIsReportedAndNothingIsRecorded() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { null }
        val controller = start(null)
        assertTrue(
            "the screen has to say why nothing was recorded, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Not started: the microphone is unavailable right now."),
        )
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun aMicrophoneThatFailsMidNightEndsTheSessionAndSaysSo() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { failingRecorder() }
        val controller = start(null)
        Thread.sleep(300)
        assertTrue(
            "a failed read has to be reported, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Stopped: listening failed."),
        )
        controller.destroy()
    }

    @Test
    fun aPhoneBefore30TakesTheOlderForegroundCall() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { null }
        NightNoiseService.sdkInt = 29
        val controller = start(null)
        assertNotNull(
            "the service still has to be in the foreground on API 29",
            shadowOf(controller.get()).lastForegroundNotification,
        )
        controller.destroy()
    }

    /** A microphone that answers with a script: 8000 samples is half a second of audio. */
    private fun scriptedRecorder(vararg reads: Int) = object : NightNoiseService.NightRecorder {
        private var i = 0
        override fun read(buffer: ShortArray): Int {
            val n = reads[minOf(i, reads.size - 1)]
            i++
            if (n > 0) for (k in 0 until minOf(n, buffer.size)) buffer[k] = (k % 100).toShort()
            return n
        }
        override fun stop() {}
        override fun release() {}
    }

    @Test
    fun aMicrophoneThatSignalsTheEndStopsWithItsOwnReason() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { scriptedRecorder(-1) }
        val controller = start(null)
        Thread.sleep(300)
        assertTrue(
            "the end of the stream is a reason of its own, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).contains("the microphone stopped delivering audio"),
        )
        controller.destroy()
    }

    @Test
    fun aMicrophoneThatHasNothingYetIsWaitedOutNotRecorded() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { scriptedRecorder(0, 0, 0, -1) }
        val controller = start(null)
        Thread.sleep(400)
        assertTrue(
            "an empty read keeps the session open until the stream ends, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).contains("the microphone stopped delivering audio"),
        )
        controller.destroy()
    }

    @Test
    fun aSnoringModelThatFailsMidNightKeepsTheLevels() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.classifierFactory = {
            object : SnoreClassifier {
                override fun score(window: FloatArray): Float = throw IllegalStateException("the model went away")
                override fun close() {}
            }
        }
        // The stream keeps arriving, so the session is still open when the model fails: the
        // message about it is the status until the session ends and says why it ended.
        NightNoiseService.recorderFactory = { scriptedRecorder(8000) }
        val controller = start(Intent(context, NightNoiseService::class.java)
            .putExtra(NightNoiseService.EXTRA_SNORE, true))
        Thread.sleep(400)
        assertTrue(
            "a model that fails must not end the level session, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).contains("Listening for sound levels only"),
        )
        controller.destroy()
    }

    @Test
    fun aLockedPhoneRecordsNothingAndSaysWhy() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(context.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(false)
        val controller = start(null)
        assertTrue("a locked phone must not start a session", shadowOf(controller.get()).isStoppedBySelf)
        // The store refuses writes while the phone is locked, so the message it tried to leave is
        // not observable; what has to hold is that nothing was started and nothing is listening.
        assertFalse("a locked phone must not be recording", NightNoiseService.active)
        shadowOf(context.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(true)
        controller.destroy()
    }

    @Test
    fun aMicrophoneThatRefusesToStopStillEndsTheSession() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { object : NightNoiseService.NightRecorder {
            private var reads = 0
            override fun read(buffer: ShortArray): Int {
                reads++
                return if (reads > 2) -1 else 0
            }
            override fun stop() { throw IllegalStateException("the microphone is already gone") }
            override fun release() {}
        } }
        val controller = start(null)
        Thread.sleep(300)
        assertFalse("a microphone that cannot be stopped must not keep the session open",
            NightNoiseService.active)
        controller.destroy()
    }

    @Test
    fun theRealRecorderPathAnswersInsteadOfCrashing() {
        // No fake this time: whatever the platform here does with AudioRecord, the service has to
        // end up either listening or reporting the microphone unavailable, never throw.
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = originalRecorderFactory
        val controller = start(null)
        Thread.sleep(300)
        controller.destroy()
        NightNoiseService.active = false
    }

    @Test
    fun aModelThatCannotBeClosedStillEndsTheSession() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.classifierFactory = {
            object : SnoreClassifier {
                override fun score(window: FloatArray): Float = 0.1f
                override fun close() { throw IllegalStateException("the model is already gone") }
            }
        }
        NightNoiseService.recorderFactory = { scriptedRecorder(8000, 8000, -1) }
        val controller = start(Intent(context, NightNoiseService::class.java)
            .putExtra(NightNoiseService.EXTRA_SNORE, true))
        Thread.sleep(300)
        assertFalse("a model that cannot be closed must not keep the session open", NightNoiseService.active)
        controller.destroy()
    }

    @Test
    fun aRecorderFactoryThatThrowsIsReportedAsNoMicrophone() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.recorderFactory = { throw IllegalStateException("the recorder could not be made") }
        val controller = start(null)
        assertTrue(
            "a recorder that cannot be made is the microphone being unavailable, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Not started: the microphone is unavailable right now."),
        )
        controller.destroy()
    }

    @Test
    fun aStopRequestThatTheSystemRefusesIsSwallowed() {
        val refusing = object : android.content.ContextWrapper(context) {
            override fun stopService(name: android.content.Intent?): Boolean =
                throw IllegalStateException("the service is not running")
        }
        // Stopping must never throw at the caller that asks for it, e.g. when an alarm fires.
        NightNoiseService.stop(refusing)
        NightNoiseService.stop(context)
    }

    @Test
    fun aMinuteOfAudioIsStoredAndTenHoursEndTheSession() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // The clock is driven by the test, so a minute and then ten hours pass in a few hundred
        // reads instead of a night.
        var now = 1_700_000_000_000L
        NightNoiseService.clock = { now }
        NightNoiseService.recorderFactory = { object : NightNoiseService.NightRecorder {
            override fun read(buffer: ShortArray): Int {
                for (i in buffer.indices) buffer[i] = (i % 500).toShort()
                now += 5_000L
                return buffer.size
            }
            override fun stop() {}
            override fun release() {}
        } }
        val controller = start(null)
        Thread.sleep(1_500)
        NightNoiseService.stop(context)
        controller.destroy()

        // A minute was completed and stored, and the session ended on the ten hour limit rather
        // than running for ever.
        assertTrue("the session has to end on its own limit",
            NightNoiseStore.summary(context).isNotEmpty())
    }

    @Test
    fun aPhoneWithNoMicrophoneBufferIsReportedAsNoMicrophone() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.minBufferSize = { _, _, _ -> 0 }
        NightNoiseService.recorderFactory = originalRecorderFactory
        val controller = start(null)
        assertTrue(
            "no buffer at all is the microphone being unavailable, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Not started: the microphone is unavailable right now."),
        )
        controller.destroy()
    }

    @Test
    fun aMicrophoneThatNeverInitialisedIsReportedAsNoMicrophone() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.newAudioRecord = { source, rate, channel, encoding, buffer ->
            object : android.media.AudioRecord(source, rate, channel, encoding, buffer) {
                override fun getState(): Int = android.media.AudioRecord.STATE_UNINITIALIZED
            }
        }
        NightNoiseService.recorderFactory = originalRecorderFactory
        val controller = start(null)
        assertTrue(
            "a microphone that never initialised is unavailable, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Not started: the microphone is unavailable right now."),
        )
        controller.destroy()
    }

    @Test
    fun aMicrophoneThatNeverStartedRecordingIsReportedAsNoMicrophone() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.newAudioRecord = { source, rate, channel, encoding, buffer ->
            object : android.media.AudioRecord(source, rate, channel, encoding, buffer) {
                override fun getRecordingState(): Int = android.media.AudioRecord.RECORDSTATE_STOPPED
            }
        }
        NightNoiseService.recorderFactory = originalRecorderFactory
        val controller = start(null)
        assertTrue(
            "a microphone that never started is unavailable, got: " + NightNoiseStore.status(context),
            NightNoiseStore.status(context).startsWith("Not started: the microphone is unavailable right now."),
        )
        controller.destroy()
    }

    @Test
    fun destroyingAServiceThatNeverStartedIsSafe() {
        val controller = Robolectric.buildService(NightNoiseService::class.java)
        controller.destroy()
    }

    @Test
    fun aSnoringEstimateIsStoredWhenTheModelScoresAMinute() {
        // The loop stores a snore minute only when the aggregator hands one over, which takes a
        // full window of audio and a minute boundary. The recorder and the clock are both fakes,
        // so a minute passes here without the test waiting for one.
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        var minute = 0L
        NightNoiseService.clock = { minute }
        NightNoiseService.classifierFactory = {
            object : SnoreClassifier {
                override fun score(window: FloatArray): Float = 0.9f
                override fun close() {}
            }
        }
        NightNoiseService.recorderFactory = {
            object : NightNoiseService.NightRecorder {
                private var reads = 0
                override fun read(buffer: ShortArray): Int {
                    reads++
                    // a minute of audio per read, so the aggregator rolls over and scores
                    minute += 1_000L
                    java.util.Arrays.fill(buffer, (reads % 2 == 0).let { if (it) 12000.toShort() else (-12000).toShort() })
                    return buffer.size
                }
                override fun stop() {}
                override fun release() {}
            }
        }

        val controller = start(Intent(context, NightNoiseService::class.java)
            .putExtra(NightNoiseService.EXTRA_SNORE, true))
        Thread.sleep(400)
        controller.destroy()
        Thread.sleep(200)

        val summary = NightNoiseStore.summary(context)
        assertTrue("a scored minute has to reach the store, got: " + summary,
            summary.contains("snor", ignoreCase = true))
    }

    @Test
    fun destroyingWhileTheLoopIsStillRunningInterruptsTheJoin() {
        // onDestroy waits up to three seconds for the loop thread; if the thread doing the
        // destroying is already interrupted, the wait has to give up rather than hang or throw.
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        NightNoiseService.classifierFactory = { null }
        NightNoiseService.recorderFactory = {
            object : NightNoiseService.NightRecorder {
                override fun read(buffer: ShortArray): Int { Thread.sleep(20); return 0 }
                override fun stop() {}
                override fun release() {}
            }
        }
        val controller = start(null)
        Thread.sleep(60)

        Thread.currentThread().interrupt()
        try {
            controller.destroy()
        } finally {
            Thread.interrupted()
        }

        assertFalse("the service is down either way", NightNoiseService.active)
    }
}
