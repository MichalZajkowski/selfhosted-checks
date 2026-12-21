package selfhostedchecks.checks

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import selfhostedchecks.Check
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertTrue

class CancellationPropagationTest {
    @Test
    fun `HTTP checks propagate coroutine cancellation`() = runTest {
        HttpClient(MockEngine { throw CancellationException("cancelled") }) {
            expectSuccess = false
        }.use { client ->
            val target = URL("https://example.social")
            val checks: List<Check> = listOf(
                InstanceApiCheck(client),
                WebfingerCheck(client),
                NodeInfoCheck(client),
                PeersCheck(client),
                RateLimitHeadersCheck(client),
            )
            for (check in checks) {
                val thrown = runCatching { check.run(target) }.exceptionOrNull()
                assertTrue(thrown is CancellationException, "${check.name} swallowed cancellation: $thrown")
            }
        }
    }

    @Test
    fun `TLS check propagates coroutine cancellation`() = runTest {
        val check = HttpReachabilityCheck(
            socketFactory = { throw CancellationException("cancelled") },
        )
        val thrown = runCatching { check.run(URL("https://example.social")) }.exceptionOrNull()
        assertTrue(thrown is CancellationException, "TLS check swallowed cancellation: $thrown")
    }
}
