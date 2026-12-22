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
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import javax.net.ssl.SSLServerSocket
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Sync against a real HTTPS server on the loopback address, with the repository's own fixtures: the
 * envelope its Python writer produced, the publisher's public keyset, and the phone keyset it was
 * encrypted to. No external host is contacted and nothing here runs in CI but this test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private var server: ServerSocket? = null
    private var lastServerError: Exception? = null
    private var originalFactory: SSLSocketFactory? = null

    private fun fixture(name: String): String =
        String(Files.readAllBytes(Paths.get("src/test/resources/$name")), Charsets.UTF_8)

    private fun serverContext(): SSLContext {
        val store = KeyStore.getInstance("PKCS12")
        File("src/test/resources/testfeed.p12").inputStream().use {
            store.load(it, "kokoktest".toCharArray())
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(store, "kokoktest".toCharArray())
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, null, SecureRandom())
        return ctx
    }

    /** The test trusts the certificate it just generated; production trust is untouched. */
    private fun trustOnlyThisCertificate() {
        val store = KeyStore.getInstance("PKCS12")
        File("src/test/resources/testfeed.p12").inputStream().use {
            store.load(it, "kokoktest".toCharArray())
        }
        val cert = store.getCertificate("testfeed") as X509Certificate
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                require(chain != null && chain.isNotEmpty() && chain[0] == cert) { "unexpected certificate" }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(cert)
        }), SecureRandom())
        originalFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        HttpsURLConnection.setDefaultSSLSocketFactory(ctx.socketFactory)
    }

    /** One response: status, headers, body. A minimal HTTP/1.1 server on a TLS socket. */
    private data class Reply(val code: Int, val headers: Map<String, String> = emptyMap(), val body: String = "")

    private fun serve(handler: (requestLine: String, headers: Map<String, String>) -> Reply): String {
        val socket = serverContext().serverSocketFactory
            .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        server = socket
        val thread = Thread {
            while (true) {
                val accepted = try { socket.accept() } catch (e: Exception) { break }
                try {
                    accepted.use { conn ->
                        (conn as javax.net.ssl.SSLSocket).startHandshake()
                        val reader = conn.getInputStream().bufferedReader()
                        val requestLine = reader.readLine() ?: return@use
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine()
                            if (line.isNullOrEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                        val reply = handler(requestLine, headers)
                        val bytes = reply.body.toByteArray(Charsets.UTF_8)
                        val status = when (reply.code) {
                            200 -> "200 OK"
                            304 -> "304 Not Modified"
                            302 -> "302 Found"
                            500 -> "500 Internal Server Error"
                            else -> "${reply.code} Status"
                        }
                        val head = StringBuilder("HTTP/1.1 $status\r\n")
                        for ((name, value) in reply.headers) head.append("$name: $value\r\n")
                        if (reply.code != 304) head.append("Content-Length: ${bytes.size}\r\n")
                        head.append("Connection: close\r\n\r\n")
                        val out = conn.getOutputStream()
                        out.write(head.toString().toByteArray(Charsets.UTF_8))
                        if (reply.code != 304) out.write(bytes)
                        out.flush()
                    }
                } catch (e: Exception) {
                    lastServerError = e
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        return "https://127.0.0.1:${socket.localPort}/feed"
    }

    @Before
    fun reset() {
        context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit().clear().commit()
        FeedStore.saveAlarms(context, emptyMap())
        with(FeedStore) {
            context.appKeyset = fixture("app-priv.json")
            context.verifyKeyset = fixture("sign-pub.json")
            context.lastAppliedRev = 0
            context.feedEtag = ""
            context.feedLastModified = ""
        }
        trustOnlyThisCertificate()
    }

    @After
    fun stop() {
        try { server?.close() } catch (e: Exception) {}
        server = null
        originalFactory?.let { HttpsURLConnection.setDefaultSSLSocketFactory(it) }
    }

    @Test
    fun thePythonEnvelopeIsAppliedOverHttps() {
        with(FeedStore) { context.feedUrl = serve { _, _ ->
            Reply(200, mapOf("ETag" to "\"rev-1\"", "Last-Modified" to "Mon, 20 Nov 2025 00:00:00 GMT"),
                fixture("envelope.json"))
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
        with(FeedStore) { context.feedUrl = serve { _, _ -> Reply(304) } }
        context.lastAppliedRev = 1
        context.feedEtag = "\"rev-1\""
        val outcome = Sync.fetchAndApply(context)
        assertEquals(0, outcome.scheduled)
        assertTrue(context.lastSyncStatus.contains("unchanged"))
    }

    @Test
    fun aServerErrorIsAFailureNotAnEmptyFeed() {
        with(FeedStore) { context.feedUrl = serve { _, _ -> Reply(500, body = "boom") } }
        try {
            Sync.fetchAndApply(context)
            fail("a 500 must not be treated as an empty feed")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("HTTP 500"))
        }
    }

    @Test
    fun aRedirectIsNotFollowed() {
        with(FeedStore) { context.feedUrl = serve { _, _ -> Reply(302, mapOf("Location" to "https://example.org/elsewhere")) } }
        try {
            Sync.fetchAndApply(context)
            fail("a redirect must not be followed")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("HTTP 302"))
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
            Reply(304)
        } }
        context.lastAppliedRev = 1
        context.feedEtag = "\"rev-1\""
        Sync.fetchAndApply(context)
        assertEquals("\"rev-1\"", seen)
    }
}
