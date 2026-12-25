package com.vanipy.kokok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * A notification that counts down to the moment its alarm or reminder comes back.
 *
 * The number is drawn by [CountdownLayout]: a big Chronometer in the body, ticking to the
 * deadline without the app waking. If that layout cannot be built, the same deadline is
 * handed to the system chronometer instead, so the countdown survives the fallback.
 *
 * Deliberately its own low-importance channel: the countdown must never make a sound or
 * vibrate, because it is posted in the quiet gap between a snooze and the next ring.
 */
object CountdownNotification {

    const val CHANNEL = "countdown"

    fun show(context: Context, key: String, title: String, label: String, detail: String,
             deadlineMillis: Long) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL, "countdowns", NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        channel.enableVibration(false)
        nm.createNotificationChannel(channel)

        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title.ifEmpty { "kokok" })
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(deadlineMillis)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)

        if (!CountdownLayout.apply(builder, context, label, detail, deadlineMillis)) {
            CountdownLayout.systemChronometer(builder, deadlineMillis)
        }
        nm.notify(key.hashCode(), builder.build())
    }
}
