// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import dev.kryvanta.lunixis.gpu.GpuDriverMode
import dev.kryvanta.lunixis.gpu.GpuHardwareInfo
import dev.kryvanta.lunixis.gpu.GpuProbe
import dev.kryvanta.lunixis.gpu.GpuVendor
import java.io.File
import java.io.IOException
import java.util.Locale
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

data class VirtualizationCapabilities(
    val avfFeature: Boolean = false,
    val avfVmSupported: Boolean = false,
    val avfProtectedVmSupported: Boolean = false,
    val hypervisorVersion: String = "",
    val kvmDevicePresent: Boolean = false,
    val kvmDirectReadWrite: Boolean = false,
)

data class DeviceHardwareInfo(
    val model: String,
    val manufacturer: String,
    val androidVersion: String,
    val sdkInt: Int,
    val cpuCores: Int,
    val primaryAbi: String,
    val totalRamBytes: Long,
    val availRamBytes: Long,
    val kernelVersion: String,
    val gpuInfo: GpuHardwareInfo = GpuHardwareInfo(
        vendor = GpuVendor.UNKNOWN,
        deviceLabel = "Unknown",
        kgslPresent = false,
        kgslReadWrite = false,
        recommendedMode = GpuDriverMode.SOFTWARE_LLVMPIPE,
    ),
    val virtInfo: VirtualizationCapabilities = VirtualizationCapabilities(),
)

data class StorageStats(
    val appUsedBytes: Long,
    val rootfsUsedBytes: Long,
    val aptCacheBytes: Long,
    val freeBytes: Long,
    val totalBytes: Long,
    val isCalculated: Boolean = true,
)

object DeviceProbe {

    fun readHardwareInfo(context: Context): DeviceHardwareInfo {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        return DeviceHardwareInfo(
            model = Build.MODEL ?: "Android",
            manufacturer = Build.MANUFACTURER ?: "",
            androidVersion = Build.VERSION.RELEASE ?: "",
            sdkInt = Build.VERSION.SDK_INT,
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
            totalRamBytes = memInfo.totalMem,
            availRamBytes = memInfo.availMem,
            kernelVersion = System.getProperty("os.version") ?: "",
            gpuInfo = GpuProbe.detectHardware(),
            virtInfo = detectVirtualization(context),
        )
    }

    private fun detectVirtualization(context: Context): VirtualizationCapabilities {
        val avfFeature = runCatching {
            context.packageManager.hasSystemFeature("android.software.virtualization_framework")
        }.getOrDefault(false)
        val vmSupported = readBoolSystemProperty("ro.boot.hypervisor.vm.supported")
        val protectedSupported = readBoolSystemProperty("ro.boot.hypervisor.protected_vm.supported")
        val hvVersion = readSystemProperty("ro.boot.hypervisor.version")
        val kvmFile = File("/dev/kvm")
        val kvmPresent = kvmFile.exists()
        val kvmRw = kvmPresent && kvmFile.canRead() && kvmFile.canWrite()
        return VirtualizationCapabilities(
            avfFeature = avfFeature,
            avfVmSupported = vmSupported,
            avfProtectedVmSupported = protectedSupported,
            hypervisorVersion = hvVersion,
            kvmDevicePresent = kvmPresent,
            kvmDirectReadWrite = kvmRw,
        )
    }

    private fun readBoolSystemProperty(key: String): Boolean {
        val value = readSystemProperty(key).trim()
        return value == "1" || value.equals("true", ignoreCase = true)
    }

    private fun readSystemProperty(key: String): String =
        runCatching {
            val spClass = Class.forName("android.os.SystemProperties")
            val method = spClass.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, key, "") as? String)?.trim().orEmpty()
        }.getOrDefault("")

    fun readFastStorageStats(prootEnv: PRootEnvironment): StorageStats {
        val root = prootEnv.filesRoot
        val statFs = StatFs(root.absolutePath)
        return StorageStats(
            appUsedBytes = 0L,
            rootfsUsedBytes = 0L,
            aptCacheBytes = 0L,
            freeBytes = statFs.availableBytes,
            totalBytes = statFs.totalBytes,
            isCalculated = false,
        )
    }

    fun readStorageStats(
        prootEnv: PRootEnvironment,
        isCancelled: () -> Boolean = { false },
    ): StorageStats {
        val root = prootEnv.filesRoot
        val statFs = StatFs(root.absolutePath)
        val (appUsed, rootfsUsed, cacheBytes) = scanDirectoryUsage(
            filesRoot = root,
            rootfsDir = prootEnv.rootfsDir,
            isCancelled = isCancelled,
        )
        return StorageStats(
            appUsedBytes = appUsed,
            rootfsUsedBytes = rootfsUsed,
            aptCacheBytes = cacheBytes,
            freeBytes = statFs.availableBytes,
            totalBytes = statFs.totalBytes,
            isCalculated = !isCancelled(),
        )
    }

    internal fun scanDirectoryUsage(
        filesRoot: File,
        rootfsDir: File,
        isCancelled: () -> Boolean = { false },
    ): Triple<Long, Long, Long> {
        if (!filesRoot.exists() || isCancelled()) {
            return Triple(0L, 0L, 0L)
        }
        val rootfsPath = rootfsDir.toPath().toAbsolutePath().normalize()
        val aptCachePath = File(rootfsDir, "var/cache/apt/archives").toPath().toAbsolutePath().normalize()
        val downloadsPath = File(filesRoot, "downloads").toPath().toAbsolutePath().normalize()
        val skippedDirs: Set<Path> = setOf(
            File(rootfsDir, "proc").toPath().toAbsolutePath().normalize(),
            File(rootfsDir, "sys").toPath().toAbsolutePath().normalize(),
            File(rootfsDir, "dev").toPath().toAbsolutePath().normalize(),
        )

        var appUsed = 0L
        var rootfsUsed = 0L
        var cacheBytes = 0L
        var visited = 0

        val startPath = filesRoot.toPath().toAbsolutePath().normalize()
        runCatching {
            Files.walkFileTree(
                startPath,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if ((visited and 0xFF) == 0 && isCancelled()) {
                            return FileVisitResult.TERMINATE
                        }
                        visited++
                        if (dir in skippedDirs) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if ((visited and 0xFF) == 0 && isCancelled()) {
                            return FileVisitResult.TERMINATE
                        }
                        visited++
                        if (attrs.isSymbolicLink || !attrs.isRegularFile) {
                            return FileVisitResult.CONTINUE
                        }
                        val size = attrs.size()
                        appUsed += size
                        if (file.startsWith(rootfsPath)) {
                            rootfsUsed += size
                        }
                        if (file.startsWith(aptCachePath) || file.startsWith(downloadsPath)) {
                            cacheBytes += size
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        if (isCancelled()) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
                },
            )
        }
        return Triple(appUsed, rootfsUsed, cacheBytes)
    }

    fun detectBigCoreHexMask(): String {
        var total = 0
        val scores = LongArray(64)
        var maxScore = 0L
        for (cpu in 0 until 64) {
            var valScore = readFirstLong(File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq"))
            if (valScore <= 0L) {
                valScore = readFirstLong(File("/sys/devices/system/cpu/cpu$cpu/cpu_capacity"))
            }
            if (valScore <= 0L) {
                if (!File("/sys/devices/system/cpu/cpu$cpu/online").exists()) {
                    break
                }
                total++
                continue
            }
            scores[cpu] = valScore
            if (valScore > maxScore) {
                maxScore = valScore
            }
            total++
        }
        if (total <= 2 || total > 64 || maxScore <= 0L) {
            return ""
        }
        var mask = 0L
        var bigCount = 0
        for (i in 0 until total) {
            if (scores[i] > 0L && scores[i] * 10L >= maxScore * 6L) {
                mask = mask or (1L shl i)
                bigCount++
            }
        }
        if (bigCount < 2 || bigCount >= total || mask == 0L) {
            return ""
        }
        return java.lang.Long.toHexString(mask)
    }

    private fun readFirstLong(file: File): Long {
        if (!file.isFile || !file.canRead()) return 0L
        return runCatching {
            file.bufferedReader().use { it.readLine()?.trim()?.toLongOrNull() ?: 0L }
        }.getOrDefault(0L)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.1f GB", gb)
    }
}
