package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import selfhostedchecks.CheckResult
import java.io.IOException
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertTrue

class PeersCheckTest {

    private fun clientReturning(status: HttpStatusCode, body: String = ""): HttpClient {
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
    fun `pass and report size when 200 with a JSON array`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.OK, """["a.social","b.social","c.social"]"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
        assertTrue(result.message.contains("size=3"), result.message)
    }

    @Test
    fun `warn when peers endpoint is restricted`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.Forbidden))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Warn, "expected Warn, got $result")
        assertTrue(result.message.contains("403"), result.message)
    }

    @Test
    fun `warn when peers endpoint is disabled`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.NotFound))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Warn, "expected Warn, got $result")
        assertTrue(result.message.contains("404"), result.message)
    }

    @Test
    fun `fail when 200 but response is not a JSON array`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.OK, """{"peers":"nope"}"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("array"), result.message)
    }

    @Test
    fun `fail when response is malformed JSON`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.OK, """["a.social""""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when peers array contains non-string elements`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.OK, """[1,null,{}]"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when peers array contains a blank domain`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.OK, """[""]"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail on unexpected server error`() = runTest {
        val result = PeersCheck(clientReturning(HttpStatusCode.InternalServerError))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("500"), result.message)
    }

    @Test
    fun `fail when the network request fails`() = runTest {
        val client = HttpClient(MockEngine { throw IOException("offline") }) { expectSuccess = false }
        val result = PeersCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("offline"), result.message)
    }
}
