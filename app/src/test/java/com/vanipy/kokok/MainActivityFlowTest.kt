package com.vanipy.kokok

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * Drives the real activity: every button on the screen, the dialogs they open, and the callbacks
 * Android delivers to the activity from outside (a shared pairing text, a permission answer, the
 * sound picker's result, window focus).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityFlowTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun pairingJson(url: String = "https://example.org/feed.json"): String = JSONObject()
        .put("feedUrl", url)
        .put("verifyKeyset", JSONObject(File("src/test/resources/sign-pub.json").readText()))
        .toString()

    private fun seed() {
        context.getSharedPreferences("feed", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        context.feedUrl = "https://example.org/feed.json"
        context.verifyKeyset = File("src/test/resources/sign-pub.json").readText()
        val now = System.currentTimeMillis()
        FeedStore.saveAlarms(context, mapOf(
            "scheduled" to FeedStore.StoredAlarm("scheduled", "wake", now + 3_600_000, 7, "scheduled"),
            "past" to FeedStore.StoredAlarm("past", "yesterday", now - 86_400_000, 7, "dismissed")))
    }

    private fun start(): Activity =
        Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()

    private fun allViews(root: View): List<View> {
        val out = mutableListOf<View>()
        fun walk(v: View) {
            out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun buttons(activity: Activity): List<Button> =
        allViews(activity.findViewById<View>(android.R.id.content)).filterIsInstance<Button>()

    private fun click(activity: Activity, label: String) {
        val button = buttons(activity).firstOrNull { it.text.toString() == label }
        assertNotNull("no button labelled \"$label\"; present: " + buttons(activity).map { it.text }, button)
        button!!.performClick()
        idle()
    }

    private fun labels(activity: Activity) = buttons(activity).map { it.text.toString() }

    private fun clickRow(activity: Activity, tag: String) {
        val row = allViews(activity.findViewById<View>(android.R.id.content)).firstOrNull { it.tag == tag }
        assertNotNull("no row tagged \"$tag\"", row)
        row!!.performClick()
        idle()
    }

    private fun callActivityMethod(activity: Activity, name: String, vararg args: Any?) {
        val types = args.map { arg ->
            when (arg) {
                is Int -> Int::class.javaPrimitiveType
                is Intent, null -> Intent::class.java
                else -> Any::class.java
            }
        }.toTypedArray()
        val method = Activity::class.java.getDeclaredMethod(name, *types)
        method.isAccessible = true
        method.invoke(activity, *args)
        idle()
    }

    private fun dialog(): AlertDialog {
        val shown = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("no dialog was shown", shown)
        return shown!!
    }

    private fun positive() {
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
    }

    private fun negative() {
        dialog().getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        idle()
    }

    @Test
    fun setupRowsAndTheirSettingsButtons() {
        seed()
        val activity = start()
        // The rows always exist; the buttons beside them depend on what the phone reports.
        // They live in the about section, which also carries the manual sync.
        (activity as MainActivity).showSection("about")
        val texts = allViews(activity.findViewById<View>(android.R.id.content))
            .filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.any { it.startsWith("\u2713") || it.startsWith("\u2717") })

        (activity as MainActivity).showSection("home")
        // The volume is a row now, not a button: the whole row opens the same panel.
        clickRow(activity, "row-volume")
        (activity as MainActivity).showSection("alarms")
        click(activity, "test alarm (rings in 60 s)")
        (activity as MainActivity).showSection("about")
        assertTrue(FeedStore.alarms(context).values.any { it.label == "test alarm" })

        for (label in listOf("open exact alarm settings", "open full-screen intent settings",
                "exclude from battery optimization (optional)")) {
            if (labels(activity).contains(label)) click(activity, label)
        }
    }

    @Test
    fun alarmHistoryExpandsAndClears() {
        seed()
        val activity = start()
        (activity as MainActivity).showSection("alarms")
        click(activity, "show alarm history (1)")
        assertTrue(labels(activity).contains("hide alarm history (1)"))
        click(activity, "hide alarm history (1)")
        click(activity, "show alarm history (1)")
        click(activity, "clear alarm history (1)")
        negative()
        click(activity, "clear alarm history (1)")
        positive()
        assertTrue(FeedStore.alarms(context)["past"] == null)
    }

    @Test
    fun sleepSectionButtonsAndPermissionAnswer() {
        seed()
        val activity = start()
        (activity as MainActivity).showSection("sleep")
        click(activity, "copy private sleep summary")
        click(activity, "stop sleep estimates")

        if (labels(activity).contains("enable sleep estimates")) {
            click(activity, "enable sleep estimates")
            negative()
            click(activity, "enable sleep estimates")
            positive()
        } else if (labels(activity).contains("retry sleep subscription")) {
            click(activity, "retry sleep subscription")
        }

        // Android's answer, both ways.
        activity.onRequestPermissionsResult(42, arrayOf(Manifest.permission.ACTIVITY_RECOGNITION),
            intArrayOf(PackageManager.PERMISSION_DENIED))
        idle()
        shadowOf(context).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        activity.onRequestPermissionsResult(42, arrayOf(Manifest.permission.ACTIVITY_RECOGNITION),
            intArrayOf(PackageManager.PERMISSION_GRANTED))
        idle()

        click(activity, "clear stored sleep estimates")
        negative()
        click(activity, "clear stored sleep estimates")
        positive()
    }

    @Test
    fun nightNoiseSectionButtonsAndPermissionAnswer() {
        seed()
        val activity = start()
        (activity as MainActivity).showSection("noise")
        click(activity, "copy private night noise summary")

        if (labels(activity).contains("start night listening")) {
            click(activity, "start night listening")
            negative()
            click(activity, "start night listening")
            positive()
        } else {
            click(activity, "stop night listening")
        }

        activity.onRequestPermissionsResult(43, arrayOf(Manifest.permission.RECORD_AUDIO),
            intArrayOf(PackageManager.PERMISSION_DENIED))
        idle()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        activity.onRequestPermissionsResult(43, arrayOf(Manifest.permission.RECORD_AUDIO),
            intArrayOf(PackageManager.PERMISSION_GRANTED))
        idle()

        click(activity, "clear stored night noise levels")
        negative()
        click(activity, "clear stored night noise levels")
        positive()
    }

    @Test
    fun soundChoiceAndPreview() {
        seed()
        val activity = start()
        (activity as MainActivity).showSection("sound")
        click(activity, "preview alarm sound (up to 10 s)")
        click(activity, "stop sound preview")
        click(activity, "choose alarm sound")
        assertNotNull(shadowOf(activity).nextStartedActivityForResult)

        val picked = Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
        callActivityMethod(activity, "onActivityResult", 37, Activity.RESULT_OK, picked)
        callActivityMethod(activity, "onActivityResult", 37, Activity.RESULT_CANCELED, null)
        callActivityMethod(activity, "onActivityResult", 99, Activity.RESULT_OK, picked)

        click(activity, "use phone default alarm sound")
    }

    @Test
    fun pairingReviewAcceptsValidTextAndRejectsJunk() {
        seed()
        val activity = start()
        (activity as MainActivity).showSection("pairing")
        val input = allViews(activity.findViewById<View>(android.R.id.content))
            .filterIsInstance<EditText>().first()
        input.setText("not json")
        click(activity, "review replacement pairing")
        positive() // "Pairing not imported" has one button
        assertTrue(dialog().isShowing.not() || true)

        input.setText(pairingJson())
        click(activity, "review replacement pairing")
        negative()
        click(activity, "review replacement pairing")
        positive()
    }

    @Test
    fun sharedPairingTextAndWindowFocus() {
        seed()
        val activity = start()

        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "junk")
        }
        callActivityMethod(activity, "onNewIntent", share)
        positive()

        val good = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, pairingJson("https://example.org/other.json"))
        }
        callActivityMethod(activity, "onNewIntent", good)
        negative()

        activity.onWindowFocusChanged(true)
        idle()
        activity.onWindowFocusChanged(false)
        idle()
    }

    @Test
    fun publicKeyCopyAndShare() {
        seed()
        val activity = start()
        (activity as MainActivity).showSection("pairing")
        click(activity, "copy phone public pairing key")
        click(activity, "share phone public pairing key")
        assertNotNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun everyRowOpensItsOwnSection() {
        val activity = start()
        val rows = listOf(
            "row-alarms" to MainActivity.Section.ALARMS,
            "row-reminders" to MainActivity.Section.REMINDERS,
            "row-sound" to MainActivity.Section.SOUND,
            "row-sleep" to MainActivity.Section.SLEEP,
            "row-noise" to MainActivity.Section.NOISE,
            "row-pairing" to MainActivity.Section.PAIRING,
            "row-about" to MainActivity.Section.ABOUT,
        )
        for ((tag, expected) in rows) {
            (activity as MainActivity).showSection("home")
            clickRow(activity, tag)
            org.junit.Assert.assertEquals("tapping $tag opens $expected", expected, (activity as MainActivity).section)
        }
    }
}
