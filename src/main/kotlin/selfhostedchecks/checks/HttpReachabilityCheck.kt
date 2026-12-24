package selfhostedchecks.checks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import selfhostedchecks.Check
import selfhostedchecks.CheckResult
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class HttpReachabilityCheck(
    private val sslSocketFactory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    private val socketFactory: () -> Socket = { Socket() },
) : Check {
    override val name: String = "http_reachability_and_tls"

    override suspend fun run(target: URL): CheckResult = withContext(Dispatchers.IO) {
        if (target.protocol != "https") {
            return@withContext CheckResult.Fail("instance URL must use https (got ${target.protocol})")
        }
        val host = target.host
        val port = if (target.port == -1) 443 else target.port
        try {
            socketFactory().use { raw ->
                raw.connect(InetSocketAddress(host, port), 10_000)
                val sslSocket = sslSocketFactory.createSocket(raw, host, port, true) as SSLSocket
                sslSocket.use {
                    it.useClientMode = true
                    it.sslParameters = it.sslParameters.apply {
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
                    it.soTimeout = 10_000
                    it.startHandshake()
                    val protocol = it.session.protocol
                    val cipher = it.session.cipherSuite
                    CheckResult.Pass("TCP $host:$port OK, TLS $protocol / $cipher")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SSLHandshakeException) {
            CheckResult.Fail("TLS certificate or handshake is invalid for $host: ${e.message}")
        } catch (e: SSLException) {
            CheckResult.Fail("TLS handshake failed for $host:$port: ${e.message}")
        } catch (e: UnknownHostException) {
            CheckResult.Fail("target address could not be resolved: $host")
        } catch (e: IOException) {
            CheckResult.Fail("connection or TLS handshake failed for $host:$port: ${e.message}")
        } catch (e: Exception) {
            CheckResult.Error("unexpected TLS check failure for $host:$port: ${e.message}", e)
        }
    }
}
