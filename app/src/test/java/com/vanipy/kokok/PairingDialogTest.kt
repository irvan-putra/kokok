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
}
