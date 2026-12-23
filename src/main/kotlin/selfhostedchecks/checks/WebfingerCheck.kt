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
        // Mastodon resolves this resource to the instance actor on both the
        // account domain (LOCAL_DOMAIN) and the web domain (WEB_DOMAIN).
        val probeAccount = "acct:$host@$host"
        val url = "${target.toString().trimEnd('/')}/.well-known/webfinger"
        return try {
            val response = client.get(url) {
                parameter("resource", probeAccount)
            }
            val code = response.status.value
            // Query the instance actor. A 200 response must contain JRD with
            // the instance actor's subject. A 404/410 means the expected actor
            // or the WebFinger route is missing, which is a target failure.
            when {
                code == 200 -> {
                    val body = response.bodyAsText()
                    val parsed = try {
                        HttpClientFactory.json.parseToJsonElement(body)
                    } catch (e: SerializationException) {
                        return CheckResult.Fail("webfinger response is not valid JSON: ${e.message}")
                    } catch (e: StackOverflowError) {
                        return CheckResult.Fail("webfinger response JSON is nested too deeply to parse safely")
                    }
                    val subject = (parsed as? JsonObject)?.requiredString("subject")
                    if (subject != null && isInstanceActorSubject(subject)) {
                        CheckResult.Pass("200 OK with instance actor JRD subject $subject")
                    } else {
                        CheckResult.Fail("200 response has a missing, invalid, or mismatched JRD subject")
                    }
                }
                code == 404 || code == 410 -> {
                    CheckResult.Fail("webfinger returned $code for instance actor $probeAccount")
                }
                else -> CheckResult.Fail("unexpected status $code from webfinger endpoint")
            }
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

    /**
     * Accepts only the subject shapes Mastodon uses for its instance actor:
     * `acct:mastodon.internal@<account domain>` on servers installed from
     * Mastodon 4.1.0 onwards, and `acct:<domain>@<domain>` on older installs.
     * The account domain may differ from the queried host when WEB_DOMAIN is
     * used, so the subject domain is deliberately not compared to the target.
     * A regular account such as `acct:alice@example.social` still fails.
     */
    private fun isInstanceActorSubject(subject: String): Boolean {
        val parts = subject.removePrefix("acct:").split('@')
        if (!subject.startsWith("acct:") || parts.size != 2) return false
        val username = parts[0]
        val domain = parts[1]
        if (username.isBlank() || domain.isBlank()) return false
        return username.equals(INSTANCE_ACTOR_USERNAME, ignoreCase = true) ||
            username.equals(domain, ignoreCase = true)
    }

    private companion object {
        const val INSTANCE_ACTOR_USERNAME = "mastodon.internal"
    }
}
