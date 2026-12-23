package selfhostedchecks

import io.ktor.client.*
import io.ktor.client.engine.java.*
import io.ktor.client.plugins.*
import kotlinx.serialization.json.Json
import javax.net.ssl.SSLContext

/** Shared HTTP client configuration. The JDK engine supports TLS 1.3. */
object HttpClientFactory {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /** The optional SSL context is used only by tests with a local certificate authority. */
    fun create(context: SSLContext? = null): HttpClient = HttpClient(Java) {
        expectSuccess = false
        install(UserAgent) {
            agent = "selfhosted-checks/0.2 (+https://github.com/MichalZajkowski/selfhosted-checks)"
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 10_000
        }
        if (context != null) {
            engine {
                config {
                    sslContext(context)
                }
            }
        }
    }
}
