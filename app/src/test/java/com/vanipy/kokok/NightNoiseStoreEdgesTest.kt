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
 * The night-noise store's other side: a phone that is still locked when a level or a stop arrives,
 * a store that has no session list yet, a session with no levels in it, a night written by a build
 * that did not record snoring estimates, and the credential-protected check itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightNoiseStoreEdgesTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        NightNoiseStore.clear(context)
        NightNoiseStore.file(context).delete()
    }

    private fun minute(i: Int, avg: Double, max: Double) = NightNoiseModel.Minute((i * 60_000L), avg, max)

    private fun writeStore(json: String) {
        NightNoiseStore.file(context).parentFile?.mkdirs()
        NightNoiseStore.file(context).writeText(json)
    }

    @Test
    fun aLockedPhoneIgnoresALevelASnoreAStopAndAClear() {
        val start = 1_700_000_000_000L
        NightNoiseStore.beginSession(context, start, snore = true)
        userManager.setUserUnlocked(false)
        NightNoiseStore.appendMinute(context, start, minute(0, 30.0, 40.0))
        NightNoiseStore.appendSnore(context, start, NightNoiseModel.SnoreMinute(0L, 0.5, 0.6))
        NightNoiseStore.endSession(context, start, start + 60_000L, "stopped while locked")
        NightNoiseStore.clear(context)
        userManager.setUserUnlocked(true)
        val summary = NightNoiseStore.summary(context)
        assertTrue("the session has to survive a locked phone, got: $summary", summary.contains("(still open)"))
        assertFalse("and the stop while locked must not be written", summary.contains("stopped while locked"))
    }

    @Test
    fun theStoreRefusesADeviceProtectedContext() {
        try {
            NightNoiseStore.file(context.createDeviceProtectedStorageContext())
            org.junit.Assert.fail("night noise records must never live in device-protected storage")
        } catch (e: IllegalStateException) {
            assertTrue("the refusal says what it is for, got: ${e.message}",
                e.message!!.contains("credential-protected"))
        }
    }

    @Test
    fun aLevelOrASnoreWithNoSessionListIsIgnored() {
        NightNoiseStore.appendMinute(context, 1_000L, minute(0, 30.0, 40.0))
        NightNoiseStore.appendSnore(context, 1_000L, NightNoiseModel.SnoreMinute(0L, 0.5, 0.6))
        assertTrue(NightNoiseStore.summary(context).contains("No night recorded"))
    }

    @Test
    fun aStopWithNoSessionListStillRecordsTheStatus() {
        NightNoiseStore.endSession(context, 1_000L, 2_000L, "Nothing was running.")
        assertTrue(NightNoiseStore.status(context).contains("Nothing was running"))
    }

    @Test
    fun anOpenSessionWithNoLevelsIsClosedAtItsStart() {
        val start = 1_700_000_000_000L
        NightNoiseStore.beginSession(context, start)
        NightNoiseStore.closeStale(context)
        val summary = NightNoiseStore.summary(context)
        assertTrue("it has to be closed, got: $summary", summary.contains("Android or a restart ended"))
        assertFalse("and not left open", summary.contains("(still open)"))
    }

    @Test
    fun aStoreWithNothingOpenSaysNothingChanged() {
        val start = 1_700_000_000_000L
        NightNoiseStore.beginSession(context, start)
        NightNoiseStore.endSession(context, start, start + 60_000L, "Stopped by you.")
        NightNoiseStore.closeStale(context)
        assertTrue("a session that already ended is left alone",
            NightNoiseStore.status(context).contains("Stopped by you"))
    }

    @Test
    fun aNightWrittenWithoutSnoringEstimatesGetsThemOnTheFirstOne() {
        writeStore("""{"status":"Listening.","nights":[{"start":1700000000000,"end":0,
            "minutes":[[0,30.0,40.0]],"snore":true}]}""")
        NightNoiseStore.appendSnore(context, 1_700_000_000_000L, NightNoiseModel.SnoreMinute(0L, 0.8, 0.9))
        val summary = NightNoiseStore.summary(context)
        assertTrue("the estimate has to land in the night that had no list, got: $summary",
            summary.contains("snoring-like minute"))
    }

    @Test
    fun anEmptyNightListStillReadsAsNoNightRecorded() {
        writeStore("""{"status":"Listening.","nights":[]}""")
        assertTrue(NightNoiseStore.summary(context).contains("No night recorded"))
    }

    @Test
    fun aNightWithNoLevelsSaysSoAndOneStillOpenSaysSo() {
        val start = 1_700_000_000_000L
        NightNoiseStore.beginSession(context, start)
        val summary = NightNoiseStore.summary(context)
        assertTrue("a session with no levels says so, got: $summary", summary.contains("no levels recorded"))
        assertTrue("and an unfinished one is marked open", summary.contains("(still open)"))
    }

    @Test
    fun aSecondSessionIsAddedToTheListAndTheOldOneIsStillThere() {
        NightNoiseStore.beginSession(context, 1_700_000_000_000L)
        NightNoiseStore.beginSession(context, 1_700_000_100_000L)
        NightNoiseStore.endSession(context, 1_700_000_100_000L, 1_700_000_200_000L, "Stopped by you.")
        val stored = org.json.JSONObject(NightNoiseStore.file(context).readText())
        assertTrue("both sessions have to be in the store, got: $stored", stored.getJSONArray("nights").length() == 2)
        assertTrue("the second one is the one that was stopped", NightNoiseStore.status(context).contains("Stopped by you"))
    }

    @Test
    fun closingStaleOnAStoreWithNoNightsChangesNothing() {
        NightNoiseStore.setStatus(context, "Off.")
        NightNoiseStore.closeStale(context)
        assertTrue("nothing was open, so the status stays", NightNoiseStore.status(context).contains("Off."))
    }

    @Test
    fun aNightWithNoListsAtAllReadsAsNoLevels() {
        writeStore("""{"status":"Listening.","nights":[{"start":1700000000000,"end":0,"snore":true}]}""")
        val summary = NightNoiseStore.summary(context)
        assertTrue("a night with no levels says so, got: $summary", summary.contains("no levels recorded"))
        assertTrue("a night that asked for snoring with no list reads as none, got: $summary",
            summary.contains("0 snoring-like minute(s) in 0 stretch(es) out of 0 analyzed"))
    }
}
