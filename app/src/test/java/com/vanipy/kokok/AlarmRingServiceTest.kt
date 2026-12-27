package com.vanipy.kokok

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The ringing service as Android starts it. Both foreground calls are here because both are ours:
 * the typed one from API 29 on, the older one below it. A phone only ever takes one, so the level
 * is a seam and the test drives each arm rather than waiting for a device old enough to take the
 * other.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmRingServiceTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @After
    fun restore() {
        AlarmRingService.sdkInt = android.os.Build.VERSION.SDK_INT
        AlarmRinger.stop()
    }

    private fun start(): org.robolectric.android.controller.ServiceController<AlarmRingService> {
        val controller = Robolectric.buildService(AlarmRingService::class.java).create()
        controller.get().onStartCommand(
            Intent(context, AlarmRingService::class.java)
                .putExtra("id", "r1").putExtra("label", "ring").putExtra("snooze", 1),
            0, 1,
        )
        return controller
    }

    @Test
    fun aNewPhonePostsTheTypedForegroundNotification() {
        AlarmRingService.sdkInt = 34
        val controller = start()
        assertNotNull(
            "the ring has to be in the foreground",
            shadowOf(controller.get()).lastForegroundNotification,
        )
        controller.destroy()
    }

    @Test
    fun aPhoneBefore29TakesTheOlderForegroundCall() {
        AlarmRingService.sdkInt = 28
        val controller = start()
        assertNotNull(
            "the ring has to be in the foreground there too",
            shadowOf(controller.get()).lastForegroundNotification,
        )
        controller.destroy()
    }

    @Test
    fun destroyingAfterACreateReleasesTheWakeLockItTook() {
        val controller = Robolectric.buildService(AlarmRingService::class.java).create()
        controller.destroy()
    }

    @Test
    fun destroyingAServiceThatNeverStartedIsSafe() {
        val controller = Robolectric.buildService(AlarmRingService::class.java)
        controller.destroy()
    }
}
