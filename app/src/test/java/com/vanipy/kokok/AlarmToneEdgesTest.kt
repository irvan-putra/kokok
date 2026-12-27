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
    fun aChosenSoundKeepsTheNameTheProviderGaveIt() {
        val uri = android.net.Uri.parse("content://tones/bells")
        val cursor = org.robolectric.fakes.RoboCursor()
        cursor.setColumnNames(listOf(android.provider.OpenableColumns.DISPLAY_NAME))
        cursor.setResults(arrayOf(arrayOf<Any>("Bells at the door.mp3")))
        shadowOf(context.contentResolver).setCursor(uri, cursor)

        AlarmSound.save(context, uri)

        assertTrue("the chosen tone is named by the provider, got: ${AlarmSound.label(context)}",
            AlarmSound.label(context) == "Bells at the door.mp3")
    }

    @Test
    fun aNameThatCannotBeReadIsClosedAndLeavesTheChoiceNamed() {
        // The row is there and reading it fails, which is the path where the cursor has to be
        // closed on the way out.
        val uri = android.net.Uri.parse("content://tones/broken")
        val cursor = object : org.robolectric.fakes.RoboCursor() {
            override fun getString(columnIndex: Int): String = throw IllegalStateException("the row is gone")
        }
        cursor.setColumnNames(listOf(android.provider.OpenableColumns.DISPLAY_NAME))
        cursor.setResults(arrayOf(arrayOf<Any>("Bells")))
        shadowOf(context.contentResolver).setCursor(uri, cursor)

        AlarmSound.save(context, uri)

        assertTrue("a name that cannot be read still names the choice, got: ${AlarmSound.label(context)}",
            AlarmSound.label(context) == "chosen device alarm sound")
    }

    @Test
    fun anEmptyNameAnswerStillLeavesTheChoiceNamed() {
        // A provider that answers with no rows: the query works, there is simply no name to read.
        val uri = android.net.Uri.parse("content://tones/silent")
        val cursor = org.robolectric.fakes.RoboCursor()
        cursor.setColumnNames(listOf(android.provider.OpenableColumns.DISPLAY_NAME))
        shadowOf(context.contentResolver).setCursor(uri, cursor)

        AlarmSound.save(context, uri)

        assertTrue("no name in the answer still names the choice, got: ${AlarmSound.label(context)}",
            AlarmSound.label(context) == "chosen device alarm sound")
    }

    @Test
    fun aProviderThatRefusesTheNameStillLeavesTheChoiceNamed() {
        // A provider that throws on the name query is what a revoked permission looks like.
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("refusing",
            object : android.content.ContentProvider() {
                override fun onCreate() = true
                override fun query(uri: android.net.Uri, projection: Array<out String>?,
                    selection: String?, selectionArgs: Array<out String>?, sortOrder: String?):
                    android.database.Cursor? = throw SecurityException("no such provider")
                override fun getType(uri: android.net.Uri): String? = null
                override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
                override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?) = 0
                override fun update(uri: android.net.Uri, values: android.content.ContentValues?,
                    selection: String?, selectionArgs: Array<out String>?) = 0
            })
        val uri = android.net.Uri.parse("content://refusing/tone")

        AlarmSound.save(context, uri)

        assertTrue("a refused name still names the choice, got: ${AlarmSound.label(context)}",
            AlarmSound.label(context) == "chosen device alarm sound")
    }

    @Test
    fun aChoiceSavedBeforeNamesWereStoredStillReadsAsAChoice() {
        // No migration: the uri is there, the name is not, and the label says something sensible.
        soundPrefs().edit().putString("uri", "content://media/internal/audio/media/9999").commit()

        assertTrue("an older choice still reads as a choice, got: ${AlarmSound.label(context)}",
            AlarmSound.label(context) == "chosen device alarm sound")
    }
}
