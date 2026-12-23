package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import selfhostedchecks.Check
import selfhostedchecks.CheckResult
import selfhostedchecks.HttpClientFactory
import java.io.IOException
import java.net.URI
import java.net.URL
import java.nio.channels.UnresolvedAddressException

class NodeInfoCheck(private val client: HttpClient) : Check {
    override val name: String = "nodeinfo_2_0"

    private companion object {
        const val NODEINFO_20_REL = "http://nodeinfo.diaspora.software/ns/schema/2.0"
    }

    override suspend fun run(target: URL): CheckResult {
        val base = target.toString().trimEnd('/')
        return try {
            val discoveryResponse = client.get("$base/.well-known/nodeinfo")
            if (discoveryResponse.status.value != 200) {
                return CheckResult.Fail("nodeinfo discovery returned ${discoveryResponse.status.value}")
            }
            val nodeinfoUrl = run {
                val discovery = try {
                    HttpClientFactory.json.parseToJsonElement(discoveryResponse.bodyAsText())
                } catch (e: SerializationException) {
                    return CheckResult.Fail("nodeinfo discovery is not valid JSON: ${e.message}")
                } catch (e: StackOverflowError) {
                    return CheckResult.Fail("nodeinfo discovery JSON is nested too deeply to parse safely")
                }
                val discoveryObject = discovery as? JsonObject
                    ?: return CheckResult.Fail("nodeinfo discovery is not a JSON object")
                val links = discoveryObject["links"] as? JsonArray
                    ?: return CheckResult.Fail("nodeinfo discovery has no valid links array")
                val link20 = links.mapNotNull { it as? JsonObject }.firstOrNull {
                    it.requiredString("rel") == NODEINFO_20_REL
                }
                if (link20 == null) {
                    return CheckResult.Fail("nodeinfo discovery has no NodeInfo 2.0 link")
                }
                val href = link20.requiredString("href")
                    ?: return CheckResult.Fail("nodeinfo discovery href must be a non-empty string")
                validatedHttpsUrl(href, target.host)
                    ?: return CheckResult.Fail("nodeinfo discovery href must be an absolute HTTPS URL on the target host")
            }

            val response = client.get(nodeinfoUrl)
            if (response.status.value != 200) {
                return CheckResult.Fail("nodeinfo 2.0 returned ${response.status.value}")
            }
            val parsed = try {
                HttpClientFactory.json.parseToJsonElement(response.bodyAsText()) as? JsonObject
            } catch (e: SerializationException) {
                return CheckResult.Fail("nodeinfo response is not valid JSON: ${e.message}")
            } catch (e: StackOverflowError) {
                return CheckResult.Fail("nodeinfo response JSON is nested too deeply to parse safely")
            } ?: return CheckResult.Fail("nodeinfo response is not a JSON object")

            val validationError = validateNodeInfo20(parsed)
            if (validationError != null) {
                return CheckResult.Fail(validationError)
            }
            val software = (parsed["software"] as JsonObject).requiredString("name")
            CheckResult.Pass("nodeinfo 2.0 OK, software=$software")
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

private fun validatedHttpsUrl(value: String, targetHost: String): String? = try {
    val uri = URI(value)
    val valid = uri.scheme.equals("https", ignoreCase = true) &&
        !uri.host.isNullOrBlank() &&
        uri.host.equals(targetHost, ignoreCase = true) &&
        uri.userInfo == null
    if (valid) {
        "https" + value.substring(uri.scheme.length)
    } else {
        null
    }
} catch (_: Exception) {
    null
}
