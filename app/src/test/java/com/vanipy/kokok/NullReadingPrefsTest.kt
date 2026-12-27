package com.vanipy.kokok

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A preferences file that answers null for a key it does not hold. Android's own implementation
 * returns the caller's default instead, so this is the shape of the answer an older or unusual
 * implementation gives, and the stores' `?: ""` and `?: "{}"` arms are there for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NullReadingPrefsTest {

    private val context get() = RuntimeEnvironment.getApplication()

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

    private fun contextReadingNull(name: String): Context =
        object : ContextWrapper(context) {
            private val nulls by lazy { NullPrefs(context.getSharedPreferences(name, Context.MODE_PRIVATE)) }
            override fun getSharedPreferences(file: String, mode: Int): SharedPreferences =
                if (file == name) nulls else context.getSharedPreferences(file, mode)
        }

    @Test
    fun aFeedThatWasNeverStoredReadsAsEmptyText() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        val c = contextReadingNull("feed")

        with(FeedStore) {
            assertEquals("a feed address that is not there is empty", "", c.feedUrl)
            assertEquals("and so is the keyset", "", c.verifyKeyset)
            assertEquals("and the last status", "", c.lastSyncStatus)
            assertEquals("and the etag", "", c.feedEtag)
            assertEquals("and the last modified", "", c.feedLastModified)
        }
    }

    @Test
    fun remindersThatWereNeverStoredReadAsNone() {
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        val c = contextReadingNull("reminders")

        assertTrue("no stored defs is no defs", ReminderStore.defs(c).isEmpty())
        assertTrue("no stored state is an empty state", ReminderStore.state(c, "r1").doneDates.isEmpty())

        ReminderStore.saveState(c, "r1", ReminderModel.State())
        assertTrue("and a state can be written over nothing", ReminderStore.state(c, "r1").doneDates.isEmpty())
    }
}
