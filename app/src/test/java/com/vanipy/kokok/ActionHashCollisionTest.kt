package com.vanipy.kokok

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The guard the Kotlin compiler puts behind a `when` on strings.
 *
 * A `when (action) { "a" -> ..., "b" -> ... }` is compiled to a switch on `action.hashCode()`, and
 * behind each case an `equals` check, because two different strings can share a hash. The arm runs
 * only when the hash matches AND the text matches. The text-mismatch exit is the branch this file
 * drives: each string below has the same Java hash as the action constant it stands in for and
 * different text, so it lands on the case and then falls through.
 *
 * These strings are not intents any phone sends. They exist to exercise that exit, which is code
 * the compiler wrote into the app and which nothing else can reach.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionHashCollisionTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val nm get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("reminders", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        nm.cancelAll()
    }

    /** The same hash as the constant it stands in for, and different text. */
    private fun collidesWith(constant: String, candidate: String) {
        assertEquals("$candidate has to hash like $constant", constant.hashCode(), candidate.hashCode())
        assertTrue("$candidate has to differ from $constant", candidate != constant)
    }

    @Test
    fun bootIgnoresAnActionThatHashesLikeOneItHandles() {
        val colliding = mapOf(
            Intent.ACTION_BOOT_COMPLETED to "EZVIaawr",
            Intent.ACTION_LOCKED_BOOT_COMPLETED to "z9J7abhi",
            Intent.ACTION_TIME_CHANGED to "u6FIaaTe",
            Intent.ACTION_TIMEZONE_CHANGED to "K233abfq",
        )
        FeedStore.saveAlarms(context, mapOf(
            "later" to FeedStore.StoredAlarm("later", "wake", System.currentTimeMillis() + 3_600_000, 7, "scheduled"),
        ))
        val alarms = context.getSystemService(android.app.AlarmManager::class.java)
        val before = shadowOf(alarms).scheduledAlarms.size

        for ((constant, candidate) in colliding) {
            collidesWith(constant, candidate)
            BootReceiver().onReceive(context, Intent(candidate))
        }

        assertEquals("an action that only hashes like a boot must not reschedule anything",
            before, shadowOf(alarms).scheduledAlarms.size)
    }

    @Test
    fun reminderRestoreIgnoresAnActionThatHashesLikeOneItHandles() {
        val colliding = mapOf(
            Intent.ACTION_BOOT_COMPLETED to "EZVIaawr",
            Intent.ACTION_MY_PACKAGE_REPLACED to "7FZcaaVu",
            "android.intent.action.USER_UNLOCKED" to "tZM9aaTt",
            Intent.ACTION_TIME_CHANGED to "u6FIaaTe",
            Intent.ACTION_TIMEZONE_CHANGED to "K233abfq",
        )
        val def = ReminderModel.Reminder("r1", "water", 9, 0, emptySet(), 5, false,
            ReminderModel.KIND_TIMED, 0, "", "", 1, 0, emptyList())
        ReminderStore.saveDefs(context, mapOf("r1" to def))
        val alarms = context.getSystemService(android.app.AlarmManager::class.java)
        val before = shadowOf(alarms).scheduledAlarms.size

        for ((constant, candidate) in colliding) {
            collidesWith(constant, candidate)
            ReminderRestoreReceiver().onReceive(context, Intent(candidate))
        }

        assertEquals("an action that only hashes like a restore must not schedule a reminder",
            before, shadowOf(alarms).scheduledAlarms.size)
    }

    @Test
    fun theReminderActionReceiverIgnoresActionsThatHashLikeItsOwn() {
        val colliding = mapOf(
            ReminderActionReceiver.ACTION_DONE to "UFIDaagm",
            ReminderActionReceiver.ACTION_AGAIN to "yZHGaa2b",
        )
        val def = ReminderModel.Reminder("r1", "water", 9, 0, emptySet(), 5, false,
            ReminderModel.KIND_TIMED, 0, "", "", 1, 0, emptyList())
        ReminderStore.saveDefs(context, mapOf("r1" to def))
        ReminderStore.saveState(context, "r1", ReminderModel.State().also { it.awaitingDate = "2020-01-01" })

        for ((constant, candidate) in colliding) {
            collidesWith(constant, candidate)
            ReminderActionReceiver().onReceive(context, Intent(candidate).putExtra("id", "r1"))
        }

        assertTrue("an action that only hashes like done or again must do neither",
            ReminderStore.state(context, "r1").doneDates.isEmpty())
        assertTrue("and must not post a countdown", shadowOf(nm).allNotifications.isEmpty())
        assertEquals("and must not set a snooze", 0L, ReminderStore.state(context, "r1").snoozeUntilMillis)
    }
}
