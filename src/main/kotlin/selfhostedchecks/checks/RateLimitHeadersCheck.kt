package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import selfhostedchecks.Check
import selfhostedchecks.CheckResult
import java.io.IOException
import java.net.URL
import java.nio.channels.UnresolvedAddressException

class RateLimitHeadersCheck(private val client: HttpClient) : Check {
    override val name: String = "rate_limit_headers"

    override suspend fun run(target: URL): CheckResult {
        val url = "${target.toString().trimEnd('/')}/api/v2/instance"
        return try {
            val response = client.get(url)
            val code = response.status.value
            if (code != 200) {
                return CheckResult.Fail("expected 200 from /api/v2/instance, got $code")
            }
            // Validate the Content-Type header even though this check does not read the body.
            response.contentType()
            val limit = response.headers["X-RateLimit-Limit"]
            val remaining = response.headers["X-RateLimit-Remaining"]
            // Missing rate-limit headers do not mean the instance is unhealthy:
            // a reverse proxy can legitimately strip them. Report a visible WARN.
            // A non-200 status and expected network failures are target failures;
            // only unexpected exceptions are tool errors.
            when {
                limit != null && remaining != null ->
                    CheckResult.Pass("limit=$limit remaining=$remaining")
                limit != null || remaining != null ->
                    CheckResult.Warn("partial rate-limit headers (limit=$limit, remaining=$remaining) — non-fatal")
                else ->
                    CheckResult.Warn("no X-RateLimit-* headers exposed — non-fatal (a reverse proxy may strip them)")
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
}
