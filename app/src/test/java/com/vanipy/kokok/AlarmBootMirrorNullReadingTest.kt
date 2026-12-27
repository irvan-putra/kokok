package com.vanipy.kokok

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.UserManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The boot mirror reads a preference whose Kotlin type is nullable, because the platform types it
 * that way. Android answers with the default when a key is absent, but the type is what the code
 * has to survive, so this drives the other answer: a preferences object that hands back null for
 * the alarms key, which is what a platform type allows and what the fallback exists for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmBootMirrorNullReadingTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = context.getSystemService(UserManager::class.java)

    @After
    fun unlocked() {
        shadowOf(userManager).setUserUnlocked(true)
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** A preferences object that answers null for every string, as a platform type is allowed to. */
    private class NullStringPrefs(private val pending: Boolean) : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? = null
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key == "pending") pending else defValue
        override fun contains(key: String?): Boolean = false
        override fun edit(): SharedPreferences.Editor = Editor(values)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private class Editor(private val values: MutableMap<String, Any?>) : SharedPreferences.Editor {
            private val staged = mutableMapOf<String, Any?>()
            override fun putString(key: String?, value: String?): SharedPreferences.Editor =
                apply { staged[key!!] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { staged[key!!] = values }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { staged[key!!] = value }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { staged[key!!] = value }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { staged[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
                apply { staged[key!!] = value }
            override fun remove(key: String?): SharedPreferences.Editor = apply { staged.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { values.clear(); staged.clear() }
            override fun commit(): Boolean { values.putAll(staged); staged.clear(); return true }
            override fun apply() { commit() }
        }
    }

    private class BootContext(base: Context, private val boot: SharedPreferences) : ContextWrapper(base) {
        override fun createDeviceProtectedStorageContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            if (name == "alarm-boot-mirror") boot else super.getSharedPreferences(name, mode)
    }

    @Test
    fun aLockedPhoneWithNoStoredAlarmsReadsAsTheEmptyFeed() {
        shadowOf(userManager).setUserUnlocked(false)
        val wrapped = BootContext(context, NullStringPrefs(pending = false))

        val raw = AlarmBootMirror.alarms(wrapped)

        assertEquals("a null reading on a locked phone is the empty feed, not a crash", "{}", raw)
    }

    @Test
    fun anUnlockedPhoneWithANullMirrorFallsBackToTheEmptyFeed() {
        shadowOf(userManager).setUserUnlocked(true)
        val wrapped = BootContext(context, NullStringPrefs(pending = true))

        val raw = AlarmBootMirror.alarms(wrapped)

        assertEquals("a null mirror reading on an unlocked phone is the empty feed", "{}", raw)
        assertEquals("and the app's own copy is written from it", "{}",
            context.getSharedPreferences("feed", Context.MODE_PRIVATE).getString("alarms", null))
    }
}
