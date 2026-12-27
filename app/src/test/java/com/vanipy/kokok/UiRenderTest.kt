package com.vanipy.kokok

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastSyncAt
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiRenderTest {
    private fun render(view: View, out: File, width: Int = 1080) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val h = maxOf(view.measuredHeight, 1200)
        view.layout(0, 0, width, h)
        val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        view.draw(canvas)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The scrolling content, wherever it sits now that an app bar is above it. */
    private fun scrollContent(activity: android.app.Activity): View {
        fun find(v: View): android.widget.ScrollView? {
            if (v is android.widget.ScrollView) return v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        return find(activity.findViewById(android.R.id.content))!!.getChildAt(0)
    }

    @Test
    fun mainActivityRendersUnpaired() {
        val context = RuntimeEnvironment.getApplication()
        context.feedUrl = ""
        context.verifyKeyset = ""
        FeedStore.saveAlarms(context, emptyMap())
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        val out = File("build/outputs/ui/main-unpaired.png")
        render(activity.findViewById(android.R.id.content), out)
        assertTrue(out.length() > 10_000)
    }

    @Test
    fun mainActivityRendersWithAlarms() {
        val context = RuntimeEnvironment.getApplication()
        context.feedUrl = "https://example.test/feed"
        context.verifyKeyset = "{}"
        context.lastSyncAt = System.currentTimeMillis()
        context.lastSyncStatus = "applied rev 2: 1 scheduled, 0 canceled"
        val now = System.currentTimeMillis()
        val alarms = LinkedHashMap<String, FeedStore.StoredAlarm>()
        alarms["a1"] = FeedStore.StoredAlarm("a1", "wake up", now + 43_200_000, 9, "scheduled")
        alarms["a2"] = FeedStore.StoredAlarm("a2", "old one", now - 3_600_000, 9, "fired")
        FeedStore.saveAlarms(context, alarms)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        val out = File("build/outputs/ui/main-paired.png")
        render(activity.findViewById(android.R.id.content), out)
        assertTrue(out.length() > 10_000)
    }

    @Test
    fun historyCollapsedAndExpandedRendersWithoutChangingState() {
        val c = RuntimeEnvironment.getApplication()
        c.feedUrl = "https://example.test/feed"; c.verifyKeyset = "{}"
        val now = System.currentTimeMillis()
        val rows = linkedMapOf(
            "fictional-future" to FeedStore.StoredAlarm("fictional-future", "fictional future wake-up", now + 3600000, 9, "scheduled"),
            "fictional-old" to FeedStore.StoredAlarm("fictional-old", "fictional dismissed test", now - 3600000, 9, "dismissed", local = true))
        FeedStore.saveAlarms(c, rows)
        val a = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        (a as MainActivity).showSection("alarms")
        val root = a.findViewById<View>(android.R.id.content)
        render(root, File("build/outputs/ui/history-collapsed.png"))
        root.findViewWithTag<View>("alarm-history-toggle").performClick()
        render(root, File("build/outputs/ui/history-expanded.png"))
        org.junit.Assert.assertEquals(rows, FeedStore.alarms(c))
    }

    @Test
    fun clearHistoryEmptiesTheList() {
        val c = RuntimeEnvironment.getApplication()
        c.feedUrl = "https://example.test/feed"; c.verifyKeyset = "{}"
        val now = System.currentTimeMillis()
        val rows = linkedMapOf(
            "fictional-future" to FeedStore.StoredAlarm("fictional-future", "fictional future wake-up", now + 3600000, 9, "scheduled"),
            "fictional-old" to FeedStore.StoredAlarm("fictional-old", "fictional dismissed test", now - 3600000, 9, "dismissed", local = true),
            "fictional-missed" to FeedStore.StoredAlarm("fictional-missed", "fictional missed test", now - 7200000, 9, "missed"))
        FeedStore.saveAlarms(c, rows)
        val a = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        (a as MainActivity).showSection("alarms")
        val root = a.findViewById<View>(android.R.id.content)
        root.findViewWithTag<View>("alarm-history-toggle").performClick()
        render(root, File("build/outputs/ui/history-expanded-clear.png"))
        org.junit.Assert.assertNotNull(root.findViewWithTag<View>("alarm-history-clear"))
        // The button's dialog action runs the same call; the dialog itself needs the
        // main looper idled, which this render test does not exercise.
        org.junit.Assert.assertEquals(2, FeedStore.clearAlarmHistory(c))
        org.junit.Assert.assertEquals(1, FeedStore.alarms(c).size)
        org.junit.Assert.assertEquals(2, FeedStore.alarmGuard(c).size)
        val a2 = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        val root2 = a2.findViewById<View>(android.R.id.content)
        // History is empty, so neither the history section nor an archive exists.
        org.junit.Assert.assertNull(root2.findViewWithTag<View>("alarm-history-toggle"))
        org.junit.Assert.assertNull(root2.findViewWithTag<View>("alarm-archive-toggle"))
        render(root2, File("build/outputs/ui/history-cleared.png"))
    }

    @Test
    fun alarmActivityRendersRinging() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = LinkedHashMap<String, FeedStore.StoredAlarm>()
        alarms["a1"] = FeedStore.StoredAlarm("a1", "wake up",
            System.currentTimeMillis(), 9, "fired")
        FeedStore.saveAlarms(context, alarms)
        val intent = android.content.Intent(context, AlarmActivity::class.java).putExtra("id", "a1")
        val activity = Robolectric.buildActivity(AlarmActivity::class.java, intent).create().visible().get()
        val out = File("build/outputs/ui/alarm-ringing.png")
        render(activity.findViewById(android.R.id.content), out)
        assertTrue(out.length() > 5_000)
    }

    @Test
    fun pairingReviewRendersAtPhoneAndTabletWidths() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        val pub = org.json.JSONObject(File("src/test/resources/sign-pub.json").readText())
        val config = org.json.JSONObject().put("feedUrl", "https://example.org/feed.json")
            .put("verifyKeyset", pub).toString()
        val intent = android.content.Intent(context, MainActivity::class.java).apply {
            action = android.content.Intent.ACTION_SEND
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, config)
        }
        val activity = Robolectric.buildActivity(MainActivity::class.java, intent).create().resume().visible().get()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        for (width in listOf(960, 1170, 1920)) {
            render(dialog.window!!.decorView, File("build/outputs/ui/pairing-review-$width.png"), width)
            // Render the whole main content, including the paste and public-key controls.
            val root = scrollContent(activity)
            render(root, File("build/outputs/ui/pairing-main-$width.png"), width)
        }
        dialog.dismiss()
        activity.finish()
    }
    @Test
    fun alarmVolumeControlDoesNotChangeUserVolume() {
        val context = RuntimeEnvironment.getApplication()
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        audio.setStreamVolume(android.media.AudioManager.STREAM_ALARM, 0, 0)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        org.junit.Assert.assertEquals(android.media.AudioManager.STREAM_ALARM, activity.volumeControlStream)
        org.junit.Assert.assertEquals(0, audio.getStreamVolume(android.media.AudioManager.STREAM_ALARM))
        fun find(view: View): View? {
            if (view.contentDescription?.toString() == "alarm volume") return view
            if (view is android.view.ViewGroup) for (n in 0 until view.childCount) {
                find(view.getChildAt(n))?.let { return it }
            }
            return null
        }
        val row = find(activity.findViewById(android.R.id.content))!!
        row.performClick()
        org.junit.Assert.assertEquals(0, audio.getStreamVolume(android.media.AudioManager.STREAM_ALARM))
        audio.setStreamVolume(android.media.AudioManager.STREAM_ALARM, 3, 0)
        context.contentResolver.notifyChange(android.provider.Settings.System.CONTENT_URI, null)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        // The row's value, second child of the row: the label is on the left now.
        val value = (row as android.view.ViewGroup).getChildAt(1) as android.widget.TextView
        assertTrue(value.text.toString().startsWith("3 /"))
        val root = scrollContent(activity)
        render(root, File("build/outputs/ui/alarm-volume-main.png"), 960)
        org.junit.Assert.assertEquals(3, audio.getStreamVolume(android.media.AudioManager.STREAM_ALARM))
        activity.finish()
    }

    @Test
    fun manifestSingleLauncherDrawableRendersAtAllSizes() {
        val context = RuntimeEnvironment.getApplication()
        // Load the exact resource named by the manifest. No adaptive or
        // monochrome layer may replace the full-color family drawable.
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:icon=\"@drawable/ic_launcher\""))
        val icon = context.getDrawable(R.drawable.ic_launcher)!!
        assertTrue(icon is android.graphics.drawable.BitmapDrawable)
        val source = android.graphics.BitmapFactory.decodeFile("src/main/res/drawable/ic_launcher.png")
        org.junit.Assert.assertEquals(192, source.width)
        org.junit.Assert.assertEquals(192, source.height)
        for (size in listOf(48, 96, 192)) {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, size, size)
            icon.draw(Canvas(bmp))
            val out = File("build/outputs/ui/launcher-single-$size.png")
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(out.length() > 100)
        }
    }


    @Test
    fun mainActivityRendersTheThreeKinds() {
        val context = RuntimeEnvironment.getApplication()
        context.feedUrl = "https://example.test/feed"
        context.verifyKeyset = "{}"
        context.lastSyncAt = System.currentTimeMillis()
        context.lastSyncStatus = "applied rev 3: 3 reminders"
        FeedStore.saveAlarms(context, emptyMap())
        val tz = java.util.TimeZone.getDefault()
        val c = java.util.Calendar.getInstance(tz)
        c.add(java.util.Calendar.DAY_OF_YEAR, -1)
        val state = ReminderModel.State()
        state.doneDates.add(ReminderModel.dateString(c.timeInMillis, tz))
        ReminderStore.saveDefs(context, linkedMapOf(
            "li" to ReminderModel.Reminder("li", "LinkedIn puzzles", 13, 5, emptySet(), 60, false),
            "duo" to ReminderModel.Reminder("duo", "Duolingo", 8, 0, emptySet(), 60, false,
                ReminderModel.KIND_CHECKIN, 0, "", ""),
            "wing" to ReminderModel.Reminder("wing", "Wingstop", 8, 0, emptySet(), 60, false,
                ReminderModel.KIND_QUOTA, 6, "2027-03-01", "2026-12-01")))
        ReminderStore.saveState(context, "duo", state)
        ReminderStore.saveState(context, "wing", state)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().resume().visible().get()
        val out = File("build/outputs/ui/main-three-kinds.png")
        render(activity.findViewById(android.R.id.content), out)
        assertTrue(out.length() > 10_000)
    }

    @Test
    fun notificationBodyRendersTheBigNumber() {
        val context = RuntimeEnvironment.getApplication()
        val views = CountdownLayout.viewsFor(context, "time left today · 36-day run",
            "done keeps the run", System.currentTimeMillis() + 2 * 3_600_000L + 36 * 60_000L)!!
        val out = File("build/outputs/ui/notification-countdown.png")
        render(views.apply(context, null), out, width = 900)
        assertTrue(out.length() > 5_000)
    }
}
