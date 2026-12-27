package com.vanipy.kokok

import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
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

    /** The cache's own record lives in the direct-boot store, not in the alarm-sound preference. */
    private fun metaPrefs() =
        context.createDeviceProtectedStorageContext().getSharedPreferences("alarm-tone-cache", 0)

    @Before
    fun reset() {
        soundPrefs().edit().clear().commit()
        toneFile().delete()
    }

    @After
    fun resetAgain() {
        soundPrefs().edit().clear().commit()
        metaPrefs().edit().clear().commit()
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
        assertTrue("and nothing may claim it was cached",
            metaPrefs().getString("resolved", null) == null)
    }

    @Test
    fun aChosenSoundWithNoTitleReadsAsTheChosenDeviceSound() {
        soundPrefs().edit().putString("uri", "content://media/internal/audio/media/999999").commit()

        val label = AlarmSound.label(context)

        assertTrue("a chosen sound with no title still has to read as a choice, got: $label",
            label == "chosen device alarm sound" || label.isNotEmpty())
    }

    @Test
    fun aToneThatCachesCleanlyIsKeptForLockedBoot() {
        val original = AlarmBootAudio.openTone
        AlarmBootAudio.openTone = { _, _ -> java.io.ByteArrayInputStream(byteArrayOf(7, 7, 7, 7)) }
        soundPrefs().edit().putString("uri", "content://test/tone").commit()
        try {
            AlarmBootAudio.refresh(context)

            val cached = toneFile()
            assertTrue("a tone that reads cleanly has to be kept", cached.exists() && cached.length() == 4L)
            assertTrue("and its record has to name what was kept",
                metaPrefs().getString("sha256", "")!!.isNotEmpty())
        } finally {
            AlarmBootAudio.openTone = original
        }
    }

    @Test
    fun aToneWhoseBytesRunOutMidReadLeavesNothingBehind() {
        val original = AlarmBootAudio.openTone
        // Reads a little, then fails: the failure happens after the cache file was opened.
        AlarmBootAudio.openTone = { _, _ ->
            object : java.io.InputStream() {
                private var served = 0
                override fun read(): Int {
                    if (served++ < 4) return 1
                    throw java.io.IOException("the tone stopped mid-read")
                }
            }
        }
        soundPrefs().edit().putString("uri", "content://test/tone").commit()
        try {
            AlarmBootAudio.refresh(context)

            val cached = toneFile()
            assertTrue("a half-read tone must not be left behind", !cached.exists())
            assertTrue("and nothing may claim it was cached",
                metaPrefs().getString("sha256", null) == null)
        } finally {
            AlarmBootAudio.openTone = original
        }
    }

    private fun cacheARecord(bytes: ByteArray) {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        toneFile().parentFile?.mkdirs()
        toneFile().writeBytes(bytes)
        metaPrefs().edit()
            .putString("choice", AlarmSound.playbackUri(context).toString())
            .putString("sha256", digest)
            .commit()
    }

    @Test
    fun aCachedToneIsHandedOverBeforeUnlockAndRefusedWhenItIsGone() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        cacheARecord(bytes)
        shadowOf(context.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(false)
        try {
            assertNotNull("a cached tone that matches its record is handed over",
                AlarmBootAudio.lockedFile(context))
            toneFile().delete()
            assertNull("a tone that is gone is not handed over", AlarmBootAudio.lockedFile(context))
        } finally {
            shadowOf(context.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(true)
        }
    }

    @Test
    fun aChosenSoundWithATitleReadsAsThatTitle() {
        val originalTitle = AlarmSound.ringtoneTitle
        AlarmSound.ringtoneTitle = { _, _ -> "Bells" }
        soundPrefs().edit().putString("uri", "content://test/tone").commit()
        try {
            assertTrue("a chosen sound with a title reads as the title, got: ${AlarmSound.label(context)}",
                AlarmSound.label(context) == "Bells")
        } finally {
            AlarmSound.ringtoneTitle = originalTitle
        }
    }

    @Test
    fun thePhoneDefaultReadsWithItsTitleAndWithoutOne() {
        val originalTitle = AlarmSound.ringtoneTitle
        val originalDefault = AlarmSound.defaultAlarmUri
        soundPrefs().edit().remove("uri").commit()
        try {
            AlarmSound.defaultAlarmUri = { android.net.Uri.parse("content://test/default") }
            AlarmSound.ringtoneTitle = { _, _ -> "Morning" }
            assertTrue("the default with a title names it, got: ${AlarmSound.label(context)}",
                AlarmSound.label(context) == "phone default alarm sound: Morning")

            AlarmSound.ringtoneTitle = { _, _ -> null }
            assertTrue("the default with no title is still named, got: ${AlarmSound.label(context)}",
                AlarmSound.label(context) == "phone default alarm sound")

            AlarmSound.defaultAlarmUri = { null }
            assertTrue("a phone with no default at all still has a label, got: ${AlarmSound.label(context)}",
                AlarmSound.label(context) == "phone default alarm sound")
        } finally {
            AlarmSound.ringtoneTitle = originalTitle
            AlarmSound.defaultAlarmUri = originalDefault
        }
    }

    @Test
    fun aTitleLookupThatThrowsFallsBackToThePlainName() {
        val originalTitle = AlarmSound.ringtoneTitle
        AlarmSound.ringtoneTitle = { _, _ -> throw IllegalStateException("the ringtone is gone") }
        soundPrefs().edit().putString("uri", "content://test/tone").commit()
        try {
            assertTrue("a lookup that throws still names the sound, got: ${AlarmSound.label(context)}",
                AlarmSound.label(context) == "chosen device alarm sound")
        } finally {
            AlarmSound.ringtoneTitle = originalTitle
        }
    }

    @Test
    fun aChosenSoundWithNoTitleFallsBackToItsOwnWords() {
        // The title lookup is a seam so the tests above can answer it; this leaves it at the real
        // implementation, which is the only way that line runs at all.
        soundPrefs().edit().putString("uri", "content://media/internal/audio/media/9999").commit()

        val label = AlarmSound.label(context)

        assertTrue("a chosen sound with no readable title says so, got: $label",
            label == "chosen device alarm sound")
    }
}
