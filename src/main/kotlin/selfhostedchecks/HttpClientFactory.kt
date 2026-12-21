package selfhostedchecks

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent
import kotlinx.serialization.json.Json

object HttpClientFactory {
    val json: Json = Json {
        ignoreUnknownKeys = true
    }

    fun create(): HttpClient = HttpClient(CIO) {
        expectSuccess = false
        install(UserAgent) { agent = "selfhosted-checks/0.2 (+https://github.com/MichalZajkowski/selfhosted-checks)" }
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
        engine {
            requestTimeout = 15_000
        }
    }
}
