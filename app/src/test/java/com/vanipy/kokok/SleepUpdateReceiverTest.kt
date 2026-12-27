package com.vanipy.kokok

import android.Manifest
import android.content.Context
import android.content.Intent
import org.junit.After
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
 * The sleep-update receiver, split at the provider's boundary. Google defines the extras and the
 * event types, so what the broadcast carries is read through two seams; the loop that stores what
 * it read, and the refusal to invent an estimate when reading fails, are this app's and are driven
 * here with the provider's part replaced.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepUpdateReceiverTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalSegments = SleepUpdateReceiver.segments
    private val originalClassifications = SleepUpdateReceiver.classifications

    @Before
    fun onAndPermitted() {
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        SleepStore.clear(context)
        SleepStore.setEnabled(context, true)
    }

    @After
    fun restore() {
        SleepUpdateReceiver.segments = originalSegments
        SleepUpdateReceiver.classifications = originalClassifications
        SleepStore.setEnabled(context, false)
        SleepStore.clear(context)
    }

    private fun update() = Intent(SleepUpdateReceiver.ACTION)

    @Test
    fun aProviderUpdateIsStoredAsSegmentsAndAClassification() {
        val now = System.currentTimeMillis()
        SleepUpdateReceiver.segments = { listOf(Triple(now - 600_000, now - 300_000, 0)) }
        SleepUpdateReceiver.classifications = { listOf((now - 300_000) to 62) }

        SleepUpdateReceiver().onReceive(context, update())

        val summary = SleepStore.summary(context)
        assertTrue("the segment has to be stored, got: $summary", summary.contains("62/100"))
        assertFalse("and no failure is recorded", summary.contains("could not be read"))
    }

    @Test
    fun anUpdateForAnotherActionIsIgnored() {
        var asked = false
        SleepUpdateReceiver.segments = { asked = true; emptyList() }
        SleepUpdateReceiver().onReceive(context, Intent("com.example.NOT_A_SLEEP_UPDATE"))
        assertFalse("nothing is read for a different action", asked)
    }

    @Test
    fun anUpdateThatCannotBeReadInventsNothing() {
        SleepUpdateReceiver.segments = { throw IllegalStateException("unreadable") }
        SleepUpdateReceiver().onReceive(context, update())
        assertTrue(
            "the screen has to say the update could not be read, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Sleep update could not be read"),
        )
        assertFalse(
            "and no estimate is invented",
            SleepStore.summary(context).contains("Last likelihood estimate"),
        )
    }
}
