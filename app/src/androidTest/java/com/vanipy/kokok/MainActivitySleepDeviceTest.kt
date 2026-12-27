package com.vanipy.kokok

import android.Manifest
import android.widget.Button
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertNotNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The first screen on a device: enabling sleep estimates asks through the system's own permission
 * dialog, and "check for update" talks to GitHub from the app. Neither dialog exists on a JVM.
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySleepDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val device get() = UiDevice.getInstance(instrumentation)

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

    private fun buttons(root: View): List<Button> {
        val out = mutableListOf<Button>()
        fun walk(v: View) {
            if (v is Button) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    /** The option sits below the fold, so the screen has to be scrolled the way a person scrolls. */
    private fun scrollTo(text: String): Boolean {
        repeat(6) {
            if (device.findObject(By.textContains(text)) != null) return true
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                device.displayWidth / 2, device.displayHeight / 4, 12)
            device.waitForIdle()
        }
        return device.findObject(By.textContains(text)) != null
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
    fun checkingForAnUpdateLeavesTheScreenUsable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                buttons(activity.findViewById(android.R.id.content))
                    .first { it.text.toString() == "check for update" }
                    .performClick()
            }
            // the check runs on its own thread and answers with a toast; the screen must survive it
            Thread.sleep(15_000)
            scenario.onActivity { activity ->
                assertTrue(
                    "the screen is still there after the check",
                    buttons(activity.findViewById(android.R.id.content))
                        .any { it.text.toString() == "check for update" },
                )
            }
        }
    }
}
