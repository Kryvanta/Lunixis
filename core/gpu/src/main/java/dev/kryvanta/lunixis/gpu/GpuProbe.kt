// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.gpu

import android.os.Build
import java.io.File

/**
 * Probes device GPU / KGSL access and resolves guest environment variables for
 * Adreno Turnip+Zink, VirGL, or llvmpipe software rendering.
 */
object GpuProbe {

    private const val KGSL_DEVICE_PATH = "/dev/kgsl-3d0"

    fun detectHardware(): GpuHardwareInfo {
        val kgslFile = File(KGSL_DEVICE_PATH)
        val hardware: String? = Build.HARDWARE
        val board: String? = Build.BOARD
        val socModel: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        val kgslPresent = kgslFile.exists()
        val kgslRw = kgslPresent && kgslFile.canRead() && kgslFile.canWrite()
        val hint = listOf(hardware.orEmpty(), board.orEmpty(), socModel.orEmpty())
            .joinToString(" ")
            .lowercase()
        val tokens = hint.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }.toSet()

        val vendor = when {
            kgslPresent ||
                tokens.any { it in ADRENOSOC_TOKENS || ADRENOSOC_PREFIX_REGEX.matches(it) } ||
                hint.contains("qualcomm") -> GpuVendor.ADRENO
            hint.contains("xclipse") || tokens.any { it.startsWith("s5e") } -> GpuVendor.XCLIPSE
            hint.contains("powervr") ||
                tokens.any { it in POWERVR_TOKENS } -> GpuVendor.POWERVR
            hint.contains("mali") ||
                hint.contains("exynos") ||
                tokens.any { it in MALI_TOKENS || MALI_PREFIX_REGEX.matches(it) } -> GpuVendor.MALI
            else -> GpuVendor.UNKNOWN
        }

        val recommended = if (kgslRw) GpuDriverMode.TURNIP_ZINK else GpuDriverMode.SOFTWARE_LLVMPIPE
        val label = when {
            vendor == GpuVendor.ADRENO && kgslRw -> "Qualcomm Adreno (KGSL RW)"
            vendor == GpuVendor.ADRENO && kgslPresent -> "Qualcomm Adreno (KGSL restricted)"
            vendor == GpuVendor.ADRENO -> "Qualcomm Adreno (No /dev/kgsl-3d0)"
            vendor == GpuVendor.MALI -> "ARM Mali"
            vendor == GpuVendor.XCLIPSE -> "Samsung Xclipse"
            vendor == GpuVendor.POWERVR -> "Imagination PowerVR"
            else -> "Software / Unknown"
        }

        return GpuHardwareInfo(
            vendor = vendor,
            deviceLabel = label,
            kgslPresent = kgslPresent,
            kgslReadWrite = kgslRw,
            recommendedMode = recommended,
        )
    }

    fun resolveConfig(
        requestedMode: GpuDriverMode,
        hardware: GpuHardwareInfo,
        mesaInstalled: Boolean,
        safeMode: Boolean = false,
    ): EffectiveGpuConfig {
        if (safeMode) {
            return EffectiveGpuConfig(
                requestedMode = requestedMode,
                resolvedMode = GpuDriverMode.SOFTWARE_LLVMPIPE,
                envVars = softwareEnv(),
                summary = "llvmpipe (Safe Mode)",
            )
        }

        val resolved = when (requestedMode) {
            GpuDriverMode.AUTO -> {
                if (hardware.kgslReadWrite && mesaInstalled) {
                    GpuDriverMode.TURNIP_ZINK
                } else {
                    GpuDriverMode.SOFTWARE_LLVMPIPE
                }
            }
            GpuDriverMode.TURNIP_ZINK -> {
                if (mesaInstalled) GpuDriverMode.TURNIP_ZINK else GpuDriverMode.SOFTWARE_LLVMPIPE
            }
            GpuDriverMode.VIRGL -> GpuDriverMode.VIRGL
            GpuDriverMode.SOFTWARE_LLVMPIPE -> GpuDriverMode.SOFTWARE_LLVMPIPE
        }

        return when (resolved) {
            GpuDriverMode.TURNIP_ZINK -> {
                val warn = if (!hardware.kgslReadWrite) {
                    "KGSL (/dev/kgsl-3d0) không có quyền đọc/ghi; Turnip có thể rơi về llvmpipe"
                } else {
                    null
                }
                EffectiveGpuConfig(
                    requestedMode = requestedMode,
                    resolvedMode = GpuDriverMode.TURNIP_ZINK,
                    envVars = turnipZinkEnv(),
                    summary = "Adreno Turnip + Zink",
                    warning = warn,
                )
            }
            GpuDriverMode.VIRGL -> EffectiveGpuConfig(
                requestedMode = requestedMode,
                resolvedMode = GpuDriverMode.VIRGL,
                envVars = linkedMapOf(
                    "GALLIUM_DRIVER" to "virpipe",
                    "MESA_GL_VERSION_OVERRIDE" to "4.3",
                ),
                summary = "VirGL (virpipe)",
                warning = "VirGL yêu cầu tiến trình virgl_test_server đang chạy; nếu không ứng dụng sẽ lùi về software",
            )
            GpuDriverMode.SOFTWARE_LLVMPIPE, GpuDriverMode.AUTO -> {
                val warn = when {
                    requestedMode == GpuDriverMode.TURNIP_ZINK && !mesaInstalled ->
                        "Mesa Turnip/Zink chưa được giải nén vào rootfs"
                    requestedMode == GpuDriverMode.AUTO && !hardware.kgslReadWrite ->
                        "Thiết bị không mở quyền /dev/kgsl-3d0; đang dùng llvmpipe"
                    requestedMode == GpuDriverMode.AUTO && !mesaInstalled ->
                        "Đang chuẩn bị gói Mesa Turnip/Zink hoặc chưa cài rootfs"
                    else -> null
                }
                EffectiveGpuConfig(
                    requestedMode = requestedMode,
                    resolvedMode = GpuDriverMode.SOFTWARE_LLVMPIPE,
                    envVars = softwareEnv(),
                    summary = "Software (llvmpipe)",
                    warning = warn,
                )
            }
        }
    }

    private fun turnipZinkEnv(): Map<String, String> {
        val base = MesaDriverInstaller.GUEST_MESA_PATH
        return linkedMapOf(
            "LD_LIBRARY_PATH" to "$base/lib",
            "VK_ICD_FILENAMES" to "$base/share/vulkan/icd.d/freedreno_icd.aarch64.json",
            "LIBGL_DRIVERS_PATH" to "$base/lib/dri",
            "EGL_DRIVERS_PATH" to "$base/lib/dri",
            "__EGL_VENDOR_LIBRARY_FILENAMES" to "$base/share/glvnd/egl_vendor.d/50_mesa.json",
            "__GLX_VENDOR_LIBRARY_NAME" to "mesa",
            // No MESA_LOADER_DRIVER_OVERRIDE: with it GLX finds no visual on Xlorie (no DRI2/DRI3 fd), so every GLX app failed.
            "GALLIUM_DRIVER" to "zink",
            // Xlorie advertises DRI3 but its fd path SIGBUSes Vulkan WSI (Chromium ANGLE GPU process exit 7); present via CPU copy instead.
            "MESA_VK_WSI_DEBUG" to "sw",
            "TU_DEBUG" to "noconform",
            "MESA_NO_ERROR" to "1",
            "ZINK_DESCRIPTORS" to "lazy",
            "MESA_SHADER_CACHE_MAX_SIZE" to "512M",
            "MESA_SHADER_CACHE_DIR" to "/root/.cache/mesa_shader_cache",
        )
    }

    private fun softwareEnv(): Map<String, String> = linkedMapOf(
        "LIBGL_ALWAYS_SOFTWARE" to "1",
    )

    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")
    private val ADRENOSOC_PREFIX_REGEX = Regex("^(?:sm|sdm|msm)\\d+.*")
    private val MALI_PREFIX_REGEX = Regex("^mt\\d+.*")

    private val ADRENOSOC_TOKENS = setOf(
        "qcom", "pakala", "volcano", "pineapple", "sun", "canoe", "cliffs",
        "kalama", "lanai", "kailua", "waipio", "ukee", "lahaina", "kona",
        "msmnile", "bengal", "lito", "crow", "taro",
    )

    private val POWERVR_TOKENS = setOf("powervr", "img", "frankel")

    private val MALI_TOKENS = setOf("mali", "exynos", "gs101", "gs201", "zuma", "caiman", "komodo")
}
