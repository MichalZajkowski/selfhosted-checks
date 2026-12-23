package selfhostedchecks.checks

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ConnectException
import java.nio.channels.UnresolvedAddressException
import kotlin.test.assertEquals

class ConnectionFailureTest {
    @Test
    fun `instance API reports a concrete refused-connection reason`() = runTest {
        assertConnectionRefusedFails { client, target -> InstanceApiCheck(client).run(target) }
    }

    @Test
    fun `WebFinger reports a concrete refused-connection reason`() = runTest {
        assertConnectionRefusedFails { client, target -> WebfingerCheck(client).run(target) }
    }

    @Test
    fun `NodeInfo reports a concrete refused-connection reason`() = runTest {
        assertConnectionRefusedFails { client, target -> NodeInfoCheck(client).run(target) }
    }

    @Test
    fun `peers check reports a concrete refused-connection reason`() = runTest {
        assertConnectionRefusedFails { client, target -> PeersCheck(client).run(target) }
    }

    @Test
    fun `rate-limit check reports a concrete refused-connection reason`() = runTest {
        assertConnectionRefusedFails { client, target -> RateLimitHeadersCheck(client).run(target) }
    }

    @Test
    fun `wrapped unresolved address has a useful reason`() {
        assertEquals(
            "target address could not be resolved",
            IOException(null, UnresolvedAddressException()).requestFailureMessage(),
        )
    }

    @Test
    fun `wrapped refused connection never produces a null reason`() {
        val reason = IOException(null, ConnectException()).requestFailureMessage()
        assertEquals("connection refused or timed out", reason)
    }
}
