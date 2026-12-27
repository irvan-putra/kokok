package com.vanipy.kokok

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.TimeZone

/**
 * Arms left over from the older stores and the models: a boot mirror that reads a preferences file
 * answering null, a night whose loud minutes have a gap in them, the provider saying it detected no
 * sleep, an alarm history asked about nothing, and a check-in whose completions for the day are
 * already used up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OlderStoresAndModelsTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences("alarm-boot-mirror", 0).edit().clear().commit()
        SleepStore.clear(context)
        SleepStore.setEnabled(context, true)
    }

    /** Delegates everything, except that a missing key reads as null rather than the default. */
    private class NullPrefs(private val real: SharedPreferences) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = real.all
        override fun getString(key: String, defValue: String?): String? =
            if (real.contains(key)) real.getString(key, defValue) else null
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            if (real.contains(key)) real.getStringSet(key, defValues) else null
        override fun getInt(key: String, defValue: Int): Int = real.getInt(key, defValue)
        override fun getLong(key: String, defValue: Long): Long = real.getLong(key, defValue)
        override fun getFloat(key: String, defValue: Float): Float = real.getFloat(key, defValue)
        override fun getBoolean(key: String, defValue: Boolean): Boolean = real.getBoolean(key, defValue)
        override fun contains(key: String): Boolean = real.contains(key)
        override fun edit(): SharedPreferences.Editor = real.edit()
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) =
            real.registerOnSharedPreferenceChangeListener(l)
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) =
            real.unregisterOnSharedPreferenceChangeListener(l)
    }

    private fun contextReadingNull(vararg names: String): Context {
        fun wrap(base: Context): Context = object : ContextWrapper(base) {
            private val nulls by lazy { names.associateWith { NullPrefs(base.getSharedPreferences(it, Context.MODE_PRIVATE)) } }
            override fun getSharedPreferences(file: String, mode: Int): SharedPreferences =
                nulls[file] ?: base.getSharedPreferences(file, mode)
            override fun createDeviceProtectedStorageContext(): Context = wrap(base.createDeviceProtectedStorageContext())
        }
        return wrap(context)
    }

    @Test
    fun aBootMirrorReadingNullSaysThereAreNoAlarmsAndNoSound() {
        val c = contextReadingNull("feed", "alarm-boot-mirror")

        assertEquals("no stored alarms reads as none", "{}", AlarmBootMirror.alarms(c))
        assertNull("and no stored sound reads as none chosen", AlarmBootMirror.sound(c))
    }

    @Test
    fun loudMinutesWithAGapBetweenThemAreTwoPeriods() {
        val minutes = listOf(
            NightNoiseModel.Minute(29_000_000L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_001L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_002L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_003L, 60.0, 70.0),
            NightNoiseModel.Minute(29_000_004L, 20.0, 25.0),
            NightNoiseModel.Minute(29_000_009L, 60.0, 70.0),
        )

        val stats = NightNoiseModel.summarize(minutes)

        assertEquals("the two loud minutes are apart, so two periods", 2, stats.louderPeriods)
        assertEquals("and both count", 2, stats.louderMinutes)
    }

    @Test
    fun aProviderThatDetectedNoSleepIsShownAsThatAndNotAsZeroSleep() {
        val now = System.currentTimeMillis()
        SleepStore.segment(context, now - 600_000L, now, 2)

        val text = SleepStore.summary(context)

        assertTrue("a status of two reads as not detected, got: $text",
            text.contains("Sleep not detected or insufficient confidence"))
        assertTrue("and it says that is not evidence of no sleep", text.contains("not evidence of no sleep"))
    }

    @Test
    public fun anAlarmHistoryAskedAboutNothingKeepsNothing() {
        val plan = AlarmHistory.plan(null)
        assertTrue("no stored alarms means nothing to clear", plan.cleared.isEmpty())
        assertTrue("and nothing to keep", plan.kept.isEmpty())
    }

    @Test
    fun aCheckInWhoseCompletionsAreUsedUpIsNotAvailableAgainToday() {
        val tz = TimeZone.getDefault()
        val now = System.currentTimeMillis()
        val today = ReminderModel.dateString(now, tz)
        val def = ReminderModel.Reminder("c1", "water", 9, 0, emptySet(), 5, false,
            ReminderModel.KIND_CHECKIN, 0, "", "", 2, 30, listOf("desk", "kitchen"))
        val state = ReminderModel.State()
        state.counts[today] = 2

        val next = ReminderModel.nextAvailableMillis(def, state, now, tz)

        assertTrue("with both completions used the next one is tomorrow, got: $next", next > now)
        assertEquals("and it is the end of today, not a time inside it",
            ReminderModel.endOfDay(now, tz), next)
    }
}
