package com.vanipy.kokok

import android.content.Context
import android.os.UserManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The night-noise store's branches: a locked phone writing nothing, a session that Android ended,
 * a session left open, levels and snoring estimates in the summary, a corrupt file, and a clear that
 * keeps the rest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightNoiseStoreTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        NightNoiseStore.clear(context)
        NightNoiseStore.file(context).delete()
    }

    private fun minute(i: Int, avg: Double, max: Double) = NightNoiseModel.Minute((i * 60_000L), avg, max)
    private fun snoreMinute(i: Int, fraction: Double, peak: Double) =
        NightNoiseModel.SnoreMinute((i * 60_000L), fraction, peak)

    @Test
    fun aLockedPhoneWritesNothingAndSaysToUnlock() {
        userManager.setUserUnlocked(false)
        NightNoiseStore.setStatus(context, "should not be written")
        NightNoiseStore.beginSession(context, 1_000L, snore = true)
        NightNoiseStore.closeStale(context)
        assertTrue(NightNoiseStore.status(context).contains("Unlock phone"))
        assertTrue(NightNoiseStore.summary(context).contains("Unlock phone"))
        userManager.setUserUnlocked(true)
        assertFalse(NightNoiseStore.status(context).contains("should not be written"))
    }

    @Test
    fun aSessionRecordsLevelsAndASnoringEstimateInTheSummary() {
        val start = 1_700_000_000_000L
        NightNoiseStore.beginSession(context, start, snore = true)
        NightNoiseStore.setStatus(context, "Listening for sound levels.")
        for (i in 0 until 5) NightNoiseStore.appendMinute(context, start, minute(i, 30.0 + i, 40.0 + i))
        for (i in 0 until 3) NightNoiseStore.appendSnore(context, start, snoreMinute(i, 0.8, 0.9))
        NightNoiseStore.endSession(context, start, start + 300_000L, "Stopped by you.")
        val summary = NightNoiseStore.summary(context)
        assertTrue(summary.contains("min, typical"))
        assertTrue(summary.contains("snoring-like minute"))
        assertTrue(summary.contains("Stopped by you."))
    }

    @Test
    fun aSessionLeftOpenIsClosedAsEndedByThePhone() {
        val start = 1_700_000_000_000L
        NightNoiseStore.beginSession(context, start)
        NightNoiseStore.appendMinute(context, start, minute(0, 31.0, 41.0))
        NightNoiseStore.closeStale(context)
        val summary = NightNoiseStore.summary(context)
        assertTrue(summary.contains("Android or a restart ended"))
        assertFalse(summary.contains("(still open)"))
    }

    @Test
    fun anEmptyStoreSaysNoNightWasRecorded() {
        val summary = NightNoiseStore.summary(context)
        assertTrue(summary.contains("No night recorded"))
    }

    @Test
    fun aCorruptFileIsReportedAndNeverFatal() {
        NightNoiseStore.file(context).parentFile?.mkdirs()
        NightNoiseStore.file(context).writeText("not json at all")
        assertTrue(NightNoiseStore.status(context).isNotEmpty())
        // a write after a corrupt read must still leave a readable store
        NightNoiseStore.setStatus(context, "recovered")
        assertTrue(NightNoiseStore.status(context).contains("recovered"))
    }

    @Test
    fun aMinuteForASessionThatIsNotThereIsIgnoredAndClearKeepsTheStatus() {
        NightNoiseStore.beginSession(context, 1_000L)
        NightNoiseStore.appendMinute(context, 999_999L, minute(0, 30.0, 40.0))
        NightNoiseStore.appendSnore(context, 999_999L, snoreMinute(0, 0.5, 0.5))
        NightNoiseStore.setStatus(context, "kept")
        NightNoiseStore.clear(context)
        assertTrue(NightNoiseStore.summary(context).contains("No night recorded"))
        assertTrue(NightNoiseStore.status(context).contains("kept"))
    }
    @Test
    fun aWriteThatFailsIsRolledBackAndReported() {
        // A full disk is the failure this catch exists for, and no test can ask a device for one.
        // The atomic file is swapped for one whose write throws, so the rollback runs for real.
        val saved = NightNoiseStore.atomicFor
        try {
            NightNoiseStore.atomicFor = { f ->
                object : android.util.AtomicFile(f) {
                    override fun startWrite(): java.io.FileOutputStream =
                        object : java.io.FileOutputStream(f) {
                            override fun write(b: ByteArray) { throw java.io.IOException("disk full") }
                        }
                }
            }
            try {
                NightNoiseStore.setStatus(context, "must not be stored")
                org.junit.Assert.fail("a write that fails must not be swallowed")
            } catch (e: java.io.IOException) {
                org.junit.Assert.assertEquals("disk full", e.message)
            }
        } finally {
            NightNoiseStore.atomicFor = saved
        }
        assertTrue("the store still reads after a failed write",
            NightNoiseStore.status(context).isNotEmpty())
    }
}
