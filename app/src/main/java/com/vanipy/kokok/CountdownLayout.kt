package com.vanipy.kokok

import android.app.Notification
import android.content.Context
import android.os.SystemClock
import android.widget.RemoteViews

/**
 * The countdown notification's body: the label, then the number it counts down to, big,
 * ticking in place - the shape he pointed at, where the deadline is the content rather
 * than a timestamp in the header.
 *
 * The number is a `Chronometer` view, which is the system's own ticking view: it counts
 * down to the deadline without the app running, waking or redrawing anything.
 *
 * The system chronometer in the timestamp slot stays as the fallback. If the layout cannot
 * be built or filled, the notification still carries a live countdown, just in the place
 * Android puts it by default; a notification with no number would be worse than one with
 * the number in the wrong spot.
 */
object CountdownLayout {

    // A test swaps this to prove the fallback, which is otherwise unreachable on purpose.
    @Volatile
    var build: (Context) -> RemoteViews? = { ctx ->
        RemoteViews(ctx.packageName, R.layout.notification_countdown)
    }

    /**
     * A Chronometer's base is elapsedRealtime, not wall-clock. Handing it the deadline itself
     * renders a count of half a million hours, which is what a device showed before this
     * conversion existed. Pure, so the arithmetic is tested without a clock in the way.
     */
    fun baseFor(deadlineMillis: Long, nowMillis: Long, elapsedMillis: Long): Long =
        elapsedMillis + (deadlineMillis - nowMillis)

    /** The filled body, or null when the layout could not be built or written to. */
    fun viewsFor(ctx: Context, label: String, detail: String, deadlineMillis: Long): RemoteViews? {
        val views = try {
            build(ctx)
        } catch (e: Throwable) {
            null
        } ?: return null
        return try {
            views.setTextViewText(R.id.n_label, label)
            views.setTextViewText(R.id.n_detail, detail)
            // A Chronometer's base is elapsedRealtime, not wall-clock: handing it the deadline
            // itself renders a count of half a million hours. Convert, so the number counts down
            // the time actually left.
            views.setChronometer(R.id.n_chrono,
                baseFor(deadlineMillis, System.currentTimeMillis(), SystemClock.elapsedRealtime()),
                null, true)
            views.setChronometerCountDown(R.id.n_chrono, true)
            views
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * Applies the countdown body to [builder]. Returns true when the custom body was set,
     * false when the caller is left with the system chronometer instead.
     */
    fun apply(builder: Notification.Builder, ctx: Context, label: String,
              detail: String, deadlineMillis: Long): Boolean {
        val views = viewsFor(ctx, label, detail, deadlineMillis) ?: return false
        builder.setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(views)
            .setCustomBigContentView(views)
        return true
    }

    /** The fallback: the system draws the remaining time where it draws a timestamp. */
    fun systemChronometer(builder: Notification.Builder, deadlineMillis: Long) {
        builder.setWhen(deadlineMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
    }
}
