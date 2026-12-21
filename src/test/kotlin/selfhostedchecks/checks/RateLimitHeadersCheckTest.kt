package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import selfhostedchecks.CheckResult
import java.io.IOException
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertTrue

class RateLimitHeadersCheckTest {

    private fun clientWith(
        headers: Headers,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): HttpClient {
        val engine = MockEngine {
            respond(content = "", status = status, headers = headers)
        }
        return HttpClient(engine) { expectSuccess = false }
    }

    @Test
    fun `pass and report values when both headers present`() = runTest {
        val headers = Headers.build {
            append("X-RateLimit-Limit", "300")
            append("X-RateLimit-Remaining", "299")
        }
        val result = RateLimitHeadersCheck(clientWith(headers))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
        assertTrue(result.message.contains("limit=300"), result.message)
        assertTrue(result.message.contains("remaining=299"), result.message)
    }

    @Test
    fun `warn when only one header present`() = runTest {
        val headers = Headers.build { append("X-RateLimit-Limit", "300") }
        val result = RateLimitHeadersCheck(clientWith(headers))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Warn, "expected Warn, got $result")
        assertTrue(result.message.contains("non-fatal"), result.message)
    }

    @Test
    fun `warn when no rate-limit headers present`() = runTest {
        val result = RateLimitHeadersCheck(clientWith(Headers.Empty))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Warn, "expected Warn, got $result")
        assertTrue(result.message.contains("non-fatal"), result.message)
    }

    @Test
    fun `fail when endpoint returns 404 without rate-limit headers`() = runTest {
        val result = RateLimitHeadersCheck(clientWith(Headers.Empty, HttpStatusCode.NotFound))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("404"), result.message)
    }

    @Test
    fun `fail when endpoint returns 500 without rate-limit headers`() = runTest {
        val result = RateLimitHeadersCheck(clientWith(Headers.Empty, HttpStatusCode.InternalServerError))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("500"), result.message)
    }

    @Test
    fun `fail when the network request fails`() = runTest {
        val client = HttpClient(MockEngine { throw IOException("offline") }) { expectSuccess = false }
        val result = RateLimitHeadersCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("offline"), result.message)
    }
}
