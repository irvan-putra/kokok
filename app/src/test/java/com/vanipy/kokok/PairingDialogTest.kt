package com.vanipy.kokok

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastSyncStatus
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The pairing dialog end to end on a JVM: a share carries a configuration, the review appears, and
 * "Trust publisher and sync" saves it and then attempts the first sync. The first sync here fails,
 * which is the point - a saved pairing whose first fetch fails has to say so rather than look done.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PairingDialogTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
    }

    @Test
    fun trustingAPublisherSavesItAndReportsTheFirstSyncHonestly() {
        // a host that refuses immediately, so the test never waits on a network timeout
        val config = """{"feedUrl":"https://127.0.0.1:1/feed.json","verifyKeyset":${
            TestTlsServer.fixture("sign-pub.json")
        }}"""
        val share = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, config)
        val activity = Robolectric.buildActivity(MainActivity::class.java, share)
            .create().start().resume().visible().get()

        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the review has to appear for a shared configuration", dialog)
        val shown = (dialog as android.app.AlertDialog).findViewById<android.widget.TextView>(android.R.id.message)?.text?.toString()
        assertTrue("the review, not a parse refusal, has to appear; it said: " + shown,
            shown == null || !shown.contains("Invalid") )
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        dialog!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline && context.feedUrl.isEmpty()) Thread.sleep(50)
        assertTrue("the pairing has to be saved", context.feedUrl.startsWith("https://127.0.0.1:1/"))

        while (System.currentTimeMillis() < deadline && !context.lastSyncStatus.contains("first sync failed")) {
            Thread.sleep(50)
        }
        assertTrue(
            "a failed first sync has to be said, got: " + context.lastSyncStatus,
            context.lastSyncStatus.startsWith("paired; first sync failed"),
        )
    }

    @Test
    fun aPairingThatCannotBeSavedIsExplained() {
        val config = """{"feedUrl":"https://127.0.0.1:1/feed.json","verifyKeyset":${
            TestTlsServer.fixture("sign-pub.json")
        }}"""
        val share = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, config)
        val activity = Robolectric.buildActivity(MainActivity::class.java, share)
            .create().start().resume().visible().get()
        activity.installPairing = { _, _ -> false }

        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        dialog!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()

        val deadline = System.currentTimeMillis() + 10_000
        var toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        while (System.currentTimeMillis() < deadline && toast != "Pairing could not be saved") {
            Thread.sleep(50)
            // the explanation is posted to the UI thread, so the looper has to be allowed to run
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        }
        assertTrue("a pairing that was not saved has to be said, got: " + toast,
            toast == "Pairing could not be saved")
        assertTrue("and nothing is left paired", context.feedUrl.isEmpty())
    }

    @Test
    fun aFirstSyncThatSucceedsIsNotReportedAsAFailure() {
        // The other side of the same arm: the first sync answers without throwing, so the screen
        // must not claim it failed. The seam stands in for the feed server, so nothing here needs
        // TLS or a signed feed to be about the branch it is testing.
        val config = """{"feedUrl":"https://127.0.0.1:1/feed.json","verifyKeyset":${
            TestTlsServer.fixture("sign-pub.json")
        }}"""
        val share = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, config)
        // The seam goes in before the activity exists: creating it from a share intent starts the
        // pairing path, and a seam installed afterwards would leave the real sync running first.
        val ran = java.util.concurrent.atomic.AtomicBoolean(false)
        val originalFirstSync = MainActivity.firstSync
        MainActivity.firstSync = { ran.set(true) }
        try {
        val activity = Robolectric.buildActivity(MainActivity::class.java, share)
            .create().start().resume().visible().get()
        activity.installPairing = { _, _ -> true }

        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the review has to appear for a shared configuration", dialog)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        dialog!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()

        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !ran.get()) Thread.sleep(50)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertTrue("the first sync has to be attempted", ran.get())
        assertTrue("a sync that did not throw is not a failure, got: " + context.lastSyncStatus,
            !context.lastSyncStatus.startsWith("paired; first sync failed"))
        } finally {
            MainActivity.firstSync = originalFirstSync
        }
    }
}
