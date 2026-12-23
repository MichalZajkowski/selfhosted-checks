package selfhostedchecks.checks

import io.ktor.http.BadContentTypeFormatException
import io.ktor.http.URLDecodeException
import io.ktor.http.URLParserException
import selfhostedchecks.CheckResult
import java.net.ConnectException
import java.net.URISyntaxException
import java.nio.channels.UnresolvedAddressException
import java.security.GeneralSecurityException

/** True when TLS negotiation or certificate verification failed. */
internal fun Throwable.isTlsFailure(): Boolean =
    generateSequence(this) { it.cause }
        .any { it is GeneralSecurityException }

/**
 * True when the peer sent bytes that are not a valid HTTP response, including
 * a response truncated before the declared content length.
 */
internal fun Throwable.isMalformedHttpResponse(): Boolean =
    generateSequence(this) { it.cause }
        .any {
            it is BadContentTypeFormatException ||
                it is NumberFormatException ||
                (it is IllegalStateException && it.message?.let { message ->
                    message.startsWith("Content-Length mismatch") ||
                        message.startsWith("Unexpected end of stream")
                } == true)
        }

/** True when the client could not follow or parse the target's redirect. */
internal fun Throwable.isRedirectFailure(): Boolean =
    generateSequence(this) { it.cause }
        .any {
            it::class.qualifiedName == "io.ktor.client.plugins.RedirectRequestException" ||
                it::class.simpleName == "SendCountExceedException" ||
                it is URISyntaxException ||
                it is URLParserException ||
                it is URLDecodeException ||
                (it is IllegalArgumentException && it.message?.contains("unsupported URI", ignoreCase = true) == true) ||
                (it is IllegalStateException && it.message?.contains("redirect", ignoreCase = true) == true)
        }

/**
 * Returns a useful reason when the HTTP client wraps a connection failure in an
 * exception without a message. The JDK client can wrap both a refused
 * connection and an unresolved address this way.
 */
internal fun Throwable.requestFailureMessage(): String {
    val chain = generateSequence(this) { it.cause }.toList()
    if (chain.any { it is UnresolvedAddressException }) {
        return "target address could not be resolved"
    }
    val connect = chain.filterIsInstance<ConnectException>().firstOrNull()
    if (connect != null) {
        return connect.message?.takeIf { it.isNotBlank() } ?: "connection refused or timed out"
    }
    return chain.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) }
        ?: "connection failed"
}

/** Maps expected transport and protocol failures to FAIL, never ERROR. */
internal fun requestFailure(e: Exception): CheckResult = when {
    e.isTlsFailure() ->
        CheckResult.Fail("request failed: TLS handshake or certificate verification failed: ${e.message}")
    e.isMalformedHttpResponse() ->
        CheckResult.Fail("request failed: target returned an invalid or truncated HTTP response: ${e.message}")
    e.isRedirectFailure() ->
        CheckResult.Fail("request failed: target returned an invalid redirect response: ${e.message}")
    else ->
        CheckResult.Error("request failed: ${e.message}", e)
}
