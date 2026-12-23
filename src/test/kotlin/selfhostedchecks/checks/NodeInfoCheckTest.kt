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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NodeInfoCheckTest {
    private val jsonHeaders =
        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private val discoveryLinks = """
        {"links":[{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.0","href":"https://example.social/nodeinfo/2.0"}]}
    """.trimIndent()

    private val validNodeInfo = """{"version":"2.0","software":{"name":"mastodon","version":"5.0.4"},"protocols":["activitypub"],"services":{"outbound":[],"inbound":[]},"usage":{"users":{"total":10,"activeMonth":5,"activeHalfyear":7},"localPosts":20,"localComments":4},"openRegistrations":true,"metadata":{}}"""

    private fun client(
        discoveryStatus: HttpStatusCode,
        discoveryBody: String,
        nodeinfoStatus: HttpStatusCode,
        nodeinfoBody: String,
    ): HttpClient {
        val engine = MockEngine { request ->
            if (request.url.encodedPath.contains("well-known")) {
                respond(discoveryBody, discoveryStatus, jsonHeaders)
            } else {
                respond(nodeinfoBody, nodeinfoStatus, jsonHeaders)
            }
        }
        return HttpClient(engine) { expectSuccess = false }
    }

    private fun assertDocumentFails(document: String) = runTest {
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discoveryLinks, HttpStatusCode.OK, document))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `pass via discovery when nodeinfo 2_0 conforms`() = runTest {
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discoveryLinks, HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
        assertTrue(result.message.contains("mastodon"), result.message)
    }

    @Test
    fun `pass when discovery uses uppercase HTTPS scheme`() = runTest {
        val discovery = discoveryLinks.replace("\"href\":\"https://", "\"href\":\"HTTPS://")
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discovery, HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `use only the exact nodeinfo 2_0 relation`() = runTest {
        val discovery = """{"links":[{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.0.evil","href":"https://example.social/wrong"},{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.0","href":"https://example.social/nodeinfo/2.0"}]}"""
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/.well-known/nodeinfo" -> respond(discovery, HttpStatusCode.OK, jsonHeaders)
                "/wrong" -> respond("{}", HttpStatusCode.OK, jsonHeaders)
                else -> respond(validNodeInfo, HttpStatusCode.OK, jsonHeaders)
            }
        }
        val client = HttpClient(engine) { expectSuccess = false }
        val result = NodeInfoCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `preserve percent encoding in the discovery href`() = runTest {
        val discovery = """{"links":[{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.0","href":"https://example.social/nodeinfo/%2F?x=1%262"}]}"""
        var requestedUrl = ""
        val engine = MockEngine { request ->
            if (request.url.encodedPath.contains("well-known")) {
                respond(discovery, HttpStatusCode.OK, jsonHeaders)
            } else {
                requestedUrl = request.url.toString()
                respond(validNodeInfo, HttpStatusCode.OK, jsonHeaders)
            }
        }
        val client = HttpClient(engine) { expectSuccess = false }
        val result = NodeInfoCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
        assertEquals("https://example.social/nodeinfo/%2F?x=1%262", requestedUrl)
    }

    @Test
    fun `fail when discovery points to a different host`() = runTest {
        val discovery = discoveryLinks.replace("https://example.social", "https://nodeinfo.example.net")
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discovery, HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("target host"), result.message)
    }

    @Test
    fun `fail when discovery is missing`() = runTest {
        val result = NodeInfoCheck(client(HttpStatusCode.NotFound, "", HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("discovery returned 404"), result.message)
    }

    @Test
    fun `fail when discovery has no nodeinfo 2_0 link`() = runTest {
        val discovery = """{"links":[{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.1","href":"https://example.social/nodeinfo/2.1"}]}"""
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discovery, HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("no NodeInfo 2.0 link"), result.message)
    }

    @Test
    fun `fail when nodeinfo version is not 2_0`() = assertDocumentFails(
        validNodeInfo.replace("\"version\":\"2.0\"", "\"version\":\"2.1\""),
    )

    @Test
    fun `fail when software name is missing`() = assertDocumentFails(
        validNodeInfo.replace(
            "\"software\":{\"name\":\"mastodon\",\"version\":\"5.0.4\"}",
            "\"software\":{\"version\":\"5.0.4\"}",
        ),
    )

    @Test
    fun `fail when software name has the wrong type`() = assertDocumentFails(
        validNodeInfo.replace("\"name\":\"mastodon\"", "\"name\":{}"),
    )

    @Test
    fun `fail when software name does not match the schema pattern`() = assertDocumentFails(
        validNodeInfo.replace("\"name\":\"mastodon\"", "\"name\":\"Mastodon\""),
    )

    @Test
    fun `fail when software version is missing`() = assertDocumentFails(
        validNodeInfo.replace(
            "\"software\":{\"name\":\"mastodon\",\"version\":\"5.0.4\"}",
            "\"software\":{\"name\":\"mastodon\"}",
        ),
    )

    @Test
    fun `fail when protocols is empty`() = assertDocumentFails(
        validNodeInfo.replace("\"protocols\":[\"activitypub\"]", "\"protocols\":[]"),
    )

    @Test
    fun `fail when protocols contains an unsupported value`() = assertDocumentFails(
        validNodeInfo.replace("\"protocols\":[\"activitypub\"]", "\"protocols\":[\"matrix\"]"),
    )

    @Test
    fun `fail when services inbound is missing`() = assertDocumentFails(
        validNodeInfo.replace(
            "\"services\":{\"outbound\":[],\"inbound\":[]}",
            "\"services\":{\"outbound\":[]}",
        ),
    )

    @Test
    fun `fail when services contains an unsupported value`() = assertDocumentFails(
        validNodeInfo.replace("\"inbound\":[]", "\"inbound\":[\"invalid\"]"),
    )

    @Test
    fun `fail when openRegistrations is not a boolean`() = assertDocumentFails(
        validNodeInfo.replace("\"openRegistrations\":true", "\"openRegistrations\":\"true\""),
    )

    @Test
    fun `fail when usage users is missing`() = assertDocumentFails(
        validNodeInfo.replace(
            "\"usage\":{\"users\":{\"total\":10,\"activeMonth\":5,\"activeHalfyear\":7},\"localPosts\":20,\"localComments\":4}",
            "\"usage\":{\"localPosts\":20,\"localComments\":4}",
        ),
    )

    @Test
    fun `fail when a user counter is negative`() = assertDocumentFails(
        validNodeInfo.replace("\"total\":10", "\"total\":-1"),
    )

    @Test
    fun `fail when localPosts is negative`() = assertDocumentFails(
        validNodeInfo.replace("\"localPosts\":20", "\"localPosts\":-1"),
    )

    @Test
    fun `fail when required metadata is missing`() = assertDocumentFails(
        validNodeInfo.replace(",\"metadata\":{}}", "}"),
    )

    @Test
    fun `fail when the document has an additional root field`() = assertDocumentFails(
        validNodeInfo.removeSuffix("}") + ",\"extra\":true}",
    )

    @Test
    fun `pass when valid counters exceed Int MAX_VALUE`() = runTest {
        val document = validNodeInfo
            .replace("\"total\":10", "\"total\":2147483648")
            .replace("\"localPosts\":20", "\"localPosts\":9223372036854775808")
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discoveryLinks, HttpStatusCode.OK, document))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Pass, "expected Pass, got $result")
    }

    @Test
    fun `fail when nodeinfo endpoint returns non-200`() = runTest {
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discoveryLinks, HttpStatusCode.InternalServerError, ""))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("500"), result.message)
    }

    @Test
    fun `fail when discovery contains HTML instead of JSON`() = runTest {
        val result = NodeInfoCheck(client(HttpStatusCode.OK, "<html>error</html>", HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when discovery href is not an HTTP URL`() = runTest {
        val discovery = """{"links":[{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.0","href":"file:///tmp/nodeinfo"}]}"""
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discovery, HttpStatusCode.OK, "{}"))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("href"), result.message)
    }

    @Test
    fun `fail when discovery href downgrades to plain HTTP`() = runTest {
        val discovery = """{"links":[{"rel":"http://nodeinfo.diaspora.software/ns/schema/2.0","href":"http://example.social/nodeinfo/2.0"}]}"""
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discovery, HttpStatusCode.OK, "{}"))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("HTTPS"), result.message)
    }

    @Test
    fun `fail when nodeinfo document is malformed JSON`() = assertDocumentFails("""{"version":""")

    @Test
    fun `fail when the network request fails`() = runTest {
        val client = HttpClient(MockEngine { throw IOException("offline") }) { expectSuccess = false }
        val result = NodeInfoCheck(client).run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
        assertTrue(result.message.contains("offline"), result.message)
    }

    @Test
    fun `fail when production HTTP client receives plain HTTP on the TLS port`() = runTest {
        assertPlainHttpOnTlsPortFails { client, url -> NodeInfoCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives untrusted certificate`() = runTest {
        assertUntrustedCertificateFails { client, url -> NodeInfoCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives expired certificate`() = runTest {
        assertExpiredCertificateFails { client, url -> NodeInfoCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives truncated HTTP response`() = runTest {
        assertTruncatedHttpResponseFails { client, url -> NodeInfoCheck(client).run(url) }
    }

    @Test
    fun `fail when production HTTP client receives garbage instead of an HTTP response`() = runTest {
        assertGarbageHttpResponseFails { client, url -> NodeInfoCheck(client).run(url) }
    }

    @Test
    fun `fail when discovery JSON is nested too deeply`() = runTest {
        val body = "[".repeat(3_000) + "]".repeat(3_000)
        val result = NodeInfoCheck(client(HttpStatusCode.OK, body, HttpStatusCode.OK, validNodeInfo))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `fail when document JSON is nested too deeply`() = runTest {
        val body = "[".repeat(3_000) + "]".repeat(3_000)
        val result = NodeInfoCheck(client(HttpStatusCode.OK, discoveryLinks, HttpStatusCode.OK, body))
            .run(URL("https://example.social"))
        assertTrue(result is CheckResult.Fail, "expected Fail, got $result")
    }

    @Test
    fun `bad content length is FAIL not ERROR`() = runTest {
        assertBadContentLengthFails { client, target -> NodeInfoCheck(client).run(target) }
    }

    @Test
    fun `bad content type is FAIL not ERROR`() = runTest {
        assertBadContentTypeFails { client, target -> NodeInfoCheck(client).run(target) }
    }

    @Test
    fun `redirect loop is FAIL not ERROR`() = runTest {
        assertRedirectLoopFails { client, target -> NodeInfoCheck(client).run(target) }
    }

    @Test
    fun `invalid redirect location is FAIL not ERROR`() = runTest {
        assertInvalidRedirectLocationFails { client, target -> NodeInfoCheck(client).run(target) }
    }
}
