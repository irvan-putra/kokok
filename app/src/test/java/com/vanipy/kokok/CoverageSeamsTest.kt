package com.vanipy.kokok

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
