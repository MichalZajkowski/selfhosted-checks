package selfhostedchecks

import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream

internal fun writeUtf8(output: OutputStream, text: String) {
    output.write(text.toByteArray(Charsets.UTF_8))
    output.flush()
    if (output is PrintStream && output.checkError()) {
        throw IOException("failed to write UTF-8 output")
    }
}
