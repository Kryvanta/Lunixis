// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File
import java.util.Locale

enum class ThermalState {
    NORMAL,
    WARM,
    HOT,
}

enum class MemoryPressure {
    NORMAL,
    MODERATE,
    CRITICAL,
}

data class SystemStatsSnapshot(
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val cpuFreqMhz: Int,
    val cpuTempC: Float?,
    val batteryPct: Int?,
    val ramAvailMb: Long = (ramTotalMb - ramUsedMb).coerceAtLeast(0L),
    val lowMemory: Boolean = false,
)

/**
 * Lightweight host resource telemetry reader (RAM, CPU clock, battery thermal) for Lunixis HUD.
 */
object SystemStatsMonitor {

    fun thermalState(tempC: Float?): ThermalState {
        if (tempC == null) return ThermalState.NORMAL
        return when {
            tempC >= 48.0f -> ThermalState.HOT
            tempC >= 46.0f -> ThermalState.WARM
            else -> ThermalState.NORMAL
        }
    }

    fun memoryPressure(snapshot: SystemStatsSnapshot): MemoryPressure {
        if (snapshot.lowMemory) return MemoryPressure.CRITICAL
        if (snapshot.ramAvailMb in 1L..384L) return MemoryPressure.CRITICAL
        if (snapshot.ramTotalMb > 0L) {
            if (snapshot.ramAvailMb * 100L <= snapshot.ramTotalMb * 10L) return MemoryPressure.CRITICAL
            if (snapshot.ramAvailMb * 100L <= snapshot.ramTotalMb * 20L) return MemoryPressure.MODERATE
        }
        if (snapshot.ramAvailMb in 1L..768L) return MemoryPressure.MODERATE
        return MemoryPressure.NORMAL
    }

    fun sample(context: Context): SystemStatsSnapshot {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        var ramTotalMb = 0L
        var ramUsedMb = 0L
        var ramAvailMb = 0L
        var lowMemory = false
        if (am != null) {
            am.getMemoryInfo(memInfo)
            ramTotalMb = memInfo.totalMem / (1024L * 1024L)
            ramAvailMb = (memInfo.availMem.coerceAtLeast(0L)) / (1024L * 1024L)
            ramUsedMb = (ramTotalMb - ramAvailMb).coerceAtLeast(0L)
            lowMemory = memInfo.lowMemory
        }

        val freqMhz = readCpuFreqMhz()
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val tempRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val tempC = if (tempRaw != null && tempRaw != Int.MIN_VALUE) parseDeciCelsius(tempRaw) else null
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else null

        return SystemStatsSnapshot(
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            cpuFreqMhz = freqMhz,
            cpuTempC = tempC,
            batteryPct = batteryPct,
            ramAvailMb = ramAvailMb,
            lowMemory = lowMemory,
        )
    }

    private fun readCpuFreqMhz(): Int {
        val paths = listOf(
            "/sys/devices/system/cpu/cpu7/cpufreq/scaling_cur_freq",
            "/sys/devices/system/cpu/cpu6/cpufreq/scaling_cur_freq",
            "/sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq",
            "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq",
        )
        var peakMhz = 0
        for (path in paths) {
            val raw = runCatching { File(path).readText() }.getOrNull() ?: continue
            val mhz = parseKhzToMhz(raw)
            if (mhz > peakMhz) peakMhz = mhz
        }
        return peakMhz
    }

    internal fun parseKhzToMhz(raw: String?): Int {
        val khz = raw?.trim()?.toLongOrNull() ?: return 0
        if (khz <= 0L) return 0
        return (khz / 1000L).toInt()
    }

    internal fun parseDeciCelsius(deciCelsius: Int): Float? {
        if (deciCelsius <= -200 || deciCelsius >= 1500) return null
        return deciCelsius / 10f
    }

    internal fun formatHudLine(snapshot: SystemStatsSnapshot): String {
        val parts = ArrayList<String>(4)
        if (snapshot.ramTotalMb > 0L) {
            parts.add("RAM ${snapshot.ramUsedMb}/${snapshot.ramTotalMb}MB")
        }
        if (snapshot.cpuFreqMhz > 0) {
            parts.add("CPU ${snapshot.cpuFreqMhz}MHz")
        }
        if (snapshot.cpuTempC != null) {
            parts.add(String.format(Locale.US, "%.1fC", snapshot.cpuTempC))
        }
        if (snapshot.batteryPct != null) {
            parts.add("${snapshot.batteryPct}%")
        }
        val base = if (parts.isEmpty()) "Lunixis HUD" else parts.joinToString(" | ")
        val flags = buildString {
            if (thermalState(snapshot.cpuTempC) == ThermalState.HOT) append(" [HOT]")
            if (memoryPressure(snapshot) == MemoryPressure.CRITICAL) append(" [LOW RAM]")
        }
        return "$base$flags"
    }
}
