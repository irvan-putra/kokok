package com.vanipy.kokok

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * A TLS server on the loopback address, for tests that exercise code which fetches over HTTPS.
 *
 * The certificate is a test-only self-signed one for 127.0.0.1 with the IP in its subject
 * alternative name, in `src/test/resources/testfeed.p12`. The test trusts that certificate and only
 * that certificate; the production trust store is untouched, so a shipped build still refuses
 * anything it cannot verify. Nothing here contacts an external host.
 */
class TestTlsServer(private val handler: (requestLine: String, headers: Map<String, String>) -> Reply) :
    AutoCloseable {

    data class Reply(val code: Int, val headers: Map<String, String> = emptyMap(), val body: String = "")

    private val socket: SSLServerSocket
    private val originalFactory: SSLSocketFactory? = HttpsURLConnection.getDefaultSSLSocketFactory()

    /** The last failure on the server side of the socket, so a test can say why rather than guess. */
    @Volatile var lastError: Exception? = null

    init {
        socket = serverContext().serverSocketFactory
            .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val thread = Thread {
            while (true) {
                val accepted = try { socket.accept() } catch (e: Exception) { break }
                try {
                    accepted.use { conn ->
                        (conn as SSLSocket).startHandshake()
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
                            302 -> "302 Found"
                            304 -> "304 Not Modified"
                            404 -> "404 Not Found"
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
                    // a client that fails mid-handshake is that client's business
                    lastError = e
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        trustOnlyTheTestCertificate()
    }

    val port: Int get() = socket.localPort
    fun url(path: String = "/feed"): String = "https://127.0.0.1:$port$path"

    override fun close() {
        try { socket.close() } catch (e: Exception) {}
        originalFactory?.let { HttpsURLConnection.setDefaultSSLSocketFactory(it) }
    }

    companion object {
        private const val STORE = "kokoktest"
        private val KEYSTORE = File("src/test/resources/testfeed.p12")

        fun fixture(name: String): String =
            String(Files.readAllBytes(Paths.get("src/test/resources/$name")), Charsets.UTF_8)

        private fun keyStore(): KeyStore {
            val store = KeyStore.getInstance("PKCS12")
            KEYSTORE.inputStream().use { store.load(it, STORE.toCharArray()) }
            return store
        }

        private fun serverContext(): SSLContext {
            val store = keyStore()
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(store, STORE.toCharArray())
            return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, SecureRandom()) }
        }

        private fun trustOnlyTheTestCertificate() {
            val cert = keyStore().getCertificate("testfeed") as X509Certificate
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    require(chain != null && chain.isNotEmpty() && chain[0] == cert) {
                        "a certificate that is not the test's own was presented"
                    }
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(cert)
            }), SecureRandom())
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.socketFactory)
        }
    }
}
