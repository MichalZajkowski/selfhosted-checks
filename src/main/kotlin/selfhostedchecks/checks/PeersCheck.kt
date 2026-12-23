package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import selfhostedchecks.Check
import selfhostedchecks.CheckResult
import selfhostedchecks.HttpClientFactory
import java.io.IOException
import java.net.URL
import java.nio.channels.UnresolvedAddressException

class PeersCheck(private val client: HttpClient) : Check {
    override val name: String = "federation_peers"

    override suspend fun run(target: URL): CheckResult {
        val url = "${target.toString().trimEnd('/')}/api/v1/instance/peers"
        return try {
            val response = client.get(url)
            val code = response.status.value
            if (code == 401 || code == 403 || code == 404) {
                return CheckResult.Warn("endpoint disabled ($code) — instance has restricted peers, treated as non-fatal")
            }
            if (code != 200) {
                return CheckResult.Fail("expected 200 from /api/v1/instance/peers, got $code")
            }
            val parsed = try {
                HttpClientFactory.json.parseToJsonElement(response.bodyAsText())
            } catch (e: SerializationException) {
                return CheckResult.Fail("peers response is not valid JSON: ${e.message}")
            } catch (e: StackOverflowError) {
                return CheckResult.Fail("peers response JSON is nested too deeply to parse safely")
            }
            if (parsed !is JsonArray) {
                return CheckResult.Fail("peers response is not a JSON array")
            }
            if (parsed.any { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content.isNullOrBlank() }) {
                return CheckResult.Fail("peers array must contain only non-empty domain strings")
            }
            CheckResult.Pass("peers array returned, size=${parsed.size}")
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
