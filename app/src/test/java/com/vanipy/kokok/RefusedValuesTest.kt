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
 * The values the stores refuse and the ones they must still show: a sleep segment with a negative
 * start, an end before its start, an end in the future or a status the provider has not defined; a
 * likelihood estimate outside 0 to 100; and a pairing configuration larger than the app accepts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefusedValuesTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        SleepStore.clear(context)
        SleepStore.setEnabled(context, true)
    }

    private fun summaryAfter(block: () -> Unit): String {
        block()
        return SleepStore.summary(context)
    }

    @Test
    fun aSegmentThatCannotBeTrueIsNotStored() {
        val now = System.currentTimeMillis()
        val text = summaryAfter {
            SleepStore.segment(context, -1L, now, 0)
            SleepStore.segment(context, now, now - 60_000L, 0)
            SleepStore.segment(context, now, now + 3_600_000L, 0)
        }
        assertTrue("none of those can be a segment, got: $text",
            text.contains("No sleep segment received"))
    }

    @Test
    fun aLikelihoodEstimateOutsideZeroToOneHundredIsNotStored() {
        val text = summaryAfter {
            SleepStore.classification(context, System.currentTimeMillis(), 101)
            SleepStore.classification(context, System.currentTimeMillis(), -1)
            SleepStore.classification(context, -5L, 50)
            SleepStore.classification(context, System.currentTimeMillis() + 3_600_000L, 50)
        }
        assertFalse("none of those is a likelihood, got: $text", text.contains("Last likelihood estimate"))
    }

    @Test
    fun aSegmentWithAStatusTheProviderHasNotDefinedStaysVisible() {
        val now = System.currentTimeMillis()
        SleepStore.segment(context, now - 600_000L, now - 300_000L, 0)
        SleepStore.segment(context, now - 300_000L, now, 7)

        val text = SleepStore.summary(context)

        assertTrue("the defined status reads as an estimate, got: $text", text.contains("Estimated:"))
        assertTrue("and an unknown one is shown with its number rather than dropped, got: $text",
            text.contains("Unavailable estimate (provider status 7)"))
    }

    @Test
    fun aPairingConfigurationTooLargeToBeOneIsRefused() {
        val huge = "x".repeat(65_537)
        try {
            PairingConfig.parse(huge)
            org.junit.Assert.fail("a configuration that large has to be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue("the refusal says what it is, got: ${e.message}",
                e.message!!.contains("too large"))
        }
    }

    @Test
    fun theSyncJobsOwnExecutorRunsTheWorkItIsGiven() {
        val ran = java.util.concurrent.CountDownLatch(1)
        SyncJobService.work.execute { ran.countDown() }
        assertTrue("the job's own executor has to run its work", ran.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }
}
