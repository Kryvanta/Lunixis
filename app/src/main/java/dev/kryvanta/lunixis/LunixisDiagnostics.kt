// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import dev.kryvanta.lunixis.gpu.EffectiveGpuConfig
import dev.kryvanta.lunixis.gpu.GpuDriverMode
import dev.kryvanta.lunixis.session.ListeningPort
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessStatus
import dev.kryvanta.lunixis.session.shizuku.PrivilegeTier
import java.util.Locale

/**
 * Generates a one-tap plaintext diagnostic summary for Lunixis support and debugging.
 */
object LunixisDiagnostics {

    fun buildReport(
        context: Context,
        settings: LunixisSettings,
        hardwareInfo: DeviceHardwareInfo,
        storageStats: StorageStats,
        installedDistroIds: Set<String>,
        mesaInstalled: Boolean,
        effectiveGpu: EffectiveGpuConfig,
        privilegeTier: PrivilegeTier,
        phantomStatus: PhantomProcessStatus?,
        ports: List<ListeningPort>,
    ): String {
        val snap = SystemStatsMonitor.sample(context)
        return buildString {
            appendLine("Lunixis Diagnostics v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${hardwareInfo.manufacturer} ${hardwareInfo.model} / ${hardwareInfo.cpuCores} CPU (${hardwareInfo.primaryAbi})")
            appendLine("OS: Android ${hardwareInfo.androidVersion} (API ${hardwareInfo.sdkInt}) | Kernel: ${hardwareInfo.kernelVersion}")
            appendLine("Active Distro: ${settings.selectedDistroId} | Backend: ${settings.executionBackend.name} | Profile: ${settings.performanceProfile.name}")
            appendLine("Installed Slots: ${if (installedDistroIds.isEmpty()) "none" else installedDistroIds.sorted().joinToString(", ")}")
            val dri3State = when {
                !settings.experimentalDri3 -> "disabled"
                !settings.safeMode && effectiveGpu.resolvedMode == GpuDriverMode.TURNIP_ZINK -> "experimental (active)"
                else -> "experimental (inactive)"
            }
            appendLine("GPU: ${hardwareInfo.gpuInfo.deviceLabel} | Effective: ${effectiveGpu.summary} (Mesa=$mesaInstalled) | DRI3=$dri3State")
            val virt = hardwareInfo.virtInfo
            val kvmStatus = if (virt.kvmDirectReadWrite) "rw" else if (virt.kvmDevicePresent) "present" else "none"
            val hvSuffix = if (virt.hypervisorVersion.isNotEmpty()) " | hv=${virt.hypervisorVersion}" else ""
            appendLine("Virt: AVF(feature=${virt.avfFeature}, vm=${virt.avfVmSupported}, pVM=${virt.avfProtectedVmSupported}) | /dev/kvm=$kvmStatus$hvSuffix")
            if (snap.ramTotalMb > 0L) {
                val pressure = SystemStatsMonitor.memoryPressure(snap).name
                val tempPart = snap.cpuTempC?.let { temp ->
                    String.format(Locale.US, " | Temp: %.1fC (%s)", temp, SystemStatsMonitor.thermalState(temp).name)
                }.orEmpty()
                appendLine("RAM: ${snap.ramUsedMb}/${snap.ramTotalMb} MB (avail ${snap.ramAvailMb} MB, $pressure)$tempPart")
            }
            val exclusions = settings.ramTrimExclusions.trim().ifEmpty { "none" }
            appendLine("RAM Trim Exclusions: $exclusions")
            appendLine("Privilege: ${privilegeTier.name} | Phantom Killer: ${phantomStatus?.detail ?: "unchecked"}")
            if (storageStats.isCalculated) {
                appendLine("Storage: rootfs=${DeviceProbe.formatBytes(storageStats.rootfsUsedBytes)}, free=${DeviceProbe.formatBytes(storageStats.freeBytes)}")
            }
            if (ports.isNotEmpty()) {
                appendLine("Listening Ports: ${ports.joinToString(", ") { "${it.port} (${it.serviceLabel})" }}")
            } else {
                appendLine("Listening Ports: none")
            }
        }.trim()
    }
}
