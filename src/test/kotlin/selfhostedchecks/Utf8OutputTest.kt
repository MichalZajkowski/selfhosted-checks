package selfhostedchecks

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class Utf8OutputTest {
    @Test
    fun `write text as UTF-8 bytes regardless of platform encoding`() {
        val output = ByteArrayOutputStream()
        val text = "<system-out>zażółć 😀</system-out>"
        writeUtf8(output, text)
        assertContentEquals(text.toByteArray(Charsets.UTF_8), output.toByteArray())
    }

    @Test
    fun `surface PrintStream write failures`() {
        val failingStream = object : OutputStream() {
            override fun write(value: Int) {
                throw IOException("broken pipe")
            }
        }
        val output = PrintStream(failingStream, false)
        val thrown = runCatching { writeUtf8(output, "report") }.exceptionOrNull()
        assertTrue(thrown is IOException, "expected IOException, got $thrown")
    }
}
