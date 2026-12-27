package com.vanipy.kokok

import android.content.Context
import com.vanipy.kokok.FeedStore.appKeyset
import com.vanipy.kokok.FeedStore.feedEtag
import com.vanipy.kokok.FeedStore.feedLastModified
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastAppliedRev
import com.vanipy.kokok.FeedStore.lastSyncAt
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * The edges of the store and of a sync: an empty store reading its defaults, a corrupt alarm record,
 * a feed that cancels what it omits, a host that sends no ETag, and the one plain-http address a
 * debug build accepts for the emulator's synthetic tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedStoreEdgesTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private var server: TestTlsServer? = null

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun stop() {
        server?.close()
        server = null
    }

    @Test
    fun theAlarmGuardStillReadsTheOlderObjectFormat() {
        // 0.5.1 wrote id -> time pairs into this preference. The times were dropped, but the
        // ids are what stops a cleared alarm from ringing again, so the old shape still counts.
        val prefs = context.getSharedPreferences("feed", Context.MODE_PRIVATE)
        prefs.edit().putString("alarmTombstones", "{\"cleared-a\":1700000000000,\"cleared-b\":1700000060000}").commit()
        try {
            assertEquals(setOf("cleared-a", "cleared-b"), FeedStore.alarmGuard(context))
        } finally {
            prefs.edit().remove("alarmTombstones").commit()
        }
    }

    @Test
    fun alarmTombstonesOfNeitherShapeReadAsNoGuard() {
        // A truncated or hand-edited value is not a guard and not a crash: nothing was cleared.
        val prefs = context.getSharedPreferences("feed", Context.MODE_PRIVATE)
        prefs.edit().putString("alarmTombstones", "not a guard").commit()
        try {
            assertTrue("an unreadable guard clears nothing", FeedStore.alarmGuard(context).isEmpty())
        } finally {
            prefs.edit().remove("alarmTombstones").commit()
        }
    }

    @Test
    fun theAlarmGuardReadsTheArrayOfIdsItWritesItself() {
        // The current shape is a bare array of ids. Reading it back has to work without going
        // through the older object branch, or a cleared alarm rings again after a restart.
        val prefs = context.getSharedPreferences("feed", Context.MODE_PRIVATE)
        prefs.edit().putString("alarmTombstones", "[\"cleared-a\",\"cleared-b\"]").commit()
        try {
            assertEquals(setOf("cleared-a", "cleared-b"), FeedStore.alarmGuard(context))
        } finally {
            prefs.edit().remove("alarmTombstones").commit()
        }
    }

    @Test
    fun anEmptyStoreAnswersWithItsDefaults() {
        assertEquals("", context.feedUrl)
        assertEquals("", context.lastSyncStatus)
        assertEquals("", context.feedEtag)
        assertEquals("", context.feedLastModified)
        assertEquals(0L, context.lastAppliedRev)
        assertEquals(0L, context.lastSyncAt)
        assertTrue(FeedStore.alarms(context).isEmpty())
    }

    @Test
    fun aCorruptAlarmRecordIsRefusedRatherThanQuietlyEmptied() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit()
            .putString("alarms", "not a json object").commit()
        // A malformed record is refused loudly. This records what the app actually does: nothing in
        // it writes malformed JSON here, so this guards a damaged file and fails closed.
        try {
            FeedStore.alarms(context)
            org.junit.Assert.fail("a malformed alarm record must not read as an empty set")
        } catch (e: org.json.JSONException) {
            assertEquals("not a json object", context.getSharedPreferences("feed", Context.MODE_PRIVATE)
                .getString("alarms", ""))
        }
    }

    @Test
    fun anAlarmSurvivesTheRoundTripThroughStorage() {
        val alarm = FeedStore.StoredAlarm("a", "wake", 1_700_000_000_000L, 7, "scheduled", local = true)
        FeedStore.saveAlarms(context, mapOf("a" to alarm))
        val read = FeedStore.alarms(context)["a"]!!
        assertEquals(alarm.label, read.label)
        assertEquals(alarm.atMillis, read.atMillis)
        assertEquals(alarm.snooze, read.snooze)
        assertEquals(alarm.status, read.status)
        assertTrue(read.local)
    }

    @Test
    fun aFeedThatOmitsAnAlarmCancelsIt() {
        val started = TestTlsServer { _, _ ->
            TestTlsServer.Reply(200, emptyMap(), TestTlsServer.fixture("envelope.json"))
        }
        server = started
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
            context.lastAppliedRev = 0
            context.feedUrl = started.url()
        }
        FeedStore.saveAlarms(context, mapOf(
            "old" to FeedStore.StoredAlarm("old", "from the last feed", 1_800_000_000_000L, 7, "scheduled")))
        val outcome = Sync.fetchAndApply(context)
        assertEquals(1, outcome.rev)
        assertFalse(FeedStore.alarms(context).containsKey("old"))
    }

    @Test
    fun aHostWithNoEtagStillAppliesTheFeedAndStoresAnEmptyOne() {
        val started = TestTlsServer { _, _ ->
            TestTlsServer.Reply(200, mapOf("Last-Modified" to "Mon, 20 Nov 2025 00:00:00 GMT"),
                TestTlsServer.fixture("envelope.json"))
        }
        server = started
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
            context.lastAppliedRev = 0
            context.feedUrl = started.url()
        }
        Sync.fetchAndApply(context)
        assertEquals("", context.feedEtag)
        assertEquals("Mon, 20 Nov 2025 00:00:00 GMT", context.feedLastModified)
    }

    @Test
    fun aDebugBuildAcceptsTheEmulatorLoopbackAndStillFailsLikeAnyUnreachableHost() {
        with(FeedStore) { context.feedUrl = "http://10.0.2.2:1/feed" }
        try {
            Sync.fetchAndApply(context)
            org.junit.Assert.fail("nothing listens there, so this must fail")
        } catch (e: IOException) {
            assertTrue(e is java.net.ConnectException || e.message != null)
        }
    }

    @Test
    fun aPlainHttpUrlOutsideTheSyntheticHostIsStillRefused() {
        with(FeedStore) { context.feedUrl = "http://example.org/feed" }
        try {
            Sync.fetchAndApply(context)
            org.junit.Assert.fail("plain http must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("https"))
        }
    }
}
