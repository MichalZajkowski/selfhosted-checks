package selfhostedchecks

import java.io.File
import java.net.URI
import java.net.URL
import java.util.Locale

internal sealed class CliArguments {
    data class Run(val target: URL, val outFile: File?) : CliArguments()
    data object Help : CliArguments()
    data class Invalid(val message: String) : CliArguments()
}

internal fun parseCliArgs(args: Array<String>): CliArguments {
    if (args.size == 1 && args[0] in setOf("-h", "--help")) {
        return CliArguments.Help
    }
    if (args.isEmpty()) {
        return CliArguments.Invalid("missing instance URL")
    }

    var rawTarget: String? = null
    var outFile: File? = null
    var index = 0
    while (index < args.size) {
        when (val argument = args[index]) {
            "--out" -> {
                if (outFile != null) {
                    return CliArguments.Invalid("--out may be specified only once")
                }
                val path = args.getOrNull(index + 1)
                if (path.isNullOrBlank() || path.startsWith("-")) {
                    return CliArguments.Invalid("--out requires a non-blank file path, not a flag")
                }
                outFile = File(path)
                index += 2
            }
            else -> {
                if (argument.startsWith("-")) {
                    return CliArguments.Invalid("unknown option: $argument")
                }
                if (rawTarget != null) {
                    return CliArguments.Invalid("exactly one instance URL is required")
                }
                rawTarget = argument
                index += 1
            }
        }
    }

    val target = rawTarget ?: return CliArguments.Invalid("missing instance URL")
    val url = try {
        URI(target).toURL()
    } catch (e: Exception) {
        // The exception message may contain the whole raw URL, including a
        // password from user info. Do not echo it back to stderr.
        return CliArguments.Invalid("invalid instance URL")
    }
    if (url.protocol != "https") {
        return CliArguments.Invalid("instance URL must use HTTPS")
    }
    if (url.host.isNullOrBlank()) {
        return CliArguments.Invalid("instance URL must include a host")
    }
    if (url.userInfo != null) {
        return CliArguments.Invalid("instance URL must not contain user info or credentials")
    }
    if (url.path !in setOf("", "/") || url.query != null || url.ref != null) {
        return CliArguments.Invalid("instance URL must be an HTTPS root URL without a path, query, or fragment")
    }
    return CliArguments.Run(url, outFile)
}

internal fun formatElapsedSeconds(seconds: Double): String =
    String.format(Locale.ROOT, "%.2f", seconds)
