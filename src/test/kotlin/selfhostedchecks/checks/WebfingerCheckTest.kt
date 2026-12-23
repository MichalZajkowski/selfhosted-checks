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

    private fun instanceActorJrd(subject: String): String =
        """{"subject":"$subject","aliases":["https://example.social/actor"],"links":[""" +
            """{"rel":"http://webfinger.net/rel/profile-page","type":"text/html","href":"https://example.social/about/more"},""" +
            """{"rel":"self","type":"application/activity+json","href":"https://example.social/actor"}]}"""

    @Test
    fun `pass when the instance actor is named mastodon internal`() = runTest {
        // Servers installed from Mastodon 4.1.0 onwards name the instance actor
        // mastodon.internal instead of the domain.
        val body = instanceActorJrd("acct:mastodon.internal@example.social")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `pass when a new server uses a separate account domain`() = runTest {
        // WEB_DOMAIN=social.example.org, LOCAL_DOMAIN=accounts.example.org.
        val body = instanceActorJrd("acct:mastodon.internal@accounts.example.org")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://social.example.org"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `pass when the instance actor subject uses a foreign domain`() = runTest {
        // The subject domain is deliberately not compared with the target:
        // Mastodon would normally return 404 for a wrong resource domain, and
        // a legitimate split-domain account domain is unknown to this client.
        val body = instanceActorJrd("acct:mastodon.internal@unrelated.example")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `pass when a legacy server uses a separate account domain`() = runTest {
        // Older installs name the instance actor after the account domain.
        val body = instanceActorJrd("acct:accounts.example.org@accounts.example.org")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://social.example.org"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `fail when the instance actor subject has an empty domain`() = runTest {
        val body = instanceActorJrd("acct:mastodon.internal@")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("subject"), result.message)
    }

    @Test
    fun `fail when the subject has no acct scheme`() = runTest {
        val body = instanceActorJrd("mastodon.internal@example.social")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when a split domain server returns a regular account`() = runTest {
        val body = instanceActorJrd("acct:alice@accounts.example.org")
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://social.example.org"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("subject"), result.message)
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

    @Test
    fun `fail when production HTTP client receives plain HTTP on the TLS port`() = runTest {
        assertPlainHttpOnTlsPortFails { client, url -> WebfingerCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives untrusted certificate`() = runTest {
        assertUntrustedCertificateFails { client, url -> WebfingerCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives expired certificate`() = runTest {
        assertExpiredCertificateFails { client, url -> WebfingerCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives truncated HTTP response`() = runTest {
        assertTruncatedHttpResponseFails { client, url -> WebfingerCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives garbage instead of an HTTP response`() = runTest {
        assertGarbageHttpResponseFails { client, url -> WebfingerCheck(client).run(url) }
    }

    @Test
    fun `fail when JSON is nested too deeply`() = runTest {
        val body = "[".repeat(3_000) + "]".repeat(3_000)
        val result = WebfingerCheck(clientReturning(HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `bad content length is FAIL not ERROR`() = runTest {
        assertBadContentLengthFails { client, target -> WebfingerCheck(client).run(target) }
    }

    @Test
    fun `bad content type is FAIL not ERROR`() = runTest {
        assertBadContentTypeFails { client, target -> WebfingerCheck(client).run(target) }
    }

    @Test
    fun `redirect loop is FAIL not ERROR`() = runTest {
        assertRedirectLoopFails { client, target -> WebfingerCheck(client).run(target) }
    }

    @Test
    fun `invalid redirect location is FAIL not ERROR`() = runTest {
        assertInvalidRedirectLocationFails { client, target -> WebfingerCheck(client).run(target) }
    }
}
