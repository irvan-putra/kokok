package com.vanipy.kokok

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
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
 * What the screen says for each answer Google's sleep service can give: it accepts the
 * subscription, it refuses it, or the call itself throws; and the same three for removal. On the
 * CI image the service accepts and never answers the other two, so both sides are driven here with
 * the answer supplied instead of waiting for a machine to happen to give it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepProviderAnswersTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalRequest = SleepMonitoring.request
    private val originalRemove = SleepMonitoring.remove
    private val originalPlayCode = SleepMonitoring.playCode

    @Before
    fun onAndPermitted() {
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        SleepMonitoring.playCode = { com.google.android.gms.common.ConnectionResult.SUCCESS }
        SleepStore.clear(context)
        SleepStore.setEnabled(context, true)
    }

    @After
    fun restore() {
        SleepMonitoring.request = originalRequest
        SleepMonitoring.remove = originalRemove
        SleepMonitoring.playCode = originalPlayCode
        SleepStore.setEnabled(context, false)
        SleepStore.clear(context)
    }

    private fun answered(task: Task<Void>) {
        SleepMonitoring.request = { _, _ -> task }
    }

    @Test
    fun aSubscriptionTheProviderAcceptsIsReportedAsWaiting() {
        answered(Tasks.forResult(null))
        var done = false

        SleepMonitoring.register(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the callback has to be told the request finished", done)
        assertTrue("an accepted subscription says so, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Subscribed"))
    }

    @Test
    fun aSubscriptionTheProviderRefusesSaysNothingIsPromised() {
        answered(Tasks.forException(IllegalStateException("provider said no")))
        var done = false

        SleepMonitoring.register(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the callback has to be told the request finished", done)
        assertTrue("a refused subscription promises nothing, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Subscription failed"))
    }

    @Test
    fun aSubscriptionCallThatThrowsSaysAlarmsAreUnchanged() {
        SleepMonitoring.request = { _, _ -> throw IllegalStateException("no client") }
        var done = false

        SleepMonitoring.register(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the callback has to be told the request finished", done)
        assertTrue("a call that threw says so, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Sleep subscription unavailable"))
    }

    @Test
    fun aSubscriptionThatLandsAfterTheUserStoppedIsRemovedAgain() {
        var removed = false
        SleepMonitoring.remove = { _, _ -> removed = true; Tasks.forResult(null) }
        SleepMonitoring.request = { _, _ ->
            SleepStore.setEnabled(context, false)
            Tasks.forResult(null)
        }

        SleepMonitoring.register(context) {}
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("a subscription that lands after the user stopped has to be removed again", removed)
    }

    @Test
    fun aRemovalTheProviderRefusesIsReportedWhenMonitoringIsOff() {
        SleepMonitoring.remove = { _, _ -> Tasks.forException(IllegalStateException("provider said no")) }
        SleepStore.setEnabled(context, false)
        var done = false

        SleepMonitoring.unregister(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the callback has to be told the request finished", done)
        assertTrue("a failed removal says incoming updates are ignored, got: " + SleepStore.status(context),
            SleepStore.status(context).contains("provider removal failed"))
    }

    @Test
    fun aRemovalThatThrowsIsReportedWhenMonitoringIsOff() {
        SleepMonitoring.remove = { _, _ -> throw IllegalStateException("no client") }
        SleepStore.setEnabled(context, false)
        var done = false

        SleepMonitoring.unregister(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the callback has to be told the request finished", done)
        assertTrue("a removal that threw says so, got: " + SleepStore.status(context),
            SleepStore.status(context).contains("provider removal unavailable"))
    }

    @Test
    fun aRemovalThatThrowsWhileMonitoringIsStillOnChangesNoWording() {
        SleepMonitoring.remove = { _, _ -> throw IllegalStateException("no client") }
        var done = false

        SleepMonitoring.unregister(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the callback has to be told the request finished", done)
        assertTrue("nothing is claimed about a removal nobody asked for, got: " + SleepStore.status(context),
            !SleepStore.status(context).contains("Off locally"))
    }

    @Test
    fun aRemovalTheProviderAcceptsFinishes() {
        SleepMonitoring.remove = { _, _ -> Tasks.forResult(null) }
        var done = false

        SleepMonitoring.unregister(context) { done = true }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("an accepted removal finishes the request", done)
    }

    @Test
    fun anAnswerThatArrivesAfterTheEstimateWasSwitchedOffUnsubscribes() {
        // The person stopped estimates between the request and the answer. The success listener
        // must not claim a subscription that is no longer wanted.
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.request = { _, _ -> tcs.task }
        var done = false

        SleepMonitoring.register(context) { done = true }
        SleepStore.setEnabled(context, false)
        tcs.setResult(null)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the caller is told the attempt is over", done)
        assertTrue("and nothing is left claiming a subscription, got: " + SleepStore.status(context),
            !SleepStore.status(context).startsWith("Subscribed"))
    }

    @Test
    fun anAnswerAfterTheEstimateWasTurnedOnAgainLeavesTheStatusAlone() {
        // Same reminder, but the generation moved on: the answer belongs to an older attempt and
        // must not overwrite what the newer one is doing.
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.request = { _, _ -> tcs.task }

        SleepMonitoring.register(context) {}
        SleepStore.setEnabled(context, true)
        val before = SleepStore.status(context)
        tcs.setResult(null)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("an older answer does not rewrite the newer status, got: " + SleepStore.status(context),
            SleepStore.status(context) == before)
    }

    @Test
    fun aFailureAfterTheGenerationMovedOnLeavesTheStatusAlone() {
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.request = { _, _ -> tcs.task }

        SleepMonitoring.register(context) {}
        SleepStore.setEnabled(context, true)
        val before = SleepStore.status(context)
        tcs.setException(IllegalStateException("provider refused"))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("an older failure does not rewrite the newer status, got: " + SleepStore.status(context),
            SleepStore.status(context) == before)
    }

    @Test
    fun aRemovalThatFailsAfterEstimatesWereSwitchedOffSaysSo() {
        // The local switch is already off, so the phone has to be told the subscription is still
        // there rather than left believing removal worked.
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.remove = { _, _ -> tcs.task }
        SleepStore.setEnabled(context, false)
        var done = false

        SleepMonitoring.unregister(context) { done = true }
        tcs.setException(IllegalStateException("provider refused"))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the caller is told the attempt is over", done)
        assertTrue("and the screen says removal failed, got: " + SleepStore.status(context),
            SleepStore.status(context).startsWith("Off locally"))
    }

    @Test
    fun aFailureArrivingAfterEstimatesWereSwitchedOffChangesNoStatus() {
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.request = { _, _ -> tcs.task }

        SleepMonitoring.register(context) {}
        SleepStore.setEnabled(context, false)
        val before = SleepStore.status(context)
        tcs.setException(IllegalStateException("provider refused"))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("nothing is written for a request nobody is waiting on, got: " + SleepStore.status(context),
            SleepStore.status(context) == before)
    }

    @Test
    fun aRemovalThatFailsWhileEstimatesAreStillOnWritesNothing() {
        // The person is still subscribed, so a failed removal is not a state the screen needs to
        // describe: it will be retried the next time they stop.
        val tcs = com.google.android.gms.tasks.TaskCompletionSource<Void>()
        SleepMonitoring.remove = { _, _ -> tcs.task }
        SleepStore.setEnabled(context, true)
        val before = SleepStore.status(context)
        var done = false

        SleepMonitoring.unregister(context) { done = true }
        tcs.setException(IllegalStateException("provider refused"))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the caller is told the attempt is over", done)
        assertTrue("and nothing is written while it is still on, got: " + SleepStore.status(context),
            SleepStore.status(context) == before)
    }
}
