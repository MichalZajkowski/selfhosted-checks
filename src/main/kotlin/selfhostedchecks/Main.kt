package selfhostedchecks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import selfhostedchecks.checks.HttpReachabilityCheck
import selfhostedchecks.checks.InstanceApiCheck
import selfhostedchecks.checks.NodeInfoCheck
import selfhostedchecks.checks.PeersCheck
import selfhostedchecks.checks.RateLimitHeadersCheck
import selfhostedchecks.checks.WebfingerCheck
import java.io.IOException
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.DurationUnit

private const val SUITE_NAME = "selfhosted-checks.mastodon"

/** Keeps server-provided text in one console line and prevents escape sequences and workflow commands. */
internal fun sanitizeConsoleText(value: String): String = buildString(value.length) {
    for (character in value) {
        append(if (Character.isISOControl(character)) ' ' else character)
    }
}.replace("##[", "# #[")

private const val USAGE = """
selfhosted-checks — Mastodon instance health checker

Usage: selfhosted-checks <instance-url> [--out <path>]

Arguments:
  <instance-url>   HTTPS root URL of the Mastodon instance

Options:
  --out <path>     Write JUnit XML to <path> instead of stdout
  -h, --help       Show this help

Exit codes:
  0  all checks passed or produced non-fatal warnings
  1  one or more checks failed or errored
  2  invalid arguments or report output errors
"""

fun main(args: Array<String>): Unit = runBlocking {
    when (val arguments = parseCliArgs(args)) {
        CliArguments.Help -> {
            System.err.println(USAGE.trimIndent())
            exitProcess(0)
        }
        is CliArguments.Invalid -> {
            System.err.println("Error: ${arguments.message}\n")
            System.err.println(USAGE.trimIndent())
            exitProcess(2)
        }
        is CliArguments.Run -> {
            val exitCode = try {
                if (executeChecks(arguments)) 0 else 1
            } catch (e: IOException) {
                System.err.println("Error writing report: ${e.message}")
                2
            }
            exitProcess(exitCode)
        }
    }
}

private suspend fun executeChecks(arguments: CliArguments.Run): Boolean {
    val reports = mutableListOf<JUnitXml.CaseReport>()
    HttpClientFactory.create().use { client ->
        val checks: List<Check> = listOf(
            HttpReachabilityCheck(),
            InstanceApiCheck(client),
            WebfingerCheck(client),
            NodeInfoCheck(client),
            PeersCheck(client),
            RateLimitHeadersCheck(client),
        )
        val suiteStart = System.nanoTime()
        for (check in checks) {
            val started = System.nanoTime()
            val result = try {
                check.run(arguments.target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CheckResult.Error("uncaught exception: ${e.message}", e)
            }
            val elapsed = (System.nanoTime() - started).nanoseconds.toDouble(DurationUnit.SECONDS)
            reports += JUnitXml.CaseReport(check.name, result, elapsed)
            val tag = when (result) {
                is CheckResult.Pass -> "PASS"
                is CheckResult.Warn -> "WARN"
                is CheckResult.Fail -> "FAIL"
                is CheckResult.Error -> "ERROR"
            }
            val message = when (result) {
                is CheckResult.Pass -> result.message
                is CheckResult.Warn -> result.message
                is CheckResult.Fail -> result.message
                is CheckResult.Error -> result.message
            }
            System.err.println(
                "[$tag] ${check.name} (${formatElapsedSeconds(elapsed)}s) ${sanitizeConsoleText(message)}"
            )
        }

        val totalSeconds = (System.nanoTime() - suiteStart).nanoseconds.toDouble(DurationUnit.SECONDS)
        val xml = JUnitXml.render(SUITE_NAME, reports, totalSeconds)
        val outFile = arguments.outFile
        if (outFile != null) {
            outFile.parentFile?.mkdirs()
            outFile.writeText(xml)
            System.err.println("wrote ${outFile.absolutePath}")
        } else {
            writeUtf8(System.out, xml)
        }
    }
    return reports.none { it.result is CheckResult.Fail || it.result is CheckResult.Error }
}
