package com.vanipy.kokok

import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

/**
 * The post-unlock restore path: an unlocked phone with sleep estimates switched on has to ask the
 * provider again, and the broadcast has to be closed even when the request cannot be sent. The
 * eight-second watchdog and the close are this app's own code, so they are driven here rather than
 * left to the emulator, where Play services answers and the refusal never happens.
 *
 * The broadcast is sent through the framework so the receiver really goes async; Robolectric keeps
 * the pending result on a shadow class it does not make public, so the close is read through that
 * shadow rather than through a test-only seam in the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepRestoreReceiverTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun on() {
        SleepStore.clear(context)
        SleepStore.setEnabled(context, true)
    }

    @After
    fun off() {
        SleepStore.setEnabled(context, false)
        SleepStore.clear(context)
    }

    private fun shadowCall(target: Any, method: String): Any? {
        val shadow = Shadow.extract<Any>(target)
        val m = shadow.javaClass.getMethod(method)
        m.isAccessible = true
        return m.invoke(shadow)
    }

    private fun dispatch(intent: Intent): SleepRestoreReceiver {
        val receiver = SleepRestoreReceiver()
        context.registerReceiver(receiver, IntentFilter(intent.action))
        context.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
        context.unregisterReceiver(receiver)
        return receiver
    }

    /** True when the receiver took the broadcast async and then closed it, so nothing is left waiting. */
    private fun closed(receiver: SleepRestoreReceiver): Boolean {
        assertTrue("the receiver has to go async for the watchdog, it never did", shadowCall(receiver, "wentAsync") == true)
        val pending = shadowCall(receiver, "getOriginalPendingResult") as BroadcastReceiver.PendingResult?
            ?: return false
        val future = shadowCall(pending, "getFuture") as com.google.common.util.concurrent.ListenableFuture<*>
        return future.isDone
    }

    @Test
    fun unlockingWithEstimatesOnAsksTheProviderAndClosesTheBroadcast() {
        val receiver = dispatch(Intent(Intent.ACTION_USER_UNLOCKED))

        assertTrue("the request has to be answered or the broadcast closed on its own, still open", closed(receiver))
        assertTrue(
            "and the screen has to say why nothing was subscribed, got: " + SleepStore.status(context),
            SleepStore.status(context) != "Requesting sleep updates. No estimate yet.",
        )
    }

    @Test
    fun aBootWithEstimatesOnStillClosesTheBroadcast() {
        val receiver = dispatch(Intent(Intent.ACTION_BOOT_COMPLETED))

        assertTrue("boot has to close the broadcast too, still open", closed(receiver))
    }

    @Test
    fun anIntentThatIsNotABootLeavesTheStoreAlone() {
        dispatch(Intent("com.example.NOT_A_BOOT"))

        assertTrue(
            "nothing is requested for another action",
            SleepStore.status(context) == "Requesting sleep updates. No estimate yet.",
        )
    }

    @Test
    fun anAnswerThatArrivesAfterTheWatchdogDoesNotCloseTheBroadcastTwice() {
        // The eight-second watchdog closes the broadcast; the provider then answers anyway. The
        // close is guarded by a flag, so the second one must be a no-op rather than a second
        // finish on a pending result that is already done.
        val originalRequest = SleepMonitoring.request
        val originalPlayCode = SleepMonitoring.playCode
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.request = { _, _ -> tcs.task }
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        try {
            val receiver = dispatch(Intent(Intent.ACTION_USER_UNLOCKED))
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(9))
            assertTrue("the watchdog has to close it, still open", closed(receiver))

            tcs.setResult(null)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("a late answer must not close it a second time", closed(receiver))
        } finally {
            SleepMonitoring.request = originalRequest
            SleepMonitoring.playCode = originalPlayCode
        }
    }
}
