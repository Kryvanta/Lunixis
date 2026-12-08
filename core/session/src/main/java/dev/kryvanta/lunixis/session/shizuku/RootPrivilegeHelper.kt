// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class PrivilegeTier {
    ROOT,
    SHIZUKU,
    NONE,
    ;

    fun displayLabel(includeUid: Boolean = false): String = when (this) {
        ROOT -> if (includeUid) "Root (uid 0)" else "Root"
        SHIZUKU -> if (includeUid) "Shizuku (uid 2000)" else "Shizuku"
        NONE -> "Non-Root"
    }
}

/**
 * Resolves the highest available privilege backend (Root, Shizuku, or Non-Root)
 * and executes privileged shell commands with non-blocking timeout protection.
 */
object RootPrivilegeHelper {
    private const val PROBE_TIMEOUT_MS = 2_000L
    private const val CACHE_TTL_MS = 10_000L
    private const val SU_PATH_PREFIX =
        "PATH=/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin:/sbin:/debug_ramdisk:\$PATH"

    @Volatile
    private var cachedRoot: Boolean? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    fun resolveTier(rootAvailable: Boolean, shizukuReady: Boolean): PrivilegeTier = when {
        rootAvailable -> PrivilegeTier.ROOT
        shizukuReady -> PrivilegeTier.SHIZUKU
        else -> PrivilegeTier.NONE
    }

    fun currentTier(forceRootRefresh: Boolean = false): PrivilegeTier = resolveTier(
        rootAvailable = isRootAvailable(forceRootRefresh),
        shizukuReady = ShizukuManager.state.value == ShizukuState.Ready,
    )

    fun isRootAvailable(forceRefresh: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val prev = cachedRoot
        if (!forceRefresh && prev != null && (now - cachedAtMs) < CACHE_TTL_MS) {
            return prev
        }
        val granted = runCatching {
            val res = runSuCommand("id", PROBE_TIMEOUT_MS)
            res.isSuccess && res.stdout.contains("uid=0")
        }.getOrDefault(false)
        cachedRoot = granted
        cachedAtMs = now
        return granted
    }

    fun execRoot(command: String, timeoutMs: Long = 10_000L): ShellResult =
        runSuCommand(command, timeoutMs)

    suspend fun execPrivileged(
        command: String,
        timeoutMs: Long = 10_000L,
    ): Result<Pair<PrivilegeTier, ShellResult>> = withContext(Dispatchers.IO) {
        if (isRootAvailable()) {
            val res = execRoot(command, timeoutMs)
            return@withContext if (res.isSuccess) {
                Result.success(PrivilegeTier.ROOT to res)
            } else {
                Result.failure(
                    IllegalStateException(res.stderr.ifBlank { res.stdout }.ifBlank { "root exit=${res.exitCode}" }),
                )
            }
        }
        ShizukuManager.refresh()
        if (ShizukuManager.state.value == ShizukuState.Ready) {
            return@withContext runCatching {
                val res = ShizukuManager.runCommand(command, timeoutMs)
                PrivilegeTier.SHIZUKU to res
            }
        }
        Result.failure(IllegalStateException("Neither Root nor Shizuku is ready"))
    }

    fun wrapSuCommand(command: String): String =
        "$SU_PATH_PREFIX exec su -c ${shellSingleQuote(command)}"

    private fun runSuCommand(command: String, timeoutMs: Long): ShellResult =
        ShellProcessRunner.run(
            command = listOf("/system/bin/sh", "-c", wrapSuCommand(command)),
            timeoutMs = timeoutMs,
            threadPrefix = "lunixis-root",
            onError = { e -> e.message ?: "su execution failed" },
        )

    fun shellSingleQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}
