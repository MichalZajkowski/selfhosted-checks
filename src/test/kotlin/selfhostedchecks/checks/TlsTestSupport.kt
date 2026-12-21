package selfhostedchecks.checks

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
    fun clientSocketFactory(): SSLSocketFactory {
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("test-ca", certificate)
        }
        val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }
        return SSLContext.getInstance("TLS").apply {
            init(null, trustManagers.trustManagers, null)
        }.socketFactory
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
                    // Only negative tests may intentionally fail the server handshake.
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

private fun newKeyPair() = KeyPairGenerator.getInstance("RSA").apply {
    initialize(2_048)
}.generateKeyPair()

private fun nextSerial() = BigInteger.valueOf(certificateSerial.getAndIncrement())
