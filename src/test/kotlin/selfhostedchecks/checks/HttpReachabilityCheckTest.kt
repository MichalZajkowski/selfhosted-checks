package selfhostedchecks.checks

import kotlinx.coroutines.test.runTest
import selfhostedchecks.CheckResult
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.net.UnknownHostException
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.net.ssl.SSLSocketFactory
import kotlin.test.Test
import kotlin.test.assertTrue

class HttpReachabilityCheckTest {
    @Test
    fun `pass and close sockets when trusted certificate matches the host`() = runTest {
        val ca = TestCertificateAuthority.create()
        val rawSocket = TrackingSocket()
        TestTlsServer(ca.issue("localhost"), ca, expectHandshakeSuccess = true).use { server ->
            val result = HttpReachabilityCheck(
                sslSocketFactory = ca.clientSocketFactory(),
                socketFactory = { rawSocket },
            ).run(URL("https://localhost:${server.port}"))
            assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
            assertTrue(result.message.contains("TLS "), result.message)
        }
        assertTrue(rawSocket.closed, "raw socket must be closed after a successful handshake")
    }

    @Test
    fun `fail and close sockets when certificate belongs to another host`() = runTest {
        val ca = TestCertificateAuthority.create()
        val rawSocket = TrackingSocket()
        TestTlsServer(ca.issue("wrong.example"), ca).use { server ->
            val result = HttpReachabilityCheck(
                sslSocketFactory = ca.clientSocketFactory(),
                socketFactory = { rawSocket },
            ).run(URL("https://localhost:${server.port}"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
            assertTrue(result.message.contains("localhost"), result.message)
        }
        assertTrue(rawSocket.closed, "raw socket must be closed after a failed handshake")
    }

    @Test
    fun `fail and close raw socket when SSL socket creation fails`() = runTest {
        val ca = TestCertificateAuthority.create()
        val rawSocket = TrackingSocket()
        TestTlsServer(ca.issue("localhost"), ca).use { server ->
            val result = HttpReachabilityCheck(
                sslSocketFactory = FailingSslSocketFactory(),
                socketFactory = { rawSocket },
            ).run(URL("https://localhost:${server.port}"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
            assertTrue(result.message.contains("socket creation failed"), result.message)
        }
        assertTrue(rawSocket.closed, "raw socket must be closed when SSL socket creation fails")
    }

    @Test
    fun `fail when trusted certificate is expired`() = runTest {
        val ca = TestCertificateAuthority.create()
        val expired = ca.issue(
            "localhost",
            notBefore = Instant.now().minus(2, ChronoUnit.DAYS),
            notAfter = Instant.now().minus(1, ChronoUnit.DAYS),
        )
        TestTlsServer(expired, ca).use { server ->
            val result = HttpReachabilityCheck(sslSocketFactory = ca.clientSocketFactory())
                .run(URL("https://localhost:${server.port}"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        }
    }

    @Test
    fun `fail when certificate is signed by an untrusted authority`() = runTest {
        val serverCa = TestCertificateAuthority.create()
        val clientCa = TestCertificateAuthority.create()
        TestTlsServer(serverCa.issue("localhost"), serverCa).use { server ->
            val result = HttpReachabilityCheck(sslSocketFactory = clientCa.clientSocketFactory())
                .run(URL("https://localhost:${server.port}"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        }
    }

    @Test
    fun `fail when plain HTTP answers on the TLS port`() = runTest {
        withPlainHttpServer { port ->
            val result = HttpReachabilityCheck().run(URL("https://localhost:$port"))
            assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        }
    }

    @Test
    fun `fail when TCP connection is refused`() = runTest {
        val result = HttpReachabilityCheck(
            socketFactory = { throw ConnectException("connection refused") },
        ).run(URL("https://localhost:443"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("connection refused"), result.message)
    }

    @Test
    fun `fail with a useful reason when the hostname cannot be resolved`() = runTest {
        val result = HttpReachabilityCheck(
            socketFactory = { throw UnknownHostException("nonexistent.invalid") },
        ).run(URL("https://nonexistent.invalid"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("target address could not be resolved"), result.message)
    }

    @Test
    fun `fail when target uses plain HTTP`() = runTest {
        val result = HttpReachabilityCheck().run(URL("http://localhost"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }
}

private class TrackingSocket : Socket() {
    @Volatile
    var closed: Boolean = false
        private set

    override fun close() {
        closed = true
        super.close()
    }
}

private class FailingSslSocketFactory : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = emptyArray()
    override fun getSupportedCipherSuites(): Array<String> = emptyArray()
    override fun createSocket(): Socket = throw failure()
    override fun createSocket(host: String, port: Int): Socket = throw failure()
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = throw failure()
    override fun createSocket(host: InetAddress, port: Int): Socket = throw failure()
    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = throw failure()

    override fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket = throw failure()

    private fun failure() = IOException("socket creation failed")
}
