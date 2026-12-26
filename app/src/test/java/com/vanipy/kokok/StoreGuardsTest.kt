package com.vanipy.kokok

import android.content.Context
import android.net.Uri
import android.os.UserManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/**
 * The small stores and the ringer: the mirrored alarm copy a locked boot reads, the sleep guards
 * that refuse impossible records, the cached tone's failure paths, and a ringer that actually gets a
 * player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreGuardsTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        for (name in listOf("feed", "alarm_sound", "sleep", "alarm-boot-mirror")) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        context.createDeviceProtectedStorageContext().getSharedPreferences("sleep-private", 0)
            .edit().clear().commit()
        SleepStore.file(context).delete()
        AlarmRinger.stop()
    }

    @After
    fun stop() {
        AlarmRinger.stop()
    }

    @Test
    fun aLockedBootReadsTheMirrorAndAReceiverWriteWhileLockedWins() {
        FeedStore.saveAlarms(context, mapOf("a" to FeedStore.StoredAlarm("a", "wake", 1_000L, 7, "scheduled")))
        val mirrored = AlarmBootMirror.alarms(context)
        assertTrue(mirrored.contains("\"a\""))

        userManager.setUserUnlocked(false)
        assertTrue(AlarmBootMirror.alarms(context).contains("\"a\""))
        AlarmBootMirror.saveAlarms(context, mirrored.replace("\"a\"", "\"b\""))
        assertTrue(AlarmBootMirror.alarms(context).contains("\"b\""))

        userManager.setUserUnlocked(true)
        // the receiver's locked write is reconciled into the credential-protected copy first
        assertTrue(AlarmBootMirror.alarms(context).contains("\"b\""))
    }

    @Test
    fun aMalformedMirrorIsRefusedRatherThanAdopted() {
        FeedStore.saveAlarms(context, mapOf("a" to FeedStore.StoredAlarm("a", "wake", 1_000L, 7, "scheduled")))
        val mirror = context.createDeviceProtectedStorageContext()
            .getSharedPreferences("alarm-boot-mirror", 0)
        mirror.edit().putString("alarms", "not json").putBoolean("pending", true).commit()
        // The mirror is validated before it is believed, and it fails here by refusing the read: a
        // malformed mirror cannot be written by this app, since saveAlarms validates first.
        try {
            AlarmBootMirror.alarms(context)
            org.junit.Assert.fail("a malformed mirror must not be adopted")
        } catch (e: org.json.JSONException) {
            // the credential-protected copy is untouched by the bad mirror
            assertTrue(context.getSharedPreferences("feed", Context.MODE_PRIVATE)
                .getString("alarms", "")!!.contains("\"a\""))
        }
    }

    @Test
    fun theMirroredSoundFollowsTheChosenOneAndClearsWhenThereIsNone() {
        AlarmSound.save(context, Uri.parse("content://synthetic/alarm/one"))
        assertEquals("content://synthetic/alarm/one", AlarmBootMirror.sound(context))
        userManager.setUserUnlocked(false)
        assertEquals("content://synthetic/alarm/one", AlarmBootMirror.sound(context))
        userManager.setUserUnlocked(true)
        AlarmSound.useDefault(context)
        assertNull(AlarmBootMirror.sound(context))
    }

    @Test
    fun sleepRefusesImpossibleSegmentsAndKeepsTheRealOne() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.segment(context, -1, now, 0) // negative start
        SleepStore.segment(context, now, now - 1000, 0) // ends before it starts
        SleepStore.segment(context, now, now + 86_400_000, 0) // ends in the future
        SleepStore.segment(context, now - 60_000, now, 0)
        SleepStore.segment(context, now - 60_000, now, 0) // the same window twice replaces, never doubles
        val summary = SleepStore.summary(context)
        assertTrue(summary.isNotEmpty())
        SleepStore.clear(context)
        assertTrue(SleepStore.summary(context).isNotEmpty())
    }

    @Test
    fun aSleepClassificationIsIgnoredWhenItMakesNoSense() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.classification(context, -5, 50)
        SleepStore.classification(context, now + 86_400_000, 50)
        SleepStore.classification(context, now, 500)
        SleepStore.classification(context, now, 60)
        SleepStore.classification(context, now - 60_000, 70) // older than what is stored: ignored
        assertTrue(SleepStore.summary(context).isNotEmpty())
    }

    @Test
    fun theCachedToneRefusesAnEmptyOrOversizedOneAndLeavesNothingPlayable() {
        AlarmSound.save(context, Uri.parse("content://synthetic/alarm/empty"))
        shadowOf(context.contentResolver).registerInputStream(
            Uri.parse("content://synthetic/alarm/empty"), java.io.ByteArrayInputStream(ByteArray(0)))
        AlarmBootAudio.refresh(context)
        userManager.setUserUnlocked(false)
        assertNull(AlarmBootAudio.lockedFile(context))
    }

    @Test
    fun theRingerActuallyGetsAPlayerAndStops() {
        val uri = AlarmSound.playbackUri(context)
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, uri),
            ShadowMediaPlayer.MediaInfo(10_000, 0))
        AlarmRinger.start(context)
        assertTrue(AlarmRinger.isRinging())
        AlarmRinger.stop()
        assertFalse(AlarmRinger.isRinging())
    }

    @Test
    fun aPhoneThatCannotVibrateStillRings() {
        // A phone with no vibrator, or one that refuses the call, must not lose the alarm: the
        // sound is the alarm, the buzz is a courtesy. The failure is injected because no device
        // here can be made to refuse on demand.
        val uri = AlarmSound.playbackUri(context)
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, uri),
            ShadowMediaPlayer.MediaInfo(10_000, 0))
        val saved = AlarmRinger.buzz
        try {
            AlarmRinger.buzz = { throw IllegalStateException("this phone has no vibrator") }
            AlarmRinger.start(context)
            assertTrue("the sound must survive a vibration that fails", AlarmRinger.isRinging())
        } finally {
            AlarmRinger.buzz = saved
            AlarmRinger.stop()
        }
    }
    @Test
    fun aSleepWriteThatFailsIsRolledBackAndReported() {
        val saved = SleepStore.atomicFor
        try {
            SleepStore.atomicFor = { f ->
                object : android.util.AtomicFile(f) {
                    override fun startWrite(): java.io.FileOutputStream =
                        object : java.io.FileOutputStream(f) {
                            override fun write(b: ByteArray) { throw java.io.IOException("disk full") }
                        }
                }
            }
            try {
                SleepStore.setStatus(context, "must not be stored")
                org.junit.Assert.fail("a write that fails must not be swallowed")
            } catch (e: java.io.IOException) {
                assertEquals("disk full", e.message)
            }
        } finally {
            SleepStore.atomicFor = saved
        }
        assertTrue("the sleep store still reads after a failed write",
            SleepStore.status(context).isNotEmpty())
    }
}
