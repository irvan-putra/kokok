package com.vanipy.kokok

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.tasks.Tasks
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The callback's flags differ either side of API 31, and the emulator that boots this app is newer
 * than that, so the older arm is driven here by running the same call on a 30 phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class SleepCallbackFlagsTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val originalRequest = SleepMonitoring.request
    private val originalPlayCode = SleepMonitoring.playCode

    @After
    fun restore() {
        SleepMonitoring.request = originalRequest
        SleepMonitoring.playCode = originalPlayCode
        SleepStore.setEnabled(context, false)
    }

    @Test
    fun aPhoneBefore31StillSubscribesWithItsOwnCallback() {
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        SleepMonitoring.playCode = { ConnectionResult.SUCCESS }
        SleepStore.setEnabled(context, true)

        var callback: PendingIntent? = null
        SleepMonitoring.request = { _, pending ->
            callback = pending
            Tasks.forResult<Void>(null)
        }

        SleepMonitoring.register(context)

        assertNotNull("the subscription has to carry a callback even before API 31", callback)
        assertNotNull("and the service answered, so the status is about waiting",
            SleepStore.status(context))
    }
}
