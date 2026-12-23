package selfhostedchecks.checks

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import selfhostedchecks.CheckResult
import selfhostedchecks.HttpClientFactory
import java.net.URL
import kotlin.test.assertTrue

class TlsSupportTest {
    private suspend fun assertWebfingerPassesWithTlsProtocol(protocol: String) {
        val certificateAuthority = TestCertificateAuthority.create()
        val issued = certificateAuthority.issue("localhost")
        val body = "{\"subject\":\"acct:mastodon.internal@localhost\",\"links\":[]}"
        val response = (
            "HTTP/1.1 200 OK\nContent-Type: application/jrd+json\n" +
                "Content-Length: ${body.toByteArray().size}\n\n$body"
            ).replace("\n", "\r\n").toByteArray()
        withRawTlsHttpResponse(
            certificateAuthority,
            issued,
            response,
            tlsProtocol = protocol,
        ) { port ->
            HttpClientFactory.create(certificateAuthority.sslContext()).use { client ->
                val result = WebfingerCheck(client).run(URL("https://localhost:$port"))
                assertTrue(result is CheckResult.Pass, "expected Pass for $protocol, got $result")
            }
        }
    }

    @Test
    fun `production HTTP client supports TLS 1_3-only servers`() = runTest {
        assertWebfingerPassesWithTlsProtocol("TLSv1.3")
    }

    @Test
    fun `production HTTP client supports TLS 1_2-only servers`() = runTest {
        assertWebfingerPassesWithTlsProtocol("TLSv1.2")
    }
}
