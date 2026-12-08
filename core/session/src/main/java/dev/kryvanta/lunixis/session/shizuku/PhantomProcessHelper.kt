// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku

data class PhantomProcessStatus(
    val maxProcesses: String,
    val monitorEnabled: String,
    val isProtected: Boolean,
    val detail: String,
)

/**
 * Inspects and disables Android 12+ Phantom Process Killer using Root or Shizuku,
 * or displays the exact ADB command for Non-Root setups.
 */
object PhantomProcessHelper {

    fun parseStatus(maxProcRaw: String, monitorRaw: String): PhantomProcessStatus {
        val max = maxProcRaw.trim().ifBlank { "null" }
        val monitor = monitorRaw.trim().ifBlank { "null" }
        val maxInt = max.toIntOrNull()

        val protectedByMonitor = monitor.equals("false", ignoreCase = true)
        val protectedByLimit = maxInt != null && maxInt >= 256
        val isProtected = protectedByMonitor || protectedByLimit

        val detail = when {
            protectedByMonitor -> "Đã tắt giám sát phantom process (monitor=false)"
            protectedByLimit -> "Đã nâng giới hạn max_phantom_processes=$maxInt"
            else -> "Mặc định Android (max=$max, monitor=$monitor) - dễ bị tắt tiến trình nền"
        }
        return PhantomProcessStatus(
            maxProcesses = max,
            monitorEnabled = monitor,
            isProtected = isProtected,
            detail = detail,
        )
    }

    fun adbDisableCommand(): String =
        "adb shell \"device_config set_sync_disabled_for_tests persistent && device_config put activity_manager max_phantom_processes 2147483647 && settings put global settings_enable_monitor_phantom_procs false\""

    suspend fun queryStatus(): Result<PhantomProcessStatus> = runCatching {
        val maxRes = RootPrivilegeHelper.execPrivileged("device_config get activity_manager max_phantom_processes")
            .getOrThrow().second
        val monRes = RootPrivilegeHelper.execPrivileged("settings get global settings_enable_monitor_phantom_procs")
            .getOrThrow().second
        if (!maxRes.isSuccess && !monRes.isSuccess) {
            val err = (maxRes.stderr.ifBlank { monRes.stderr }).ifBlank { "Không đọc được cấu hình" }
            throw ShizukuException(err)
        }
        parseStatus(maxRes.stdout, monRes.stdout)
    }

    suspend fun disablePhantomKiller(): Result<PhantomProcessStatus> = runCatching {
        val cmd = "device_config set_sync_disabled_for_tests persistent && " +
            "device_config put activity_manager max_phantom_processes 2147483647 && " +
            "settings put global settings_enable_monitor_phantom_procs false"
        val (tier, res) = RootPrivilegeHelper.execPrivileged(cmd).getOrThrow()
        if (!res.isSuccess) {
            throw ShizukuException(res.stderr.ifBlank { res.stdout }.ifBlank { "tier=$tier exit=${res.exitCode}" })
        }
        queryStatus().getOrThrow()
    }
}
