package com.vanipy.kokok

import android.content.Context
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightNoiseStoreTest {
    private val c get() = RuntimeEnvironment.getApplication() as Context
    @Before fun reset() { NightNoiseStore.file(c).delete() }

    @Test fun offByDefaultAndWritesNothing() {
        assertFalse(NightNoiseService.active)
        assertFalse(NightNoiseStore.file(c).exists())
        assertTrue(NightNoiseStore.summary(c).contains("No night recorded"))
        assertTrue(NightNoiseStore.status(c).startsWith("Off"))
    }

    @Test fun storesLevelsOnlyInCredentialProtectedFile() {
        assertTrue(NightNoiseStore.file(c).canonicalPath.startsWith(c.filesDir.canonicalPath))
        try { NightNoiseStore.file(c.createDeviceProtectedStorageContext()); fail("device-protected path accepted") }
        catch (expected: IllegalStateException) {}
        NightNoiseStore.beginSession(c, 1_000_000L)
        NightNoiseStore.appendMinute(c, 1_000_000L, NightNoiseModel.Minute(16, -55.04, -40.0))
        NightNoiseStore.endSession(c, 1_000_000L, 2_000_000L, "Stopped by you. Microphone released.")
        val raw = NightNoiseStore.file(c).readText()
        // only numbers and status text: no audio-like fields
        assertFalse(raw.contains("pcm", ignoreCase = true))
        assertFalse(raw.contains("audio", ignoreCase = true))
        val s = NightNoiseStore.summary(c)
        assertTrue(s.contains("no recordings"))
        assertTrue(s.contains("1 min"))
        assertTrue(s.contains("Alarm times are unchanged"))
    }

    @Test fun keepsFourteenNightsAndClearsLevels() {
        for (i in 0 until 20) {
            val start = 1_000_000L * (i + 1)
            NightNoiseStore.beginSession(c, start)
            NightNoiseStore.appendMinute(c, start, NightNoiseModel.Minute(i.toLong(), -50.0, -40.0))
            NightNoiseStore.endSession(c, start, start + 1000, "done")
        }
        val root = org.json.JSONObject(NightNoiseStore.file(c).readText())
        assertEquals(NightNoiseStore.MAX_NIGHTS, root.getJSONArray("nights").length())
        NightNoiseStore.clear(c)
        assertTrue(NightNoiseStore.summary(c).contains("No night recorded"))
    }

    @Test fun staleOpenSessionIsClosedHonestly() {
        NightNoiseStore.beginSession(c, 5_000_000L)
        NightNoiseStore.appendMinute(c, 5_000_000L, NightNoiseModel.Minute(90, -50.0, -45.0))
        NightNoiseStore.closeStale(c)
        assertTrue(NightNoiseStore.status(c).contains("ended the last session"))
        assertFalse(NightNoiseStore.summary(c).contains("still open"))
    }

    @Test fun neverTouchesAlarmsSleepOrFeedState() {
        val alarms = mapOf("fixture" to FeedStore.StoredAlarm("fixture", "synthetic", 2000000000000, 9, "scheduled"))
        FeedStore.saveAlarms(c, alarms)
        val before = c.getSharedPreferences("feed", 0).all.toMap()
        NightNoiseStore.beginSession(c, 1L)
        NightNoiseStore.appendMinute(c, 1L, NightNoiseModel.Minute(1, -50.0, -40.0))
        NightNoiseStore.endSession(c, 1L, 2L, "done")
        NightNoiseStore.clear(c)
        assertEquals(before, c.getSharedPreferences("feed", 0).all)
        assertEquals(alarms, FeedStore.alarms(c))
    }

    @Test fun stopHelperNeverThrowsWhenServiceIsNotRunning() {
        NightNoiseService.stop(c)
    }

    @Test fun manifestDeclaresMicrophoneOnlyForTheForegroundNoiseService() {
        val pi = c.packageManager.getPackageInfo(c.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS or android.content.pm.PackageManager.GET_SERVICES)
        assertTrue(pi.requestedPermissions!!.contains("android.permission.RECORD_AUDIO"))
        val svc = pi.services!!.first { it.name.endsWith("NightNoiseService") }
        assertFalse(svc.exported)
    }

    @Test fun snoringEstimateIsStoredAsNumbersAndLabeledExperimental() {
        NightNoiseStore.beginSession(c, 1_000_000L, snore = true)
        NightNoiseStore.appendMinute(c, 1_000_000L, NightNoiseModel.Minute(16, -55.0, -40.0))
        NightNoiseStore.appendSnore(c, 1_000_000L, NightNoiseModel.SnoreMinute(16, 0.5, 0.9))
        NightNoiseStore.appendSnore(c, 1_000_000L, NightNoiseModel.SnoreMinute(17, 0.0, 0.1))
        NightNoiseStore.endSession(c, 1_000_000L, 2_000_000L, "done")
        val s = NightNoiseStore.summary(c)
        assertTrue(s.contains("Experimental snoring estimate: 1 snoring-like minute(s)"))
        assertTrue(s.contains("never trained on your voice"))
        assertTrue(NightNoiseStore.file(c).readText().contains("snoreMinutes"))
    }

    @Test fun levelsOnlyNightHasNoSnoringLine() {
        NightNoiseStore.beginSession(c, 1_000_000L)
        NightNoiseStore.appendMinute(c, 1_000_000L, NightNoiseModel.Minute(16, -55.0, -40.0))
        NightNoiseStore.endSession(c, 1_000_000L, 2_000_000L, "done")
        assertFalse(NightNoiseStore.summary(c).contains("Experimental snoring estimate:"))
    }

    @Test fun bundledModelIsTheDocumentedOne() {
        val bytes = c.assets.open("yamnet.tflite").use { it.readBytes() }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("10c95ea3eb9a7bb4cb8bddf6feb023250381008177ac162ce169694d05c317de", sha)
    }
}
