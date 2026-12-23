package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import selfhostedchecks.CheckResult
import java.io.IOException
import java.net.URL
import java.nio.channels.UnresolvedAddressException
import kotlin.test.Test
import kotlin.test.assertTrue

class InstanceApiCheckTest {

    private fun clientReturning(status: HttpStatusCode, body: String): HttpClient {
        val engine = MockEngine {
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        return HttpClient(engine) { expectSuccess = false }
    }

    @Test
    fun `pass when 200 and required fields present`() = runTest {
        val body = """{"domain":"example.social","title":"Example","version":"4.3.0"}"""
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
        assertTrue(result.message.contains("example.social"), result.message)
        assertTrue(result.message.contains("4.3.0"), result.message)
    }

    @Test
    fun `warn when instance domain differs from target host`() = runTest {
        val body = """{"domain":"different.example","title":"Example","version":"4.3.0"}"""
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Warn, "expected Warn, got $result")
        assertTrue(result.message.contains("split-domain"), result.message)
    }

    @Test
    fun `fail when status is not 200`() = runTest {
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.NotFound, ""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("404"), result.message)
    }

    @Test
    fun `fail when required field missing`() = runTest {
        val body = """{"domain":"example.social","title":"Example"}"""
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("version"), result.message)
    }

    @Test
    fun `fail when response is not a JSON object`() = runTest {
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, """[1,2,3]"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when response contains HTML instead of JSON`() = runTest {
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, "<html>error</html>"))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when response uses non-standard unquoted JSON keys`() = runTest {
        val body = """{domain:"example.social",title:"Example",version:"4.3.0"}"""
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when a required field is null`() = runTest {
        val body = """{"domain":null,"title":"Example","version":"4.3.0"}"""
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when a required field has the wrong type`() = runTest {
        val body = """{"domain":"example.social","title":"Example","version":{"number":"4.3.0"}}"""
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when the network request fails`() = runTest {
        val client = HttpClient(MockEngine { throw IOException("offline") }) { expectSuccess = false }
        val result = InstanceApiCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("offline"), result.message)
    }

    @Test
    fun `fail when the request times out`() = runTest {
        val client = HttpClient(MockEngine {
            throw HttpRequestTimeoutException("https://example.social/api/v2/instance", 1_000)
        }) { expectSuccess = false }
        val result = InstanceApiCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("timeout"), result.message)
    }

    @Test
    fun `fail when DNS throws UnresolvedAddressException`() = runTest {
        val client = HttpClient(MockEngine { throw UnresolvedAddressException() }) { expectSuccess = false }
        val result = InstanceApiCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when production HTTP client receives plain HTTP on the TLS port`() = runTest {
        assertPlainHttpOnTlsPortFails { client, url -> InstanceApiCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives untrusted certificate`() = runTest {
        assertUntrustedCertificateFails { client, url -> InstanceApiCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives expired certificate`() = runTest {
        assertExpiredCertificateFails { client, url -> InstanceApiCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives truncated HTTP response`() = runTest {
        assertTruncatedHttpResponseFails { client, url -> InstanceApiCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives garbage instead of an HTTP response`() = runTest {
        assertGarbageHttpResponseFails { client, url -> InstanceApiCheck(client).run(url) }
    }

    @Test
    fun `fail when JSON is nested too deeply`() = runTest {
        val body = "[".repeat(3_000) + "]".repeat(3_000)
        val result = InstanceApiCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `bad content length is FAIL not ERROR`() = runTest {
        assertBadContentLengthFails { client, target -> InstanceApiCheck(client).run(target) }
    }

    @Test
    fun `bad content type is FAIL not ERROR`() = runTest {
        assertBadContentTypeFails { client, target -> InstanceApiCheck(client).run(target) }
    }

    @Test
    fun `redirect loop is FAIL not ERROR`() = runTest {
        assertRedirectLoopFails { client, target -> InstanceApiCheck(client).run(target) }
    }

    @Test
    fun `invalid redirect location is FAIL not ERROR`() = runTest {
        assertInvalidRedirectLocationFails { client, target -> InstanceApiCheck(client).run(target) }
    }
}
