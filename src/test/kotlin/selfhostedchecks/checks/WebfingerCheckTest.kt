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

class WebfingerCheckTest {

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
    fun `pass when 200 with matching JRD subject`() = runTest {
        val engine = MockEngine { request ->
            val resource = request.url.parameters["resource"] ?: error("missing resource")
            respond(
                content = """{"subject":"$resource","links":[]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) { expectSuccess = false }
        val result = WebfingerCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
        assertTrue(result.message.contains("JRD"), result.message)
    }

    @Test
    fun `pass when target host uses uppercase and server returns lowercase subject`() = runTest {
        val engine = MockEngine { request ->
            val resource = request.url.parameters["resource"] ?: error("missing resource")
            assertTrue(resource.endsWith("@example.social"), resource)
            respond(
                content = """{"subject":"$resource","links":[]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) { expectSuccess = false }
        val result = WebfingerCheck(client).run(URL("https://EXAMPLE.SOCIAL"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `fail when 200 but JRD missing subject`() = runTest {
        val body = """{"links":[]}"""
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("subject"), result.message)
    }

    @Test
    fun `fail when JRD subject is null`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, """{"subject":null,"links":[]}"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when JRD subject is blank`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, """{"subject":"","links":[]}"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when JRD subject has the wrong type`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, """{"subject":{},"links":[]}"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when JRD subject does not match the queried resource`() = runTest {
        val body = """{"subject":"acct:alice@example.social","links":[]}"""
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when 404 for instance actor`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.NotFound))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("instance actor"), result.message)
    }

    @Test
    fun `fail when 410 for instance actor`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.Gone))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("instance actor"), result.message)
    }

    @Test
    fun `fail on unexpected status`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.InternalServerError))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("500"), result.message)
    }

    @Test
    fun `fail when the network request fails`() = runTest {
        val client = HttpClient(MockEngine { throw IOException("offline") }) { expectSuccess = false }
        val result = WebfingerCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("offline"), result.message)
    }

    @Test
    fun `fail when a 200 response contains malformed JSON`() = runTest {
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, """{"subject":"""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("valid JSON"), result.message)
    }
}
