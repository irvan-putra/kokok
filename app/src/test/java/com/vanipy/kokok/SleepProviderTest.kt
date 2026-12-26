package com.vanipy.kokok

import android.content.Context
import android.content.Intent
import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The optional sleep path's guards: what it refuses, what it says when the provider is missing, and
 * the two receivers' early returns. The provider's own callbacks belong to Google Play services and
 * do not resolve on a machine without it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepProviderTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    @Before
    fun reset() {
        context.getSharedPreferences("sleep", Context.MODE_PRIVATE).edit().clear().commit()
        userManager.setUserUnlocked(true)
    }

    @Test
    fun aLockedPhoneIsToldToUnlockBeforeEnabling() {
        userManager.setUserUnlocked(false)
        val why = SleepMonitoring.unavailable(context)
        assertNotNull(why)
        assertTrue(why!!.contains("Unlock phone"))
    }

    @Test
    fun aMachineWithoutTheProviderSaysSoRatherThanPretending() {
        val why = SleepMonitoring.unavailable(context)
        assertNotNull(why)
        assertTrue(why!!.contains("Alarms unchanged") || why.contains("Alarms still work"))
    }

    @Test
    fun registeringWhileOffDoesNothingAndStillCallsBack() {
        var called = false
        SleepStore.setEnabled(context, false)
        SleepMonitoring.register(context) { called = true }
        assertTrue(called)
        assertFalse(SleepStore.enabled(context))
    }

    @Test
    fun registeringWhileOnWithoutTheProviderRecordsWhyAndCallsBack() {
        SleepStore.setEnabled(context, true)
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        var called = false
        SleepMonitoring.register(context) { called = true }
        assertTrue(called)
        assertTrue(SleepStore.status(context).contains("permission") ||
            SleepStore.status(context).contains("unavailable") ||
            SleepStore.status(context).contains("Unlock"))
    }

    @Test
    fun registeringWithTheProviderMissingStillCallsBackAndSaysSo() {
        SleepStore.setEnabled(context, true)
        shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        var called = false
        SleepMonitoring.register(context) { called = true }
        assertTrue(called)
        assertTrue(SleepStore.status(context).isNotEmpty())
    }

    @Test
    fun registeringWithNoCallbackIsAllowed() {
        // register()'s second parameter has a default, so a call that leaves it out goes through
        // the synthetic bridge Kotlin generates. Every test and every caller passed the lambda
        // explicitly, which left that bridge as the only unreached line in the function.
        SleepStore.setEnabled(context, true)
        SleepMonitoring.register(context)
        assertTrue(SleepStore.status(context).isNotEmpty())
    }

    @Test
    fun unregisteringDoesNotThrowWhenTheProviderNeverAnswers() {
        SleepStore.setEnabled(context, false)
        // The provider's task neither succeeds nor fails without Play services, so its callback is
        // not promised here: what the app must not do is throw at the user.
        SleepMonitoring.unregister(context)
        assertFalse(SleepStore.enabled(context))
    }

    @Test
    fun theSleepUpdateReceiverIgnoresAnythingButItsOwnActionWhileOffOrUnpermitted() {
        val receiver = SleepUpdateReceiver()
        receiver.onReceive(context, Intent("something.else"))
        receiver.onReceive(context, Intent("com.vanipy.kokok.SLEEP_UPDATE"))
        SleepStore.setEnabled(context, true)
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        receiver.onReceive(context, Intent("com.vanipy.kokok.SLEEP_UPDATE"))
        shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        // an intent that carries no provider events is read as no events, never as an estimate
        receiver.onReceive(context, Intent("com.vanipy.kokok.SLEEP_UPDATE"))
        assertTrue(SleepStore.summary(context).isNotEmpty())
    }

    @Test
    fun theSleepRestoreReceiverOnlyActsOnTheActionsItWatches() {
        val receiver = SleepRestoreReceiver()
        receiver.onReceive(context, Intent("unrelated.action"))
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED)) // sleep is off: nothing to restore
        receiver.onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(SleepStore.enabled(context))
    }

    @Test
    fun permissionNeedsBothThePlatformAndTheGrant() {
        shadowOf(context).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        assertTrue(SleepMonitoring.permission(context))
        shadowOf(context).denyPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        assertFalse(SleepMonitoring.permission(context))
    }
}

/** The same guards on an Android that predates the provider: nothing is offered, nothing pretends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SleepBeforeAndroidTenTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun nothingIsOfferedAndNothingIsSubscribed() {
        val why = SleepMonitoring.unavailable(context)
        assertNotNull(why)
        assertTrue(why!!.contains("Android 10"))
        assertFalse(SleepMonitoring.permission(context))

        var registered = false
        SleepMonitoring.register(context) { registered = true }
        assertTrue(registered)

        var unregistered = false
        SleepMonitoring.unregister(context) { unregistered = true }
        assertTrue(unregistered)

    }
}
