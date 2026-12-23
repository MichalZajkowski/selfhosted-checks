package selfhostedchecks

import kotlin.test.Test
import kotlin.test.assertEquals

class ConsoleTextTest {
    @Test
    fun `server text cannot add console lines or terminal escapes`() {
        assertEquals(
            "version=4.2.0 [PASS] fake",
            sanitizeConsoleText("version=4.2.0\n[PASS] fake"),
        )
        assertEquals("a b", sanitizeConsoleText("a\rb"))
        assertEquals("a b", sanitizeConsoleText("a\u001Bb"))
    }
}
