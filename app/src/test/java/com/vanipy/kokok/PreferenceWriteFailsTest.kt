package com.vanipy.kokok

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.net.Uri
import android.os.UserManager
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A preference write that does not stick. A phone with no space left reports exactly this: commit
 * returns false and nothing is stored. Every place that writes a record the alarm depends on
 * refuses rather than carry on as if it had been kept, and each of those refusals is driven here by
 * handing the code a preferences file whose commit fails, which is the one thing a device cannot be
 * asked for on demand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreferenceWriteFailsTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        userManager.setUserUnlocked(true)
        for (name in listOf("feed", "alarm_sound")) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences("alarm-boot-mirror", 0).edit().clear().commit()
    }

    @After
    fun restore() {
        userManager.setUserUnlocked(true)
    }

    /** An editor whose commit reports failure on the calls the test names, and stores nothing then. */
    private class FailingEditor(
        private val real: SharedPreferences.Editor,
        private val commitFails: () -> Boolean,
    ) : SharedPreferences.Editor {
        override fun putString(key: String, value: String?) = apply { real.putString(key, value) }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { real.putStringSet(key, values) }
        override fun putInt(key: String, value: Int) = apply { real.putInt(key, value) }
        override fun putLong(key: String, value: Long) = apply { real.putLong(key, value) }
        override fun putFloat(key: String, value: Float) = apply { real.putFloat(key, value) }
        override fun putBoolean(key: String, value: Boolean) = apply { real.putBoolean(key, value) }
        override fun remove(key: String) = apply { real.remove(key) }
        override fun clear() = apply { real.clear() }
        override fun commit(): Boolean = if (commitFails()) false else real.commit()
        override fun apply() { real.apply() }
    }

    /** One preferences file, delegating everything except the commit the test wants to fail. */
    private class FailingPrefs(
        private val real: SharedPreferences,
        private val failOn: Int,
    ) : SharedPreferences {
        private var commits = 0
        override fun getAll(): MutableMap<String, *> = real.all
        override fun getString(key: String, defValue: String?): String? = real.getString(key, defValue)
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            real.getStringSet(key, defValues)
        override fun getInt(key: String, defValue: Int): Int = real.getInt(key, defValue)
        override fun getLong(key: String, defValue: Long): Long = real.getLong(key, defValue)
        override fun getFloat(key: String, defValue: Float): Float = real.getFloat(key, defValue)
        override fun getBoolean(key: String, defValue: Boolean): Boolean = real.getBoolean(key, defValue)
        override fun contains(key: String): Boolean = real.contains(key)
        override fun edit(): SharedPreferences.Editor =
            FailingEditor(real.edit()) { ++commits == failOn }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) =
            real.registerOnSharedPreferenceChangeListener(l)
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) =
            real.unregisterOnSharedPreferenceChangeListener(l)
    }

    /** The real application, except that one preferences file fails the named commit, in both storages. */
    private fun contextWithFailing(base: Context, name: String, failOn: Int): Context =
        object : ContextWrapper(base) {
            private val failing by lazy { FailingPrefs(base.getSharedPreferences(name, Context.MODE_PRIVATE), failOn) }
            override fun getSharedPreferences(file: String, mode: Int): SharedPreferences =
                if (file == name) failing else base.getSharedPreferences(file, mode)
            override fun createDeviceProtectedStorageContext(): Context =
                contextWithFailing(base.createDeviceProtectedStorageContext(), name, failOn)
        }

    private fun refused(what: String, expected: Class<out Throwable>, block: () -> Unit) {
        try {
            block()
            org.junit.Assert.fail("$what has to be refused, it was reported as done")
        } catch (e: Throwable) {
            assertTrue("$what has to refuse with ${expected.simpleName}, got ${e::class.java.simpleName}: ${e.message}",
                expected.isInstance(e))
        }
    }

    @Test
    fun aChosenSoundThatCannotBeSavedIsRefused() {
        refused("a sound that could not be saved", IllegalArgumentException::class.java) {
            AlarmSound.save(contextWithFailing(context, "alarm_sound", 1),
                Uri.parse("content://media/internal/audio/media/42"))
        }
    }

    @Test
    fun anAlarmRecordThatCannotBeCopiedToTheCredentialStoreIsRefused() {
        context.createDeviceProtectedStorageContext().getSharedPreferences("alarm-boot-mirror", 0).edit()
            .putString("alarms", """{"a":{"label":"wake"}}""").putBoolean("pending", true).commit()

        refused("a record that could not be written back", IllegalStateException::class.java) {
            AlarmBootMirror.alarms(contextWithFailing(context, "feed", 1))
        }
    }

    @Test
    fun aPendingFlagThatCannotBeClearedIsRefused() {
        context.createDeviceProtectedStorageContext().getSharedPreferences("alarm-boot-mirror", 0).edit()
            .putString("alarms", """{"a":{"label":"wake"}}""").putBoolean("pending", true).commit()

        refused("a pending flag that could not be cleared", IllegalStateException::class.java) {
            AlarmBootMirror.alarms(contextWithFailing(context, "alarm-boot-mirror", 1))
        }
    }

    @Test
    fun anAlarmMirrorThatCannotBeRefreshedIsRefused() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit()
            .putString("alarms", """{"a":{"label":"wake"}}""").commit()

        refused("a mirror that could not be refreshed", IllegalStateException::class.java) {
            AlarmBootMirror.alarms(contextWithFailing(context, "alarm-boot-mirror", 1))
        }
    }

    @Test
    fun aSavedRecordThatCannotBeStoredIsRefused() {
        refused("a saved record that could not be stored", IllegalStateException::class.java) {
            AlarmBootMirror.saveAlarms(contextWithFailing(context, "feed", 1), """{"a":{"label":"wake"}}""")
        }
    }

    @Test
    fun aSavedRecordThatCannotBeMirroredIsRefused() {
        refused("a saved record that could not be mirrored", IllegalStateException::class.java) {
            AlarmBootMirror.saveAlarms(contextWithFailing(context, "alarm-boot-mirror", 1), """{"a":{"label":"wake"}}""")
        }
    }

    @Test
    fun aRecordSavedWhileLockedThatCannotBeMirroredIsRefused() {
        userManager.setUserUnlocked(false)
        refused("a record saved while locked that could not be mirrored", IllegalStateException::class.java) {
            AlarmBootMirror.saveAlarms(contextWithFailing(context, "alarm-boot-mirror", 1), """{"a":{"label":"wake"}}""")
        }
    }

    @Test
    fun aSoundMirrorThatCannotBeRefreshedIsRefused() {
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit()
            .putString("uri", "content://media/internal/audio/media/42").commit()

        refused("a sound that could not be mirrored", IllegalStateException::class.java) {
            AlarmBootMirror.sound(contextWithFailing(context, "alarm-boot-mirror", 1))
        }
    }

    @Test
    fun aCacheRecordThatCannotBeClearedIsRefused() {
        // The cache invalidates its record before it writes a new one: if that cannot be cleared,
        // an older tone must not be left looking current.
        refused("a cache record that could not be cleared", IllegalStateException::class.java) {
            AlarmBootAudio.refresh(contextWithFailing(context, "alarm-tone-cache", 1))
        }
    }

    @Test
    fun aCacheRecordThatCannotBeWrittenIsRefused() {
        val originalOpen = AlarmBootAudio.openTone
        AlarmBootAudio.openTone = { _, _ -> java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
        context.getSharedPreferences("alarm_sound", Context.MODE_PRIVATE).edit()
            .putString("uri", "content://test/tone").commit()
        try {
            // The record write is inside the cache's own try: a failure there is cleaned up rather
            // than thrown, and what has to hold is that no tone is left looking cached.
            AlarmBootAudio.refresh(contextWithFailing(context, "alarm-tone-cache", 2))

            val tone = java.io.File(context.createDeviceProtectedStorageContext().filesDir, "alarm-tone.bin")
            assertTrue("a tone whose record could not be written must not be left behind", !tone.exists())
        } finally {
            AlarmBootAudio.openTone = originalOpen
            java.io.File(context.createDeviceProtectedStorageContext().filesDir, "alarm-tone.bin").delete()
        }
    }
}
