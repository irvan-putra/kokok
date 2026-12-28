package com.vanipy.kokok

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Two corners no ordinary test reaches: the direct-boot mirror when it has nothing to say, and a
 * provider call that throws instead of answering.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoverageSeamsTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalPlayCode = SleepMonitoring.playCode

    @After
    fun restore() {
        SleepMonitoring.playCode = originalPlayCode
        mirror().edit().clear().commit()
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun mirror() =
        context.createDeviceProtectedStorageContext().getSharedPreferences("alarm-boot-mirror", 0)

    private fun credentialProtected() =
        context.getSharedPreferences("feed", Context.MODE_PRIVATE)

    @Test
    fun aMirrorWithNothingInItReconcilesToAnEmptySet() {
        // The receiver set the pending flag while the phone was locked but wrote no alarms, and the
        // credential-protected store has no alarms either: both sides fall back to an empty set
        // rather than to a null or to the other side's stale copy.
        mirror().edit().putBoolean("pending", true).remove("alarms").commit()
        credentialProtected().edit().remove("alarms").commit()

        assertEquals("{}", AlarmBootMirror.alarms(context))
        assertFalse("the reconciliation is done once", mirror().getBoolean("pending", true))
    }

    @Test
    fun aMirrorThatIsNotJsonIsRefusedRatherThanCopied() {
        mirror().edit().putString("alarms", "not json").putBoolean("pending", true).commit()
        credentialProtected().edit().putString("alarms", "{\"kept\":true}").commit()

        try {
            AlarmBootMirror.alarms(context)
            org.junit.Assert.fail("a malformed mirror must not be copied into the alarm store")
        } catch (expected: org.json.JSONException) {
            assertTrue(expected.message!!.isNotEmpty())
        }
        assertEquals(
            "the credential-protected alarms are untouched",
            "{\"kept\":true}",
            credentialProtected().getString("alarms", ""),
        )
    }

    @Test
    fun aProviderThatThrowsIsReportedAsUnavailable() {
        SleepMonitoring.playCode = { throw IllegalStateException("no provider here") }

        val reason = SleepMonitoring.unavailable(context)

        assertEquals("Sleep provider unavailable. Alarms unchanged.", reason)
    }

    @Test
    fun openingTheSnoringModelEitherLoadsItOrSaysItCannot() {
        // On a phone the bundled model loads; on this machine the runtime may refuse it. Either
        // way it answers, and a failure is null rather than an exception into the night session.
        val opened = YamnetSnoreClassifier.open(context)
        try {
            if (opened != null) {
                val score = opened.score(FloatArray(NightNoiseModel.WINDOW))
                assertTrue("a loaded model answers with a score in 0..1, got $score", score in 0f..1f)
            }
        } finally {
            opened?.close()
        }
    }

    @Test
    fun aCheckinCoolingOffSaysWhenTheNextOneIsRatherThanTheDay() {
        // Done once already, and the cooldown that unlocks the next one ends before midnight: the
        // body counts down to that, not to the end of the day.
        val tz = java.util.TimeZone.getDefault()
        // A fixed time of day, not the clock on the wall: the cooldown below has to end before
        // midnight for this to be a cooldown at all, and the real clock fails that test in the
        // half hour before midnight, when the next slot lands on tomorrow.
        val cal = java.util.Calendar.getInstance(tz)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 10)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val now = cal.timeInMillis
        val today = ReminderModel.dateString(now, tz)
        val def = ReminderModel.Reminder(
            "cooling", "check", 9, 0, emptySet(), 5, false,
            ReminderModel.KIND_CHECKIN, 0, "", "", 3, 30, emptyList(),
        )
        val state = ReminderModel.State().also { it.lastMillis[today] = now - 60_000L }

        val body = ReminderReceiver.checkinBody(def, state, now, tz)

        assertTrue("a check-in cooling off reads as the next one, got: ${body.label}",
            body.label.startsWith("next one"))
        assertTrue("and it counts down to the cooldown, not the day", body.deadline < ReminderModel.endOfDay(now, tz))
    }

    @Test
    fun aModelThatCannotBeReadLeavesTheSessionOnLevelsOnly() {
        val original = YamnetSnoreClassifier.readModel
        YamnetSnoreClassifier.readModel = { throw java.io.FileNotFoundException("no model in this build") }
        try {
            assertNull("a model that cannot be read must answer null, not throw",
                YamnetSnoreClassifier.open(context))
        } finally {
            YamnetSnoreClassifier.readModel = original
        }
    }

    @Test
    fun theModelIsReleasedAndTheWindowZeroedEitherWay() {
        // Two closes: one that works, and one that refuses because the interpreter is still in use.
        // The night's last window must not stay in memory either way.
        for (closeRefuses in listOf(false, true)) {
            val input = java.nio.ByteBuffer.allocateDirect(NightNoiseModel.WINDOW * 4)
                .order(java.nio.ByteOrder.nativeOrder())
            input.asFloatBuffer().put(FloatArray(NightNoiseModel.WINDOW) { 0.5f })
            YamnetSnoreClassifier.closeModel(input) {
                if (closeRefuses) throw IllegalStateException("the interpreter is in use")
            }
            val after = FloatArray(NightNoiseModel.WINDOW)
            input.rewind()
            input.asFloatBuffer().get(after)
            assertTrue("the window has to be gone with closeRefuses=$closeRefuses, got ${after.take(3)}",
                after.all { it == 0f })
        }
    }

    @Test
    fun aLockedPhoneWithAnEmptyMirrorReadsAsNoAlarms() {
        val userManager = org.robolectric.Shadows.shadowOf(
            context.getSystemService(android.os.UserManager::class.java))
        mirror().edit().clear().commit()
        userManager.setUserUnlocked(false)
        try {
            assertEquals("{}", AlarmBootMirror.alarms(context))
        } finally {
            userManager.setUserUnlocked(true)
        }
    }
}
