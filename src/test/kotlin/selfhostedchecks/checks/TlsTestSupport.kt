package selfhostedchecks.checks

import io.ktor.client.HttpClient
import selfhostedchecks.CheckResult
import selfhostedchecks.HttpClientFactory
import java.net.URL
import kotlin.test.assertTrue

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

private val certificateSerial = AtomicLong(1)

internal data class IssuedCertificate(
    val certificate: X509Certificate,
    val privateKey: PrivateKey,
)

internal class TestCertificateAuthority private constructor(
    val certificate: X509Certificate,
    private val privateKey: PrivateKey,
) {
    fun clientSocketFactory(): SSLSocketFactory = sslContext().socketFactory

    fun sslContext(): SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager()), null)
    }

    fun trustManager(): javax.net.ssl.TrustManager {
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("test-ca", certificate)
        }
        return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }.trustManagers[0]
    }

    fun issue(
        host: String,
        notBefore: Instant = Instant.now().minus(1, ChronoUnit.HOURS),
        notAfter: Instant = Instant.now().plus(1, ChronoUnit.HOURS),
    ): IssuedCertificate {
        val keyPair = newKeyPair()
        val issuer = X500Name.getInstance(certificate.subjectX500Principal.encoded)
        val publicKey = SubjectPublicKeyInfo.getInstance(keyPair.public.encoded)
        val builder = X509v3CertificateBuilder(
            issuer,
            nextSerial(),
            Date.from(notBefore),
            Date.from(notAfter),
            X500Name("CN=$host"),
            publicKey,
        )
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
            .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
            .addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(GeneralName(GeneralName.dNSName, host)),
            )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(privateKey)
        val issued = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        return IssuedCertificate(issued, keyPair.private)
    }

    companion object {
        fun create(): TestCertificateAuthority {
            val keyPair = newKeyPair()
            val subject = X500Name("CN=selfhosted-checks test CA")
            val builder = X509v3CertificateBuilder(
                subject,
                nextSerial(),
                Date.from(Instant.now().minus(1, ChronoUnit.DAYS)),
                Date.from(Instant.now().plus(1, ChronoUnit.DAYS)),
                subject,
                SubjectPublicKeyInfo.getInstance(keyPair.public.encoded),
            ).addExtension(Extension.basicConstraints, true, BasicConstraints(true))
                .addExtension(
                    Extension.keyUsage,
                    true,
                    KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign),
                )
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
            val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            return TestCertificateAuthority(certificate, keyPair.private)
        }
    }
}

internal class TestTlsServer(
    issued: IssuedCertificate,
    certificateAuthority: TestCertificateAuthority,
    private val expectHandshakeSuccess: Boolean = false,
) : AutoCloseable {
    private val serverSocket: SSLServerSocket
    private val worker: Thread
    @Volatile
    private var acceptFailure: Throwable? = null
    @Volatile
    private var handshakeFailure: Throwable? = null
    val port: Int

    init {
        val password = "test-password".toCharArray()
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry(
                "server",
                issued.privateKey,
                password,
                arrayOf(issued.certificate, certificateAuthority.certificate),
            )
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, password)
        }
        val context = SSLContext.getInstance("TLS").apply {
            init(keyManagers.keyManagers, null, null)
        }
        serverSocket = context.serverSocketFactory.createServerSocket(
            0,
            1,
            InetAddress.getByName("localhost"),
        ) as SSLServerSocket
        port = serverSocket.localPort
        worker = thread(isDaemon = true, name = "test-tls-server") {
            try {
                serverSocket.accept().use { socket ->
                    (socket as SSLSocket).soTimeout = 5_000
                    val failure = runCatching { socket.startHandshake() }.exceptionOrNull()
                    if (expectHandshakeSuccess && failure != null) {
                        handshakeFailure = failure
                    }
                }
            } catch (e: Exception) {
                if (!serverSocket.isClosed) {
                    acceptFailure = e
                }
            }
        }
    }

    override fun close() {
        serverSocket.close()
        worker.join(2_000)
        check(!worker.isAlive) { "TLS test server did not stop" }
        acceptFailure?.let { throw IllegalStateException("TLS test server accept failed", it) }
        if (expectHandshakeSuccess && handshakeFailure != null) {
            throw IllegalStateException("TLS test server handshake failed", handshakeFailure)
        }
    }
}

internal suspend fun withPlainHttpServer(block: suspend (Int) -> Unit) {
    ServerSocket(0, 1, InetAddress.getByName("localhost")).use { server ->
        var workerFailure: Throwable? = null
        val worker = thread(isDaemon = true, name = "test-plain-http-server") {
            try {
                server.accept().use { socket ->
                    socket.getOutputStream().apply {
                        val crlf = "${13.toChar()}${10.toChar()}"
                        val response = "HTTP/1.1 400 Bad Request" + crlf +
                            "Content-Length: 0" + crlf + crlf
                        write(response.toByteArray())
                        flush()
                    }
                }
            } catch (e: Exception) {
                if (!server.isClosed) {
                    workerFailure = e
                }
            }
        }
        try {
            block(server.localPort)
        } finally {
            server.close()
            worker.join(2_000)
            check(!worker.isAlive) { "plain HTTP test server did not stop" }
            workerFailure?.let { throw IllegalStateException("plain HTTP test server failed", it) }
        }
    }
}

/**
 * Runs one check against a local server that answers plain HTTP on the
 * requested HTTPS port. Every HTTP check must report Fail, never Error.
 */
internal suspend fun assertPlainHttpOnTlsPortFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    withPlainHttpServer { port ->
        HttpClientFactory.create().use { client ->
            val result = runCheck(client, URL("https://localhost:$port"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        }
    }
}

private fun newTlsServerSocket(
    issued: IssuedCertificate,
    certificateAuthority: TestCertificateAuthority,
    tlsProtocol: String? = null,
): SSLServerSocket {
    val password = "test-password".toCharArray()
    val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null, null)
        setKeyEntry(
            "server",
            issued.privateKey,
            password,
            arrayOf(issued.certificate, certificateAuthority.certificate),
        )
    }
    val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
        init(keyStore, password)
    }
    val context = SSLContext.getInstance("TLS").apply {
        init(keyManagers.keyManagers, null, null)
    }
    return (context.serverSocketFactory.createServerSocket(
        0,
        1,
        InetAddress.getByName("localhost"),
    ) as SSLServerSocket).apply {
        if (tlsProtocol != null) {
            enabledProtocols = arrayOf(tlsProtocol)
        }
    }
}

internal suspend fun withRawTlsHttpResponse(
    certificateAuthority: TestCertificateAuthority,
    issued: IssuedCertificate,
    response: ByteArray,
    tlsProtocol: String? = null,
    allowHandshakeFailure: Boolean = false,
    maxConnections: Int = 1,
    block: suspend (Int) -> Unit,
) {
    newTlsServerSocket(issued, certificateAuthority, tlsProtocol).use { server ->
        var workerFailure: Throwable? = null
        val worker = thread(isDaemon = true, name = "test-raw-tls-http-server") {
            repeat(maxConnections) {
                if (server.isClosed) {
                    return@repeat
                }
                try {
                    server.accept().use { rawSocket ->
                        val socket = rawSocket as SSLSocket
                        socket.soTimeout = 1_000
                        try {
                            socket.startHandshake()
                            socket.getInputStream().read(ByteArray(4096))
                            socket.getOutputStream().apply {
                                write(response)
                                flush()
                            }
                        } catch (e: java.io.IOException) {
                            if (!allowHandshakeFailure) {
                                throw e
                            }
                        }
                    }
                } catch (e: java.net.SocketException) {
                    if (!server.isClosed) {
                        workerFailure = e
                    }
                } catch (e: Exception) {
                    if (!server.isClosed) {
                        workerFailure = e
                    }
                }
            }
        }
        try {
            block(server.localPort)
        } finally {
            server.close()
            worker.join(3_000)
            check(!worker.isAlive) { "raw TLS HTTP test server did not stop" }
            workerFailure?.let { throw IllegalStateException("raw TLS HTTP test server failed", it) }
        }
    }
}

private fun malformedResponse(raw: String): ByteArray = raw.replace("\n", "\r\n").toByteArray()

/** A malformed response header is a target failure, never an internal ERROR. */
internal suspend fun assertMalformedHeaderFails(
    response: ByteArray,
    maxConnections: Int = 1,
    expectedMessage: String? = null,
    runCheck: suspend (HttpClient, URL) -> CheckResult,
) {
    val certificateAuthority = TestCertificateAuthority.create()
    val issued = certificateAuthority.issue("localhost")
    withRawTlsHttpResponse(certificateAuthority, issued, response, maxConnections = maxConnections) { port ->
        HttpClientFactory.create(certificateAuthority.sslContext()).use { client ->
            val result = runCheck(client, URL("https://localhost:$port"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
            if (expectedMessage != null) {
                assertTrue(
                    result.message.contains(expectedMessage),
                    "expected '$expectedMessage' in the failure, got $result",
                )
            }
        }
    }
}

internal suspend fun assertBadContentLengthFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    assertMalformedHeaderFails(
        malformedResponse("HTTP/1.1 200 OK\nContent-Length: abc\n\n{}"),
        runCheck = runCheck,
    )
}

internal suspend fun assertBadContentTypeFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    assertMalformedHeaderFails(
        malformedResponse("HTTP/1.1 200 OK\nContent-Type: ;;;\nContent-Length: 2\n\n{}"),
        runCheck = runCheck,
    )
}

internal suspend fun assertRedirectLoopFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    assertMalformedHeaderFails(
        malformedResponse("HTTP/1.1 301 Moved\nLocation: /loop\nContent-Length: 0\n\n"),
        maxConnections = 25,
        expectedMessage = "invalid redirect response",
        runCheck = runCheck,
    )
}

internal suspend fun assertInvalidRedirectLocationFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    val locations = listOf(
        "https://[::1",
        "https://localhost:99999/path",
        "https://localhost/%zz",
        "://",
        "https://bad_host/path",
    )
    for (location in locations) {
        assertMalformedHeaderFails(
            malformedResponse("HTTP/1.1 301 Moved\nLocation: $location\nContent-Length: 0\n\n"),
            maxConnections = 25,
            expectedMessage = "invalid redirect response",
            runCheck = runCheck,
        )
    }
}

/** A closed local port gives a real connection failure without external network access. */
internal suspend fun assertConnectionRefusedFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    val port = ServerSocket(0, 1, InetAddress.getByName("localhost")).use { it.localPort }
    HttpClientFactory.create().use { client ->
        val result = runCheck(client, URL("https://localhost:$port"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(
            !result.message.endsWith("null") && result.message.length > "request failed: ".length,
            "expected a concrete connection failure reason, got $result",
        )
    }
}

private fun restrictedHttpClient(context: SSLContext? = null): HttpClient = HttpClientFactory.create(context)

private fun assertCertificateFailure(result: CheckResult) {
    assertTrue(
        result is CheckResult.Fail && result.message.contains("certificate", ignoreCase = true),
        "expected a certificate-specific Fail, got $result",
    )
}

private fun certificateProbeResponse(): ByteArray =
    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}".toByteArray()

internal suspend fun assertUntrustedCertificateFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    val certificateAuthority = TestCertificateAuthority.create()
    withRawTlsHttpResponse(
        certificateAuthority,
        certificateAuthority.issue("localhost"),
        certificateProbeResponse(),
        allowHandshakeFailure = true,
    ) { port ->
        restrictedHttpClient().use { client ->
            val result = runCheck(client, URL("https://localhost:$port"))
            assertCertificateFailure(result)
        }
    }
}

internal suspend fun assertExpiredCertificateFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    val certificateAuthority = TestCertificateAuthority.create()
    val expired = certificateAuthority.issue(
        "localhost",
        notBefore = Instant.now().minus(2, ChronoUnit.DAYS),
        notAfter = Instant.now().minus(1, ChronoUnit.DAYS),
    )
    withRawTlsHttpResponse(
        certificateAuthority,
        expired,
        certificateProbeResponse(),
        allowHandshakeFailure = true,
    ) { port ->
        restrictedHttpClient(certificateAuthority.sslContext()).use { client ->
            val result = runCheck(client, URL("https://localhost:$port"))
            assertCertificateFailure(result)
        }
    }
}

internal suspend fun assertTruncatedHttpResponseFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    val certificateAuthority = TestCertificateAuthority.create()
    withRawTlsHttpResponse(
        certificateAuthority,
        certificateAuthority.issue("localhost"),
        "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{\"x\":".toByteArray(),
    ) { port ->
        restrictedHttpClient(certificateAuthority.sslContext()).use { client ->
            val result = runCheck(client, URL("https://localhost:$port"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        }
    }
}

internal suspend fun assertGarbageHttpResponseFails(runCheck: suspend (HttpClient, URL) -> CheckResult) {
    val certificateAuthority = TestCertificateAuthority.create()
    withRawTlsHttpResponse(
        certificateAuthority,
        certificateAuthority.issue("localhost"),
        "GARBAGE\r\n\r\n".toByteArray(),
    ) { port ->
        restrictedHttpClient(certificateAuthority.sslContext()).use { client ->
            val result = runCheck(client, URL("https://localhost:$port"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        }
    }
}

private fun newKeyPair() = KeyPairGenerator.getInstance("RSA").apply {
    initialize(2_048)
}.generateKeyPair()

private fun nextSerial() = BigInteger.valueOf(certificateSerial.getAndIncrement())
