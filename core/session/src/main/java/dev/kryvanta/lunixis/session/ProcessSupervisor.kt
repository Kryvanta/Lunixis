// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

sealed interface SupervisedState {
    data object Idle : SupervisedState
    data class Running(val label: String) : SupervisedState
    data class Exited(val code: Int, val likelyKilledByOs: Boolean, val logs: List<String>) : SupervisedState
}

/**
 * Supervises native child processes (e.g. PRoot desktop session), captures logs,
 * and surfaces OS kill signals (such as SIGKILL / Phantom Process Killer).
 */
class ProcessSupervisor(private val maxLogLines: Int = 200) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<SupervisedState>(SupervisedState.Idle)
    val state: StateFlow<SupervisedState> = _state.asStateFlow()

    private val lock = Any()
    private val logLines = ArrayDeque<String>(maxLogLines)
    @Volatile
    private var process: Process? = null

    fun start(
        label: String,
        command: List<String>,
        environment: Map<String, String>,
        workingDir: File,
        onLine: (String) -> Unit = {},
        onExit: (code: Int, killedByOs: Boolean) -> Unit = { _, _ -> },
    ) {
        stop()
        synchronized(lock) { logLines.clear() }

        val pb = ProcessBuilder(command).apply {
            directory(workingDir)
            redirectErrorStream(true)
            environment().putAll(environment)
        }
        val proc = pb.start()
        process = proc
        _state.value = SupervisedState.Running(label)

        scope.launch {
            try {
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        synchronized(lock) {
                            if (logLines.size >= maxLogLines) logLines.removeFirst()
                            logLines.addLast(line)
                        }
                        onLine(line)
                    }
                }
            } catch (ce: CancellationException) {
                proc.destroyForcibly()
                synchronized(lock) {
                    if (process === proc) process = null
                }
                throw ce
            } catch (t: Throwable) {
                if (process === proc) {
                    Log.w("ProcessSupervisor", "Supervised log read failed: ${t.message}")
                }
            }

            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            val killedByOs = code == 137 || code == 9 || code == -9
            val snapshot = synchronized(lock) { logLines.toList() }
            val shouldReport = synchronized(lock) {
                if (process === proc) {
                    process = null
                    true
                } else {
                    false
                }
            }
            if (shouldReport) {
                _state.value = SupervisedState.Exited(code, killedByOs, snapshot)
                onExit(code, killedByOs)
            }
        }
    }

    suspend fun runAndStream(
        command: List<String>,
        environment: Map<String, String>,
        workingDir: File,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onLine: (String) -> Unit = {},
    ): Pair<Int, List<String>> = withContext(Dispatchers.IO) {
        val pb = ProcessBuilder(command).apply {
            directory(workingDir)
            redirectErrorStream(true)
            environment().putAll(environment)
        }
        val proc = pb.start()
        val captured = ArrayDeque<String>(maxLogLines)
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                proc.destroyForcibly()
            }
        }
        try {
            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                while (true) {
                    if (cancelled.get() || !isActive) {
                        proc.destroyForcibly()
                        break
                    }
                    val line = reader.readLine() ?: break
                    if (captured.size >= maxLogLines) captured.removeFirst()
                    captured.addLast(line)
                    onLine(line)
                }
            }
            ensureActive()
        } catch (ce: CancellationException) {
            proc.destroyForcibly()
            throw ce
        } catch (t: Throwable) {
            if (!cancelled.get()) {
                Log.w("ProcessSupervisor", "runAndStream failed: ${t.message}")
            }
        } finally {
            cancelHook?.dispose()
            if (cancelled.get() || !isActive) {
                proc.destroyForcibly()
            }
        }
        val code = runCatching { proc.waitFor() }.getOrDefault(-1)
        code to captured.toList()
    }

    fun isRunning(): Boolean = process?.isAlive == true

    fun stop() {
        val proc = synchronized(lock) {
            process.also { process = null }
        } ?: return
        try {
            proc.destroy()
            if (proc.isAlive) {
                proc.destroyForcibly()
            }
        } catch (t: Throwable) {
            Log.w("ProcessSupervisor", "Failed to stop process: ${t.message}")
        }
        _state.value = SupervisedState.Idle
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }
}
