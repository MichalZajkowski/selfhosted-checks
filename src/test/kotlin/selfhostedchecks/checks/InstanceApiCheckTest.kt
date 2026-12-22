package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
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
    fun `fail when real CIO receives plain HTTP on the TLS port`() = runTest {
        withPlainHttpServer { port ->
            HttpClient(CIO) {
                expectSuccess = false
                install(HttpTimeout) {
                    requestTimeoutMillis = 1_000
                    connectTimeoutMillis = 1_000
                    socketTimeoutMillis = 1_000
                }
            }.use { client ->
                val result = InstanceApiCheck(client).run(URL("https://localhost:$port"))
                assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
            }
        }
    }
}
