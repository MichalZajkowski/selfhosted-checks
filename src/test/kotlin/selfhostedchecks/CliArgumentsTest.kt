package selfhostedchecks

import java.io.File
import java.net.URL
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CliArgumentsTest {
    @Test
    fun `parse target without output file`() {
        val result = parseCliArgs(arrayOf("https://example.social"))
        assertTrue(result is CliArguments.Run)
        assertEquals(URL("https://example.social"), result.target)
        assertNull(result.outFile)
    }

    @Test
    fun `parse output file after target`() {
        val result = parseCliArgs(arrayOf("https://example.social", "--out", "build/results.xml"))
        assertTrue(result is CliArguments.Run)
        assertEquals(File("build/results.xml"), result.outFile)
    }

    @Test
    fun `parse output file before target`() {
        val result = parseCliArgs(arrayOf("--out", "build/results.xml", "https://example.social"))
        assertTrue(result is CliArguments.Run)
        assertEquals(File("build/results.xml"), result.outFile)
    }

    @Test
    fun `parse help`() {
        assertTrue(parseCliArgs(arrayOf("--help")) is CliArguments.Help)
    }

    @Test
    fun `reject missing arguments`() {
        assertTrue(parseCliArgs(emptyArray()) is CliArguments.Invalid)
    }

    @Test
    fun `reject output flag without a path`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social", "--out")) is CliArguments.Invalid)
    }

    @Test
    fun `reject short flag as output path`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social", "--out", "-h")) is CliArguments.Invalid)
    }

    @Test
    fun `reject empty output path`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social", "--out", "")) is CliArguments.Invalid)
    }

    @Test
    fun `reject blank output path`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social", "--out", "   ")) is CliArguments.Invalid)
    }

    @Test
    fun `reject unknown flag`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social", "--unknown")) is CliArguments.Invalid)
    }

    @Test
    fun `reject more than one target`() {
        val args = arrayOf("https://one.example", "https://two.example")
        assertTrue(parseCliArgs(args) is CliArguments.Invalid)
    }

    @Test
    fun `reject malformed URL`() {
        assertTrue(parseCliArgs(arrayOf("not a URL")) is CliArguments.Invalid)
    }

    @Test
    fun `reject malformed URL without echoing credentials`() {
        val result = parseCliArgs(arrayOf("https://user:secret@bad host"))
        assertTrue(result is CliArguments.Invalid)
        assertTrue(!result.message.contains("secret"), result.message)
        assertTrue(!result.message.contains("user"), result.message)
    }

    @Test
    fun `reject plain HTTP so no check sends unencrypted traffic`() {
        val result = parseCliArgs(arrayOf("http://example.social"))
        assertTrue(result is CliArguments.Invalid)
        assertTrue(result.message.contains("HTTPS"))
    }

    @Test
    fun `reject credentials in target user info`() {
        val result = parseCliArgs(arrayOf("https://user:secret@example.social"))
        assertTrue(result is CliArguments.Invalid)
        assertTrue(result.message.contains("user info"))
    }

    @Test
    fun `reject empty user info delimiter`() {
        assertTrue(parseCliArgs(arrayOf("https://@example.social")) is CliArguments.Invalid)
    }

    @Test
    fun `reject non HTTP schemes`() {
        assertTrue(parseCliArgs(arrayOf("file:///tmp/instance")) is CliArguments.Invalid)
    }

    @Test
    fun `reject target with a query`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social?x=1")) is CliArguments.Invalid)
    }

    @Test
    fun `reject target with a fragment`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social#fragment")) is CliArguments.Invalid)
    }

    @Test
    fun `reject non root target path`() {
        assertTrue(parseCliArgs(arrayOf("https://example.social/subdir")) is CliArguments.Invalid)
    }

    @Test
    fun `format elapsed seconds with a dot regardless of locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1.25", formatElapsedSeconds(1.25))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
