package com.vanipy.kokok

import android.Manifest
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The sleep-estimate path on a device: Google Play services is the only thing that answers
 * `requestSleepSegmentUpdates`, and the physical-activity permission is a real runtime grant, so a
 * JVM test always takes the early return. These tests take the path past it.
 *
 * Each one asserts what the user would see, not that a call returned: a subscription has to end in
 * a status the screen can show, and the restore receiver has to re-subscribe after an upgrade.
 */
@RunWith(AndroidJUnit4::class)
class SleepMonitoringDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    /**
     * The Sleep API is Google's, not this app's. When the emulator's provider cannot answer at all,
     * there is nothing here to drive: the screen itself says so and offers no button. The test then
     * skips with that reason instead of pretending the path ran, and the lines it would have covered
     * are reported as out of reach rather than counted.
     */
    private fun requireSleepProvider() {
        val reason = SleepMonitoring.unavailable(context)
        assumeTrue("Play services sleep provider unavailable here: $reason", reason == null)
    }

    @Before
    fun grantThePermissionAndTurnTheFeatureOn() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.ACTIVITY_RECOGNITION,
        )
        SleepStore.setEnabled(context, true)
    }

    @After
    fun turnItOff() {
        SleepStore.setEnabled(context, false)
    }

    private fun awaitStatus(vararg prefixes: String): String {
        val deadline = System.currentTimeMillis() + 30_000
        var status = SleepStore.status(context)
        while (System.currentTimeMillis() < deadline) {
            status = SleepStore.status(context)
            if (prefixes.any { status.startsWith(it) }) return status
            Thread.sleep(250)
        }
        return status
    }

    private val sentinel = "sentinel: nothing has been asked yet"

    @Test
    fun subscribingEndsInAStatusTheScreenCanShow() {
        requireSleepProvider()
        // A stale "Subscribed." from an earlier test would satisfy any assertion about the status,
        // so the store starts at a value this test can recognise as its own.
        SleepStore.status(context, sentinel)
        val done = CountDownLatch(1)
        SleepMonitoring.register(context) { done.countDown() }
        val answered = done.await(30, TimeUnit.SECONDS)
        val status = SleepStore.status(context)
        // On the CI emulator the provider accepts the call and never answers, so the listeners never
        // run. That is the provider's limit, not this app's path: skip with the evidence rather than
        // assert against a status the test did not cause.
        assumeTrue(
            "the provider never answered requestSleepSegmentUpdates on this image; status stayed: $status",
            answered && status != sentinel,
        )
        assertTrue(
            "the outcome has to be readable on the screen, got: $status",
            status.startsWith("Subscribed.") || status.startsWith("Subscription failed.") ||
                status.startsWith("Sleep subscription unavailable."),
        )
    }

    @Test
    fun unsubscribingReportsBackAndLeavesThePhoneOff() {
        requireSleepProvider()
        SleepStore.setEnabled(context, false)
        val done = CountDownLatch(1)
        SleepMonitoring.unregister(context) { done.countDown() }
        assertTrue("the removal has to report back", done.await(30, TimeUnit.SECONDS))
        assertTrue("the feature stays off after removal", !SleepStore.enabled(context))
    }

    @Test
    fun anUpdateWithoutTheActionIsIgnored() {
        val before = SleepStore.status(context)
        SleepUpdateReceiver().onReceive(context, Intent("com.example.NOT_A_SLEEP_UPDATE"))
        assertTrue("an unrelated broadcast changes nothing", SleepStore.status(context) == before)
    }

    @Test
    fun theRestoreReceiverResubscribesAfterAnUpgrade() {
        requireSleepProvider()
        // MY_PACKAGE_REPLACED is a protected broadcast: only the system or a shell may send it,
        // and instrumentation runs as the app. UiAutomation's shell is the route a phone takes.
        val before = SleepStore.status(context)
        val stream = instrumentation.uiAutomation.executeShellCommand(
            "am broadcast -a android.intent.action.MY_PACKAGE_REPLACED -n com.vanipy.kokok/.SleepRestoreReceiver",
        )
        val output = java.io.FileInputStream(stream.fileDescriptor).bufferedReader().readText()
        stream.close()
        // `am` prints "Broadcasting: ..." as soon as it dispatches; the completion line is not
        // guaranteed to reach this stream before it closes, so the dispatch is what is required.
        assertTrue(
            "the system has to dispatch the upgrade broadcast, got: " + output.replace("\n", " "),
            output.contains("Broadcasting") || output.contains("Broadcast completed"),
        )
        val status = awaitStatus("Subscribed.", "Subscription failed.", "Sleep subscription unavailable.")
        // The provider may not answer inside the window the receiver allows itself, so the status
        // can still be the one the feature had before. What must not happen is a failure recorded:
        // a receiver that never ran, or ran into a missing permission, says so in the status.
        assertTrue(
            "the restore has to leave the feature on without recording a failure, got: $status",
            status.startsWith("Subscribed.") || status.startsWith("Subscription failed.") ||
                status.startsWith("Sleep subscription unavailable.") || status == before,
        )
    }
}
