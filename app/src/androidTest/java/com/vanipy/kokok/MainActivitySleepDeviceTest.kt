package com.vanipy.kokok

import android.Manifest
import org.junit.Assert.assertNotNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The first screen on a device: enabling sleep estimates runs the confirmation, the permission
 * request and the subscription against real Play services, which no JVM test can.
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySleepDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before
    fun startFromOffAndDenied() {
        SleepStore.setEnabled(context, false)
        instrumentation.uiAutomation.revokeRuntimePermission(
            context.packageName, Manifest.permission.ACTIVITY_RECOGNITION,
        )
    }

    @After
    fun leaveItOff() {
        SleepStore.setEnabled(context, false)
    }

    @Test
    fun theConfirmationIsAnsweredAndSleepEstimatesTurnOn() {
        val reason = SleepMonitoring.unavailable(context)
        org.junit.Assume.assumeTrue(
            "Play services sleep provider unavailable here: $reason", reason == null,
        )
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.ACTIVITY_RECOGNITION,
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val dialog = activity.confirmEnableSleep()
                assertNotNull("the confirmation has to be built", dialog)
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline && !SleepStore.enabled(context)) {
                Thread.sleep(250)
            }
            assertTrue(
                "after confirming, sleep estimates are on; status: " + SleepStore.status(context),
                SleepStore.enabled(context),
            )
        }
    }

    @Test
    fun withoutThePermissionTheScreenAsksForItAndChangesNothing() {
        val reason = SleepMonitoring.unavailable(context)
        org.junit.Assume.assumeTrue(
            "Play services sleep provider unavailable here: $reason", reason == null,
        )
        instrumentation.uiAutomation.revokeRuntimePermission(
            context.packageName, Manifest.permission.ACTIVITY_RECOGNITION,
        )
        SleepStore.setEnabled(context, false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.enableSleep() }
            assertTrue(
                "without the permission nothing is enabled",
                !SleepStore.enabled(context),
            )
        }
    }

    @Test
    fun theButtonOnlyOpensTheConfirmationAndEnablesNothingByItself() {
        val reason = SleepMonitoring.unavailable(context)
        org.junit.Assume.assumeTrue(
            "Play services sleep provider unavailable here: $reason", reason == null,
        )
        SleepStore.setEnabled(context, false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // The estimate switch lives inside the sleep section now, not on the front screen.
                (activity as MainActivity).showSection("sleep")
                val buttons = mutableListOf<android.widget.Button>()
                fun walk(v: android.view.View) {
                    if (v is android.widget.Button) buttons += v
                    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
                }
                walk(activity.findViewById(android.R.id.content))
                val button = buttons.first { it.text.toString() == "enable sleep estimates" }
                button.performClick()
            }
            // The confirmation is a dialog the activity shows; the screen must not enable anything
            // until it is answered.
            assertTrue(
                "tapping the option asks first and enables nothing",
                !SleepStore.enabled(context),
            )
        }
    }
}
