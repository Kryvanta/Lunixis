// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku

import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Shared subprocess executor with bounded timeout and IO-safe stream draining.
 */
internal object ShellProcessRunner {
    private const val MIN_TIMEOUT_MS = 500L
    private const val MAX_TIMEOUT_MS = 60_000L
    private const val STREAM_JOIN_MS = 500L

    fun run(
        command: List<String>,
        timeoutMs: Long,
        threadPrefix: String,
        onError: (Exception) -> String = { e -> e.toString() },
    ): ShellResult = try {
        val process = ProcessBuilder(command).start()
        runCatching { process.outputStream.close() }

        var stdout = ""
        var stderr = ""
        val outReader = thread(name = "$threadPrefix-out") {
            stdout = runCatching { process.inputStream.bufferedReader().readText() }.getOrDefault("")
        }
        val errReader = thread(name = "$threadPrefix-err") {
            stderr = runCatching { process.errorStream.bufferedReader().readText() }.getOrDefault("")
        }

        val effectiveTimeout = timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        if (process.waitFor(effectiveTimeout, TimeUnit.MILLISECONDS)) {
            outReader.join(STREAM_JOIN_MS)
            errReader.join(STREAM_JOIN_MS)
            ShellResult(process.exitValue(), stdout.trimEnd(), stderr.trimEnd())
        } else {
            process.destroyForcibly()
            outReader.join(STREAM_JOIN_MS)
            errReader.join(STREAM_JOIN_MS)
            ShellResult(ShellResult.EXIT_TIMEOUT, stdout.trimEnd(), "Timed out after $effectiveTimeout ms")
        }
    } catch (e: Exception) {
        ShellResult(ShellResult.EXIT_ERROR, "", onError(e))
    }
}
