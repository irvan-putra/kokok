package com.vanipy.kokok

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Two stores written by an older build: a reminder state that carries a done date but no counts and
 * no last completion, and a night whose loud minutes fall into two separate runs rather than one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreWrittenByOlderBuildTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun aStateWithADoneDateButNoCountsOrLastReadsBack() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit()
            .putString("states", """{"r1":{"done":["2026-01-05","2026-01-06"],"awaiting":"","snoozeUntil":0}}""")
            .commit()

        val state = ReminderStore.state(context, "r1")

        assertTrue("the done dates have to survive, got: ${state.doneDates}", state.doneDates.contains("2026-01-05"))
        assertTrue("and the second one too", state.doneDates.contains("2026-01-06"))
        assertEquals("a date with no count is one completion", 1, state.countOn("2026-01-05"))
        assertTrue("and no cooldown was recorded", state.lastMillis.isEmpty())
        assertTrue("and no counts were recorded", state.counts.isEmpty())
    }

    @Test
    fun twoSeparatedLoudRunsAreTwoPeriods() {
        // quiet, quiet, quiet, loud, loud, quiet, loud: a run of two and a run of one.
        val minutes = listOf(
            // epoch minutes, the unit the aggregator produces: consecutive minutes differ by one
            NightNoiseModel.Minute(29_000_000L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_001L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_002L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_003L, 60.0, 70.0),
            NightNoiseModel.Minute(29_000_004L, 60.0, 70.0),
            NightNoiseModel.Minute(29_000_005L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_006L, 60.0, 70.0),
        )

        val stats = NightNoiseModel.summarize(minutes)

        assertEquals("both loud minutes count, got: ${stats.louderMinutes}", 3, stats.louderMinutes)
        assertEquals("and they are two separate periods, got: ${stats.louderPeriods}", 2, stats.louderPeriods)
    }
}
