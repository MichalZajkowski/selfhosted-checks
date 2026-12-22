package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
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

class WebfingerCheck(private val client: HttpClient) : Check {
    override val name: String = "webfinger"

    override suspend fun run(target: URL): CheckResult {
        val host = target.host.lowercase().trimEnd('.')
        val probeAccount = "acct:nonexistent-probe-${System.currentTimeMillis()}@$host"
        val url = "${target.toString().trimEnd('/')}/.well-known/webfinger"
        return try {
            val response = client.get(url) {
                parameter("resource", probeAccount)
            }
            val code = response.status.value
            // 404 or 410 is valid for a non-existent account and confirms a live
            // endpoint. A 200 response must contain JRD with the matching subject.
            when {
                code == 200 -> {
                    val body = response.bodyAsText()
                    val parsed = try {
                        HttpClientFactory.json.parseToJsonElement(body)
                    } catch (e: SerializationException) {
                        return CheckResult.Fail("webfinger response is not valid JSON: ${e.message}")
                    }
                    if (parsed is JsonObject && parsed.requiredString("subject") == probeAccount) {
                        CheckResult.Pass("200 OK with matching JRD subject")
                    } else {
                        CheckResult.Fail("200 response has a missing, invalid, or mismatched JRD subject")
                    }
                }
                code == 404 || code == 410 -> {
                    CheckResult.Warn("endpoint returned $code for an unknown account; this does not prove that WebFinger discovery is available")
                }
                else -> CheckResult.Fail("unexpected status $code from webfinger endpoint")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            CheckResult.Fail("request failed: ${e.message}")
        } catch (e: UnresolvedAddressException) {
            CheckResult.Fail("request failed: target address could not be resolved")
        } catch (e: Exception) {
            CheckResult.Error("request failed: ${e.message}", e)
        }
    }
}
