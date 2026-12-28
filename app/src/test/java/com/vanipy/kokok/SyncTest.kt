package com.vanipy.kokok

import android.content.Context
import com.vanipy.kokok.FeedStore.appKeyset
import com.vanipy.kokok.FeedStore.feedEtag
import com.vanipy.kokok.FeedStore.feedLastModified
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastAppliedRev
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Sync against a real HTTPS server on the loopback address, serving the repository's own fixtures:
 * the envelope its Python writer produced, the publisher's public keyset, and the phone keyset it
 * was encrypted to. No external host is contacted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private var server: TestTlsServer? = null

    private fun serve(handler: (String, Map<String, String>) -> TestTlsServer.Reply): String {
        val started = TestTlsServer(handler)
        server = started
        return started.url()
    }

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
            context.lastAppliedRev = 0
            context.feedEtag = ""
            context.feedLastModified = ""
        }
    }

    @After
    fun stop() {
        server?.close()
        server = null
    }

    @Test
    fun thePythonEnvelopeIsAppliedOverHttps() {
        with(FeedStore) { context.feedUrl = serve { _, _ ->
            TestTlsServer.Reply(200,
                mapOf("ETag" to "\"rev-1\"", "Last-Modified" to "Mon, 20 Nov 2025 00:00:00 GMT"),
                TestTlsServer.fixture("envelope.json"))
        } }
        val outcome = Sync.fetchAndApply(context)
        assertEquals(1, outcome.rev)
        // The fixture's alarm is a year old: a past-due alarm rings immediately rather than being
        // parked for a time that has gone.
        assertEquals(1, outcome.rangNow)
        assertTrue(FeedStore.alarms(context).containsKey("t-0001"))
        assertTrue(context.lastSyncStatus.contains("rang immediately"))
        assertEquals("\"rev-1\"", context.feedEtag)
        assertEquals(1L, context.lastAppliedRev)
    }

    @Test
    fun anUnchangedFeedCostsNothingAndSaysSo() {
        with(FeedStore) { context.feedUrl = serve { _, _ -> TestTlsServer.Reply(304) } }
        context.lastAppliedRev = 1
        context.feedEtag = "\"rev-1\""
        val outcome = Sync.fetchAndApply(context)
        assertEquals(0, outcome.scheduled)
        assertTrue(context.lastSyncStatus.contains("unchanged"))
    }

    @Test
    fun aServerErrorIsAFailureNotAnEmptyFeed() {
        with(FeedStore) { context.feedUrl = serve { _, _ -> TestTlsServer.Reply(500, body = "boom") } }
        try {
            Sync.fetchAndApply(context)
            fail("a 500 must not be treated as an empty feed")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("HTTP 500"))
        }
    }

    @Test
    fun aRedirectIsNotFollowed() {
        with(FeedStore) { context.feedUrl = serve { _, _ ->
            TestTlsServer.Reply(302, mapOf("Location" to "https://example.org/elsewhere"))
        } }
        try {
            Sync.fetchAndApply(context)
            fail("a redirect must not be followed")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("HTTP 302"))
        }
    }

    @Test
    fun aShippedBuildRefusesTheLoopbackHostAsWell() {
        val original = Sync.debugBuild
        // A release build has no synthetic host: the loopback a debug build may read is refused
        // before any connection, exactly like any other plain-http address.
        Sync.debugBuild = false
        try {
            with(FeedStore) { context.feedUrl = "http://10.0.2.2/feed" }
            try {
                Sync.fetchAndApply(context)
                fail("a shipped build reads https only")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("https"))
            }
        } finally {
            Sync.debugBuild = original
        }
    }

    @Test
    fun aPlainHttpUrlIsRefusedBeforeAnyConnection() {
        with(FeedStore) { context.feedUrl = "http://example.org/feed" }
        try {
            Sync.fetchAndApply(context)
            fail("http must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("https"))
        }
    }

    @Test
    fun theConditionalHeaderGoesOutWhenAFeedWasApplied() {
        var seen: String? = null
        with(FeedStore) { context.feedUrl = serve { _, headers ->
            seen = headers["if-none-match"]
            TestTlsServer.Reply(304)
        } }
        context.lastAppliedRev = 1
        context.feedEtag = "\"rev-1\""
        Sync.fetchAndApply(context)
        assertEquals("\"rev-1\"", seen)
    }

    @Test
    fun aFutureAlarmIsParkedWithTheSystemScheduler() {
        // The shipped fixture's only alarm is a year old, so it rings immediately and never reaches
        // the scheduled branch. This envelope carries one at a fixed far-future instant, so the
        // committed fixture cannot quietly turn into a past-due alarm as the years pass: the branch
        // that stores it and hands it to the AlarmManager is what a normal feed does every time.
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv-scheduled.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub-scheduled.json")
            context.feedUrl = serve { _, _ -> TestTlsServer.Reply(200, body = TestTlsServer.fixture("envelope-scheduled.json")) }
        }
        val outcome = Sync.fetchAndApply(context)
        assertEquals(1, outcome.scheduled)
        assertEquals(0, outcome.rangNow)
        assertTrue("the scheduled alarm is stored", FeedStore.alarms(context).containsKey("s-0001"))
        assertTrue(
            "and handed to the system scheduler",
            shadowOf(context.getSystemService(android.app.AlarmManager::class.java)).scheduledAlarms
                .any { it.operation != null },
        )
    }

    @Test
    fun aReminderTheFeedNoLongerCarriesIsReportedAsRemoved() {
        // One reminder in the store that this feed does not carry: the sync has to remove it and
        // say so, rather than leaving it firing for ever.
        ReminderStore.saveDefs(context, mapOf(
            "stale" to ReminderModel.Reminder("stale", "old reminder", 9, 0, emptySet(), 5, false),
        ))
        with(FeedStore) { context.feedUrl = serve { _, _ ->
            TestTlsServer.Reply(200, mapOf("ETag" to "\"rev-1\""), TestTlsServer.fixture("envelope.json"))
        } }

        Sync.fetchAndApply(context)

        assertTrue(
            "a reminder the feed dropped has to be named in the status, got: " + context.lastSyncStatus,
            context.lastSyncStatus.contains("removed"),
        )
        assertFalse("and it must be gone from the store", ReminderStore.defs(context).containsKey("stale"))
    }
}
