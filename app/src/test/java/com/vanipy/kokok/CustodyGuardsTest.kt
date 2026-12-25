package com.vanipy.kokok

import android.content.Context
import android.net.Uri
import android.os.UserManager
import org.junit.After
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
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Custody of the two private files: the cached alarm tone and the sleep records. What they do while
 * the phone is locked, when the file on disk is not what its record says, and when the tone is too
 * large to keep.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustodyGuardsTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit().clear().commit()
        context.createDeviceProtectedStorageContext().getSharedPreferences("alarm-tone-cache", 0)
            .edit().clear().commit()
        File(context.createDeviceProtectedStorageContext().filesDir, "alarm-tone.bin").delete()
        SleepStore.file(context).delete()
    }

    @After
    fun stop() {
        userManager.setUserUnlocked(true)
    }

    @Test
    fun refreshingWhileLockedDoesNothing() {
        userManager.setUserUnlocked(false)
        AlarmBootAudio.refresh(context)
        assertNull(AlarmBootAudio.lockedFile(context))
    }

    @Test
    fun aToneThatIsNotAContentUriIsNotCached() {
        // the default alarm uri on a machine with no ringtone provider resolves to null
        AlarmSound.useDefault(context)
        AlarmBootAudio.refresh(context)
        userManager.setUserUnlocked(false)
        assertNull(AlarmBootAudio.lockedFile(context))
    }

    @Test
    fun aToneWithNothingBehindItLeavesNothingPlayable() {
        val uri = Uri.parse("content://synthetic/alarm/missing")
        AlarmSound.save(context, uri)
        // no input stream is registered for it, so opening it fails inside refresh
        AlarmBootAudio.refresh(context)
        userManager.setUserUnlocked(false)
        assertNull(AlarmBootAudio.lockedFile(context))
    }

    @Test
    fun aCachedToneWhoseFileIsEmptyOrTooLargeIsRefused() {
        val uri = Uri.parse("content://synthetic/alarm/one")
        AlarmSound.save(context, uri)
        shadowOf(context.contentResolver).registerInputStream(uri,
            ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)))
        AlarmBootAudio.refresh(context)
        userManager.setUserUnlocked(false)
        assertTrue(AlarmBootAudio.lockedFile(context) != null)

        // the file no longer holds what the record says it holds
        File(context.createDeviceProtectedStorageContext().filesDir, "alarm-tone.bin").writeBytes(ByteArray(0))
        assertNull(AlarmBootAudio.lockedFile(context))
    }

    @Test
    fun aToneBiggerThanTheLimitIsRefusedRatherThanKept() {
        val uri = Uri.parse("content://synthetic/alarm/huge")
        AlarmSound.save(context, uri)
        shadowOf(context.contentResolver).registerInputStream(uri,
            object : java.io.InputStream() {
                private var produced = 0
                override fun read(): Int {
                    if (produced >= 33 * 1024 * 1024) return -1
                    produced++
                    return 0
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (produced >= 33 * 1024 * 1024) return -1
                    val n = minOf(len, 33 * 1024 * 1024 - produced)
                    produced += n
                    return n
                }
            })
        AlarmBootAudio.refresh(context)
        userManager.setUserUnlocked(false)
        assertNull(AlarmBootAudio.lockedFile(context))
    }

    @Test
    fun sleepRecordsArePrivateToTheUnlockedPhone() {
        SleepStore.setEnabled(context, true)
        assertTrue(SleepStore.status(context).isNotEmpty())
        userManager.setUserUnlocked(false)
        assertTrue(SleepStore.status(context).contains("Unlock phone"))
        assertTrue(SleepStore.summary(context).contains("Unlock phone"))
        assertFalse(SleepStore.enabled(context))
        userManager.setUserUnlocked(true)
        assertTrue(SleepStore.enabled(context))
    }

    @Test
    fun aDamagedSleepFileIsReportedAndStillUsable() {
        SleepStore.setEnabled(context, true)
        SleepStore.file(context).writeText("not json")
        assertTrue(SleepStore.status(context).contains("could not be read"))
        // a write after the damaged read leaves a readable file again
        SleepStore.setEnabled(context, false)
        assertTrue(SleepStore.status(context).isNotEmpty())
    }
}
