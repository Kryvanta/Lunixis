// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.gpu

enum class GpuDriverMode {
    AUTO,
    TURNIP_ZINK,
    VIRGL,
    SOFTWARE_LLVMPIPE,
}

enum class GpuVendor {
    ADRENO,
    MALI,
    XCLIPSE,
    POWERVR,
    UNKNOWN,
}

data class GpuHardwareInfo(
    val vendor: GpuVendor,
    val deviceLabel: String,
    val kgslPresent: Boolean,
    val kgslReadWrite: Boolean,
    val recommendedMode: GpuDriverMode,
)

data class EffectiveGpuConfig(
    val requestedMode: GpuDriverMode,
    val resolvedMode: GpuDriverMode,
    val envVars: Map<String, String>,
    val summary: String,
    val warning: String? = null,
)
