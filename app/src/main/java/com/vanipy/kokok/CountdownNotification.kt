package com.vanipy.kokok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * A notification that counts down to the moment its alarm or reminder rings again.
 *
 * The clock is the system's, not the app's: setUsesChronometer with a countdown makes
 * SystemUI draw the remaining time and tick it in place, so nothing here schedules a
 * redraw and no service stays awake to keep the number moving. The deadline is the
 * notification's `when`, which is the same instant the OS will deliver the re-ring.
 *
 * Deliberately its own low-importance channel: the countdown must never make a sound or
 * vibrate, because it is posted in the quiet gap between a snooze and the next ring.
 */
object CountdownNotification {

    const val CHANNEL = "countdown"

    fun show(context: Context, key: String, title: String, text: String, deadlineMillis: Long) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL, "countdowns", NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        channel.enableVibration(false)
        nm.createNotificationChannel(channel)

        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

        val notif = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title.ifEmpty { "kokok" })
            .setContentText(text)
            .setCategory(Notification.CATEGORY_REMINDER)
            // the deadline: SystemUI counts down to it and the OS rings at it
            .setWhen(deadlineMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify(key.hashCode(), notif)
    }
}
