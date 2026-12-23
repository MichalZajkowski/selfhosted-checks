package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import selfhostedchecks.Check
import selfhostedchecks.CheckResult
import selfhostedchecks.HttpClientFactory
import java.io.IOException
import java.net.URL
import java.nio.channels.UnresolvedAddressException

class InstanceApiCheck(private val client: HttpClient) : Check {
    override val name: String = "instance_api_v2"

    override suspend fun run(target: URL): CheckResult {
        val url = "${target.toString().trimEnd('/')}/api/v2/instance"
        return try {
            val response = client.get(url)
            if (response.status.value != 200) {
                return CheckResult.Fail("expected 200 from /api/v2/instance, got ${response.status.value}")
            }
            val parsed = try {
                HttpClientFactory.json.parseToJsonElement(response.bodyAsText())
            } catch (e: SerializationException) {
                return CheckResult.Fail("instance response is not valid JSON: ${e.message}")
            } catch (e: StackOverflowError) {
                return CheckResult.Fail("instance response JSON is nested too deeply to parse safely")
            }
            if (parsed !is JsonObject) {
                return CheckResult.Fail("response is not a JSON object")
            }
            val domain = parsed.requiredString("domain")
            val title = parsed.requiredString("title")
            val version = parsed.requiredString("version")
            if (domain == null || title == null || version == null) {
                return CheckResult.Fail("required non-empty string fields: domain, title, version")
            }
            if (domain != target.host.lowercase().trimEnd('.')) {
                return CheckResult.Warn("domain=$domain differs from target host=${target.host}; this may be a valid split-domain configuration")
            }
            CheckResult.Pass("domain=$domain version=$version")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            CheckResult.Fail("request failed: ${e.requestFailureMessage()}")
        } catch (e: UnresolvedAddressException) {
            CheckResult.Fail("request failed: target address could not be resolved")
        } catch (e: Exception) {
            requestFailure(e)
        }
    }
}
