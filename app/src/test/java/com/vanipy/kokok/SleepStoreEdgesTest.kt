package com.vanipy.kokok

import android.content.Context
import android.os.UserManager
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The guards around the sleep record: which writes are refused, which readings are dropped, and
 * what the summary says about a provider answer nobody expected. None of it invents an estimate;
 * each case is the store saying no and the screen staying honest about it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepStoreEdgesTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        SleepStore.file(context).delete()
    }

    @After
    fun stop() {
        userManager.setUserUnlocked(true)
    }

    @Test
    fun aDirectBootContextCannotHoldSleepRecords() {
        val deviceProtected: Context = context.createDeviceProtectedStorageContext()
        try {
            SleepStore.file(deviceProtected)
            fail("sleep records belong to the credential-protected store, not the direct-boot one")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("credential-protected"))
        }
    }

    @Test
    fun aReadingOutsideTheGuardIsDropped() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.classification(context, -1, 50)
        SleepStore.classification(context, now + 120_000, 50)
        SleepStore.classification(context, now, 101)
        SleepStore.classification(context, now, -1)
        assertFalse(
            "a refused reading leaves no estimate on the summary",
            SleepStore.summary(context).contains("Last likelihood estimate"),
        )
    }

    @Test
    fun anOlderReadingDoesNotOverwriteANewerOne() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.classification(context, now, 80)
        SleepStore.classification(context, now - 1_000, 20)
        assertTrue(SleepStore.summary(context).contains("80/100"))
    }

    @Test
    fun anUnusualProviderStatusIsShownAsUnavailable() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.segment(context, now - 3_600_000, now - 1_800_000, 2)
        SleepStore.segment(context, now - 1_800_000, now - 900_000, 5)
        val summary = SleepStore.summary(context)
        assertTrue(summary.contains("Sleep not detected"))
        assertTrue(summary.contains("Unavailable estimate (provider status 5)"))
    }

    @Test
    fun aLockedPhoneKeepsTheStatusItHasRatherThanTakingANewOne() {
        SleepStore.setEnabled(context, true)
        val before = SleepStore.status(context)
        userManager.setUserUnlocked(false)
        try {
            SleepStore.status(context, "a message that must not land")
        } finally {
            userManager.setUserUnlocked(true)
        }
        assertTrue("a locked phone keeps its status", SleepStore.status(context) == before)
    }

    @Test
    fun aSegmentThatSharesItsStartButNotItsEndIsKept() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.segment(context, now - 3_600_000, now - 1_800_000, 0)
        // Same start, a different end: a different window, so the first row is not replaced.
        SleepStore.segment(context, now - 3_600_000, now - 900_000, 0)
        val summary = SleepStore.summary(context)
        val first = summary.indexOf("Estimated:")
        assertTrue("both windows have to be stored, got: $summary",
            first >= 0 && summary.indexOf("Estimated:", first + 1) >= 0)
    }

    @Test
    fun theSameSegmentTwiceIsStoredOnce() {
        SleepStore.setEnabled(context, true)
        val now = System.currentTimeMillis()
        SleepStore.segment(context, now - 3_600_000, now - 1_800_000, 0)
        SleepStore.segment(context, now - 3_600_000, now - 1_800_000, 0)
        val summary = SleepStore.summary(context)
        val first = summary.indexOf("Estimated:")
        assertTrue("the same window has to appear once, got: $summary",
            first >= 0 && summary.indexOf("Estimated:", first + 1) < 0)
    }

    @Test
    fun aWriteWhileThePhoneIsLockedIsRefused() {
        // The record is credential-protected, so the editor checks the lock rather than writing
        // into a file the app could not read back.
        userManager.setUserUnlocked(false)
        try {
            SleepStore.setEnabled(context, true)
            fail("a write while locked has to be refused")
        } catch (expected: IllegalStateException) {
            assertTrue("and the switch is left alone", !SleepStore.enabled(context))
        } finally {
            userManager.setUserUnlocked(true)
        }
    }
}
