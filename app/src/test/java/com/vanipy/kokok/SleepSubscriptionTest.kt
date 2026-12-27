package com.vanipy.kokok

import android.Manifest
import android.content.Context
import android.os.Looper
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.tasks.Tasks
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the sleep subscription does with each answer the provider can give: it fails, it succeeds
 * after the person has already switched monitoring off, or the removal of it fails while off. Each
 * arm says something different to the person, so each is driven here rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepSubscriptionTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalRequest = SleepMonitoring.request
    private val originalRemove = SleepMonitoring.remove
    private val originalPlayCode = SleepMonitoring.playCode

    @After
    fun restore() {
        SleepMonitoring.request = originalRequest
        SleepMonitoring.remove = originalRemove
        SleepMonitoring.playCode = originalPlayCode
        SleepStore.setEnabled(context, false)
    }

    private fun ready() {
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        SleepMonitoring.playCode = { ConnectionResult.SUCCESS }
        SleepStore.setEnabled(context, true)
    }

    @Test
    fun aSubscriptionThatFailsPromisesNothing() {
        ready()
        SleepMonitoring.request = { _, _ ->
            Tasks.forException<Void>(RuntimeException("the provider said no"))
        }

        SleepMonitoring.register(context)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a failed subscription has to say so, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Subscription failed."))
    }

    @Test
    fun aSubscriptionThatArrivesAfterMonitoringIsSwitchedOffIsRemovedAgain() {
        ready()
        SleepMonitoring.request = { _, _ -> Tasks.forResult<Void>(null) }
        var removed = false
        SleepMonitoring.remove = { _, _ ->
            removed = true
            Tasks.forResult<Void>(null)
        }

        // The answer arrives on the main looper, so switching monitoring off before it runs is the
        // same race a person can win by tapping stop while the provider is still answering.
        SleepMonitoring.register(context)
        SleepStore.setEnabled(context, false)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a subscription that lands after stop has to be removed", removed)
    }

    @Test
    fun aRemovalThatFailsWhileOffSaysIncomingUpdatesAreIgnored() {
        ready()
        SleepStore.setEnabled(context, false)
        SleepMonitoring.remove = { _, _ ->
            Tasks.forException<Void>(RuntimeException("the provider is not there"))
        }

        SleepMonitoring.unregister(context)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a removal that fails while off has to be said, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Off locally; provider removal failed."))
    }
}
