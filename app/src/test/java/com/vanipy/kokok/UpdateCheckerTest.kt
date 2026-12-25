package com.vanipy.kokok

import android.app.DownloadManager
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The update check against a local HTTPS server: a newer release, the same version, a server that
 * refuses, and a release with no APK in it. The download is handed to the system's DownloadManager,
 * which this records rather than performs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCheckerTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private var server: TestTlsServer? = null

    private fun releases(json: String, code: Int = 200): String {
        val started = TestTlsServer { _, _ -> TestTlsServer.Reply(code, body = json) }
        server = started
        return started.url("/releases")
    }

    private fun payload(tag: String, vararg assets: String): String =
        """{"tag_name":"$tag","assets":[${assets.joinToString(",")}]}"""

    private fun asset(name: String, url: String = "https://example.org/kokok.apk") =
        """{"name":"$name","browser_download_url":"$url"}"""

    @After
    fun stop() {
        server?.close()
        server = null
    }

    @Test
    fun aNewerReleaseWithAnApkIsOffered() {
        val url = releases(payload("v0.2.0", asset("kokok-0.2.0.apk"), asset("notes.txt")))
        val update = UpdateChecker.check("0.1.0", url)
        assertNotNull(update)
        assertEquals("0.2.0", update!!.version)
        assertEquals("https://example.org/kokok.apk", update.apkUrl)
    }

    @Test
    fun theSameVersionIsNotAnUpdate() {
        val url = releases(payload("v0.1.0", asset("kokok-0.1.0.apk")))
        assertNull(UpdateChecker.check("0.1.0", url))
    }

    @Test
    fun aReleaseWithoutAnApkIsNotOffered() {
        val url = releases(payload("v0.2.0", asset("notes.txt"), asset("checksums.txt")))
        assertNull(UpdateChecker.check("0.1.0", url))
    }

    @Test
    fun aServerThatRefusesIsNotAnUpdate() {
        val url = releases("""{"message":"rate limited"}""", code = 500)
        assertNull(UpdateChecker.check("0.1.0", url))
    }

    @Test
    fun theDownloadIsHandedToTheSystemAndNotInstalledSilently() {
        val update = UpdateChecker.Update("0.2.0", "https://example.org/kokok-0.2.0.apk")
        UpdateChecker.downloadAndPromptInstall(context, update)
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        assertEquals(1, shadowOf(manager).requestCount)
        assertTrue(shadowOf(manager).getRequest(0).toString().isNotEmpty())
    }
}
