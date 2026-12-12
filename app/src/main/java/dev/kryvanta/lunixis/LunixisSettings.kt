// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import com.termux.x11.LorieViewConfig
import dev.kryvanta.lunixis.gpu.GpuDriverMode
import dev.kryvanta.lunixis.input.PointerMode
import dev.kryvanta.lunixis.runtime.DistroCatalog

enum class BootTarget {
    DESKTOP_XFCE,
    TERMINAL,
}

enum class DefaultBootPolicy {
    LAST_USED,
    DESKTOP_XFCE,
    TERMINAL,
}

enum class ResolutionMode {
    SCALED,
    EXACT_720P,
    EXACT_1080P,
}

enum class ExecutionBackend {
    PROOT,
    CHROOT_ROOT,
}

enum class PerformanceProfile {
    POWER_SAVER,
    BALANCED,
    MAX_PERFORMANCE,
}

enum class DesktopEnvironment(val label: String, val description: String) {
    XFCE4("XFCE4", "Desktop đầy đủ với Xfwm4, Thunar, trình duyệt và bộ ứng dụng đồ họa"),
    LXQT("LXQt", "Desktop Qt nhẹ, thanh công cụ hiện đại và PCManFM-Qt"),
    OPENBOX("Openbox", "Quản lý cửa sổ siêu nhẹ, khởi động nhanh và ít tốn RAM"),
    I3("i3wm", "Tiling window manager cho bàn phím và lập trình viên"),
}

data class LunixisSettings(
    val displayScale: Int = 100,
    val resolutionMode: ResolutionMode = ResolutionMode.SCALED,
    val pointerMode: PointerMode = PointerMode.TOUCHPAD,
    val touchpadSensitivity: Float = 1.4f,
    val nearestFiltering: Boolean = false,
    val displayStretch: Boolean = false,
    val clipboardSync: Boolean = true,
    val adjustResolution: Boolean = true,
    val prootNoSeccomp: Boolean = true,
    val extraEnvVars: String = "",
    val extraProotArgs: String = "",
    val defaultBootPolicy: DefaultBootPolicy = DefaultBootPolicy.LAST_USED,
    val lastBootTarget: BootTarget = BootTarget.DESKTOP_XFCE,
    val autoBootSeconds: Int = 0,
    val safeMode: Boolean = false,
    val gpuDriverMode: GpuDriverMode = GpuDriverMode.AUTO,
    val experimentalDri3: Boolean = false,
    val audioEnabled: Boolean = true,
    val shareAndroidStorage: Boolean = false,
    val executionBackend: ExecutionBackend = ExecutionBackend.PROOT,
    val selectedDistroId: String = DistroCatalog.UBUNTU_24_04_ARM64.id,
    val performanceProfile: PerformanceProfile = PerformanceProfile.BALANCED,
    val showStatsOverlay: Boolean = false,
    val externalDisplayEnabled: Boolean = true,
    val autostartScript: String = "",
    val ramTrimExclusions: String = "",
    val desktopEnvironment: DesktopEnvironment = DesktopEnvironment.XFCE4,
) {
    fun effectiveBootTarget(): BootTarget = when (defaultBootPolicy) {
        DefaultBootPolicy.LAST_USED -> lastBootTarget
        DefaultBootPolicy.DESKTOP_XFCE -> BootTarget.DESKTOP_XFCE
        DefaultBootPolicy.TERMINAL -> BootTarget.TERMINAL
    }

    fun toLorieViewConfig(): LorieViewConfig = LorieViewConfig().apply {
        displayResolutionMode = when (resolutionMode) {
            ResolutionMode.SCALED -> "scaled"
            ResolutionMode.EXACT_720P -> "exact"
            ResolutionMode.EXACT_1080P -> "exact"
        }
        displayScale = this@LunixisSettings.displayScale.coerceIn(50, 250)
        displayResolutionExact = when (resolutionMode) {
            ResolutionMode.EXACT_720P -> "1280x720"
            ResolutionMode.EXACT_1080P -> "1920x1080"
            ResolutionMode.SCALED -> "1280x720"
        }
        adjustResolution = this@LunixisSettings.adjustResolution
        displayStretch = this@LunixisSettings.displayStretch
        nearestFiltering = this@LunixisSettings.nearestFiltering
        clipboardEnable = this@LunixisSettings.clipboardSync
    }

    fun parseExtraEnvVars(): Map<String, String> {
        if (safeMode || extraEnvVars.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (rawLine in extraEnvVars.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            if (key.matches(ENV_KEY_REGEX)) {
                result[key] = value
            }
        }
        return result
    }

    fun parseExtraProotArgs(): List<String> {
        if (safeMode || extraProotArgs.isBlank()) return emptyList()
        return extraProotArgs.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
    }

    fun parseRamTrimExclusions(): List<String> {
        if (ramTrimExclusions.isBlank()) return emptyList()
        return ramTrimExclusions.split(EXCLUSION_SPLIT_REGEX)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it.matches(EXCLUSION_TOKEN_REGEX) }
            .distinct()
    }

    companion object {
        private val ENV_KEY_REGEX = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val EXCLUSION_SPLIT_REGEX = Regex("[,;\\s]+")
        private val EXCLUSION_TOKEN_REGEX = Regex("[a-z0-9._-]+")

        fun recommended(): LunixisSettings = LunixisSettings()
    }
}

class LunixisSettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "lunixis_uefi_prefs",
        Context.MODE_PRIVATE,
    )

    fun load(): LunixisSettings {
        return LunixisSettings(
            displayScale = prefs.getInt(KEY_SCALE, 100).coerceIn(75, 200),
            resolutionMode = enumValueOrDefault(prefs.getString(KEY_RES_MODE, null), ResolutionMode.SCALED),
            pointerMode = enumValueOrDefault(prefs.getString(KEY_POINTER_MODE, null), PointerMode.TOUCHPAD),
            touchpadSensitivity = prefs.getFloat(KEY_SENSITIVITY, 1.4f).coerceIn(0.6f, 3.0f),
            nearestFiltering = prefs.getBoolean(KEY_NEAREST, false),
            displayStretch = prefs.getBoolean(KEY_STRETCH, false),
            clipboardSync = prefs.getBoolean(KEY_CLIPBOARD, true),
            adjustResolution = prefs.getBoolean(KEY_ADJUST_RES, true),
            prootNoSeccomp = prefs.getBoolean(KEY_NO_SECCOMP, true),
            extraEnvVars = prefs.getString(KEY_EXTRA_ENV, "") ?: "",
            extraProotArgs = prefs.getString(KEY_EXTRA_PROOT, "") ?: "",
            defaultBootPolicy = enumValueOrDefault(prefs.getString(KEY_DEFAULT_POLICY, null), DefaultBootPolicy.LAST_USED),
            lastBootTarget = enumValueOrDefault(prefs.getString(KEY_LAST_TARGET, null), BootTarget.DESKTOP_XFCE),
            autoBootSeconds = prefs.getInt(KEY_AUTOBOOT_SEC, 0).let { if (it in listOf(0, 3, 5)) it else 0 },
            safeMode = prefs.getBoolean(KEY_SAFE_MODE, false),
            gpuDriverMode = enumValueOrDefault(prefs.getString(KEY_GPU_DRIVER_MODE, null), GpuDriverMode.AUTO),
            experimentalDri3 = prefs.getBoolean(KEY_EXPERIMENTAL_DRI3, false),
            audioEnabled = prefs.getBoolean(KEY_AUDIO_ENABLED, true),
            shareAndroidStorage = prefs.getBoolean(KEY_SHARE_STORAGE, false),
            executionBackend = enumValueOrDefault(prefs.getString(KEY_EXECUTION_BACKEND, null), ExecutionBackend.PROOT),
            selectedDistroId = prefs.getString(KEY_DISTRO_ID, null)?.takeIf { it.isNotBlank() }
                ?: DistroCatalog.UBUNTU_24_04_ARM64.id,
            performanceProfile = enumValueOrDefault(prefs.getString(KEY_PERF_PROFILE, null), PerformanceProfile.BALANCED),
            showStatsOverlay = prefs.getBoolean(KEY_SHOW_STATS, false),
            externalDisplayEnabled = prefs.getBoolean(KEY_EXT_DISPLAY, true),
            autostartScript = prefs.getString(KEY_AUTOSTART_SCRIPT, "") ?: "",
            ramTrimExclusions = prefs.getString(KEY_RAM_TRIM_EXCLUSIONS, "") ?: "",
            desktopEnvironment = enumValueOrDefault(prefs.getString(KEY_DESKTOP_ENV, null), DesktopEnvironment.XFCE4),
        )
    }

    fun save(settings: LunixisSettings) {
        prefs.edit()
            .putInt(KEY_SCALE, settings.displayScale)
            .putString(KEY_RES_MODE, settings.resolutionMode.name)
            .putString(KEY_POINTER_MODE, settings.pointerMode.name)
            .putFloat(KEY_SENSITIVITY, settings.touchpadSensitivity)
            .putBoolean(KEY_NEAREST, settings.nearestFiltering)
            .putBoolean(KEY_STRETCH, settings.displayStretch)
            .putBoolean(KEY_CLIPBOARD, settings.clipboardSync)
            .putBoolean(KEY_ADJUST_RES, settings.adjustResolution)
            .putBoolean(KEY_NO_SECCOMP, settings.prootNoSeccomp)
            .putString(KEY_EXTRA_ENV, settings.extraEnvVars)
            .putString(KEY_EXTRA_PROOT, settings.extraProotArgs)
            .putString(KEY_DEFAULT_POLICY, settings.defaultBootPolicy.name)
            .putString(KEY_LAST_TARGET, settings.lastBootTarget.name)
            .putInt(KEY_AUTOBOOT_SEC, settings.autoBootSeconds)
            .putBoolean(KEY_SAFE_MODE, settings.safeMode)
            .putString(KEY_GPU_DRIVER_MODE, settings.gpuDriverMode.name)
            .putBoolean(KEY_EXPERIMENTAL_DRI3, settings.experimentalDri3)
            .putBoolean(KEY_AUDIO_ENABLED, settings.audioEnabled)
            .putBoolean(KEY_SHARE_STORAGE, settings.shareAndroidStorage)
            .putString(KEY_EXECUTION_BACKEND, settings.executionBackend.name)
            .putString(KEY_DISTRO_ID, settings.selectedDistroId)
            .putString(KEY_PERF_PROFILE, settings.performanceProfile.name)
            .putBoolean(KEY_SHOW_STATS, settings.showStatsOverlay)
            .putBoolean(KEY_EXT_DISPLAY, settings.externalDisplayEnabled)
            .putString(KEY_AUTOSTART_SCRIPT, settings.autostartScript)
            .putString(KEY_RAM_TRIM_EXCLUSIONS, settings.ramTrimExclusions)
            .putString(KEY_DESKTOP_ENV, settings.desktopEnvironment.name)
            .apply()
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String?, default: T): T {
        if (name.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    private companion object {
        const val KEY_SCALE = "display_scale"
        const val KEY_RES_MODE = "resolution_mode"
        const val KEY_POINTER_MODE = "pointer_mode"
        const val KEY_SENSITIVITY = "touchpad_sensitivity"
        const val KEY_NEAREST = "nearest_filtering"
        const val KEY_STRETCH = "display_stretch"
        const val KEY_CLIPBOARD = "clipboard_sync"
        const val KEY_ADJUST_RES = "adjust_resolution"
        const val KEY_NO_SECCOMP = "proot_no_seccomp"
        const val KEY_EXTRA_ENV = "extra_env"
        const val KEY_EXTRA_PROOT = "extra_proot"
        const val KEY_DEFAULT_POLICY = "default_boot_policy"
        const val KEY_LAST_TARGET = "last_boot_target"
        const val KEY_AUTOBOOT_SEC = "autoboot_seconds"
        const val KEY_SAFE_MODE = "safe_mode"
        const val KEY_GPU_DRIVER_MODE = "gpu_driver_mode"
        const val KEY_EXPERIMENTAL_DRI3 = "experimental_dri3"
        const val KEY_AUDIO_ENABLED = "audio_enabled"
        const val KEY_SHARE_STORAGE = "share_android_storage"
        const val KEY_EXECUTION_BACKEND = "execution_backend"
        const val KEY_DISTRO_ID = "selected_distro_id"
        const val KEY_PERF_PROFILE = "performance_profile"
        const val KEY_SHOW_STATS = "show_stats_overlay"
        const val KEY_EXT_DISPLAY = "external_display_enabled"
        const val KEY_AUTOSTART_SCRIPT = "autostart_script"
        const val KEY_RAM_TRIM_EXCLUSIONS = "ram_trim_exclusions"
        const val KEY_DESKTOP_ENV = "desktop_environment"
    }
}
