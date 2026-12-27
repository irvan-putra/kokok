package com.vanipy.kokok

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A definition the store once accepted has to stay readable enough not to take the list down with
 * it: one unreadable entry is dropped and the rest are still there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderStoreDefsTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun anUnreadableDefIsDroppedAndTheOthersSurvive() {
        val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
        prefs.edit().putString(
            "defs",
            "{\"good\":{\"id\":\"good\",\"label\":\"ok\",\"time\":\"07:00\"},\"bad\":\"not an object\"}"
        ).commit()
        try {
            val defs = ReminderStore.defs(context)
            assertTrue("the readable definition is kept", defs.containsKey("good"))
            assertFalse("the unreadable one is dropped", defs.containsKey("bad"))
        } finally {
            prefs.edit().remove("defs").commit()
        }
    }

    @Test
    fun aStateWithNoDoneArrayReadsAsNoCompletions() {
        // A state written before anything was done carries no "done" key at all. Reading it has to
        // answer with an empty list rather than take the whole reminder list down.
        val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
        prefs.edit().putString("states", "{\"r1\":{}}").commit()
        try {
            val state = ReminderStore.state(context, "r1")
            assertTrue("no done dates were stored, got: ${state.doneDates}", state.doneDates.isEmpty())
            assertTrue("and no counts either", state.counts.isEmpty())
        } finally {
            prefs.edit().remove("states").commit()
        }
    }
}
