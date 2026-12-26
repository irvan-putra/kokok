package com.vanipy.kokok

import android.app.job.TestJobParameters
import android.os.UserManager
import com.vanipy.kokok.FeedStore.appKeyset
import com.vanipy.kokok.FeedStore.feedUrl
import com.vanipy.kokok.FeedStore.lastAppliedRev
import com.vanipy.kokok.FeedStore.lastSyncStatus
import com.vanipy.kokok.FeedStore.verifyKeyset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowJobService

/**
 * The sync job as JobScheduler runs it: it refuses while the phone is locked, does nothing without a
 * pairing, and asks to be rescheduled rather than pretending when the fetch fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncJobServiceTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val userManager get() = shadowOf(context.getSystemService(UserManager::class.java))

    private val originalWork = SyncJobService.work

    @Before
    fun reset() {
        // Inline: the job's work then reads the state this test wrote, on the thread that wrote
        // it, so the URL it fetches is the URL the test set. On a phone this is a real thread.
        SyncJobService.work = java.util.concurrent.Executor { it.run() }
        userManager.setUserUnlocked(true)
        context.getSharedPreferences("feed", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
    }

    @org.junit.After
    fun restoreWork() {
        SyncJobService.work = originalWork
    }

    private fun service() = Robolectric.buildService(SyncJobService::class.java).create()

    @Test
    fun aLockedPhoneIsNotSyncedAtAll() {
        userManager.setUserUnlocked(false)
        val built = service()
        assertFalse(built.get().onStartJob(TestJobParameters(41)))
        built.destroy()
    }

    @Test
    fun withoutAPairingTheJobFinishesWithoutDoingAnything() {
        val built = service()
        assertTrue(built.get().onStartJob(TestJobParameters(41)))
        Thread.sleep(400)
        assertTrue((shadowOf(built.get()) as ShadowJobService).isJobFinished)
        built.destroy()
    }

    @Test
    fun aJobThatCanReachTheFeedAppliesIt() {
        // Every other test here reaches only the job's failure paths, and a call that throws
        // leaves no probe behind, so the fetch itself reads as never executed. This one lets it
        // complete against the repository's own fixtures on the loopback address.
        val server = TestTlsServer { _, _ ->
            TestTlsServer.Reply(200, mapOf("ETag" to "\"rev-1\""), TestTlsServer.fixture("envelope.json"))
        }
        try {
            with(FeedStore) {
                context.appKeyset = TestTlsServer.fixture("app-priv.json")
                context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
                context.feedUrl = server.url()
            }
            val built = service()
            assertTrue(built.get().onStartJob(TestJobParameters(41)))
            // Not "it did not crash": the alarm the served envelope carries, and the revision it
            // was written at. A different feed reaching the job would fail here.
            assertTrue("the job must apply the feed it can reach",
                FeedStore.alarms(context).containsKey("t-0001"))
            assertEquals(1L, context.lastAppliedRev)
            built.destroy()
        } finally {
            server.close()
        }
    }

    @Test
    fun aFailedFetchAsksToBeRescheduledAndSaysSo() {
        with(FeedStore) {
            context.appKeyset = TestTlsServer.fixture("app-priv.json")
            context.verifyKeyset = TestTlsServer.fixture("sign-pub.json")
            context.feedUrl = "https://127.0.0.1:1/feed" // nothing listens there
        }
        val built = service()
        // The job reads the URL from its own context. If that context does not see what this test
        // set, the fetch never happens and the reschedule it asserts comes from somewhere else.
        assertEquals("https://127.0.0.1:1/feed", with(FeedStore) { built.get().feedUrl })
        assertTrue(built.get().onStartJob(TestJobParameters(41)))
        Thread.sleep(900)
        val shadow = shadowOf(built.get()) as ShadowJobService
        assertTrue(shadow.isJobFinished)
        assertTrue(shadow.isRescheduleNeeded)
        assertTrue(context.lastSyncStatus.startsWith("sync failed"))
        assertTrue(built.get().onStopJob(TestJobParameters(41)))
        built.destroy()
    }
}
