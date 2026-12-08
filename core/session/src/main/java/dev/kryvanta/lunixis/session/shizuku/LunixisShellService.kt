// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku

import android.util.Log
import kotlin.system.exitProcess

/**
 * Shizuku UserService running under UID 2000 (shell) or UID 0 (root) to query
 * and adjust Phantom Process Killer settings without PC ADB.
 */
class LunixisShellService : IShellService.Stub() {

    override fun destroy() {
        Log.i(TAG, "destroy")
        exitProcess(0)
    }

    override fun exit() = destroy()

    override fun exec(command: String, timeoutMs: Long): ShellResult =
        ShellProcessRunner.run(
            command = listOf("sh", "-c", command),
            timeoutMs = timeoutMs,
            threadPrefix = "lunixis-shizuku",
            onError = { e ->
                Log.w(TAG, "exec failed: $command", e)
                e.toString()
            },
        )

    private companion object {
        const val TAG = "Lunixis/ShellService"
    }
}
