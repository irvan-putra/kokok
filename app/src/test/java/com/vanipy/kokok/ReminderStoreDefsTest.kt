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
}
