// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.gpu

import android.content.Context
import android.system.Os
import android.util.Log
import dev.kryvanta.lunixis.runtime.TarGzExtractor
import dev.kryvanta.lunixis.runtime.deleteTreeNoFollow
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream

data class MesaDriverStatus(
    val installed: Boolean,
    val custom: Boolean,
    val label: String,
)

/**
 * Unpacks the bundled ARM64 Mesa Turnip (KGSL) + Zink driver bundle into
 * `<rootfs>/opt/lunixis-mesa`, and supports importing/resetting custom Turnip packages
 * (`.zip`, `.adpkg`, `.tar.xz`, `.tar.gz`).
 */
object MesaDriverInstaller {

    const val ASSET_NAME = "mesa-turnip-zink.tar.xz"
    const val GUEST_MESA_PATH = "/opt/lunixis-mesa"
    const val MARKER_FILE = ".lunixis_mesa_26_2_8"
    private const val BUNDLED_LABEL = "Bundled Mesa 26.2.8 (Turnip + Zink)"
    private const val MAX_CUSTOM_ZIP_BYTES = 128L * 1024L * 1024L
    private const val MAX_CUSTOM_ZIP_ENTRIES = 256
    private val SAFE_NAME_REGEX = Regex("[^a-zA-Z0-9._-]+")

    fun isInstalled(rootfsDir: File): Boolean {
        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")
        val libDir = File(mesaDir, "lib")
        val hasVulkanLib = File(libDir, "libvulkan_freedreno.so").isFile ||
            File(libDir, "vulkan.adreno.so").isFile
        return File(mesaDir, MARKER_FILE).isFile && hasVulkanLib
    }

    fun driverStatus(rootfsDir: File): MesaDriverStatus {
        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")
        val marker = File(mesaDir, MARKER_FILE)
        if (!isInstalled(rootfsDir)) {
            return MesaDriverStatus(installed = false, custom = false, label = "Not unpacked yet")
        }
        val lines = runCatching { marker.readLines() }.getOrDefault(emptyList())
        val map = lines.mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
        }.toMap()
        val isCustom = map["custom"] == "true"
        val name = map["name"].orEmpty().ifBlank { BUNDLED_LABEL }
        return MesaDriverStatus(
            installed = true,
            custom = isCustom,
            label = if (isCustom) "Custom: $name" else BUNDLED_LABEL,
        )
    }

    fun ensureInstalled(context: Context, rootfsDir: File): Boolean {
        if (!rootfsDir.isDirectory) return false
        if (isInstalled(rootfsDir)) return true

        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")
        return try {
            context.assets.open(ASSET_NAME).use { input ->
                if (mesaDir.exists() || Files.isSymbolicLink(mesaDir.toPath())) {
                    deleteTreeNoFollow(mesaDir)
                }
                TarGzExtractor().extractStream(
                    inputStream = input,
                    archiveName = ASSET_NAME,
                    targetDir = mesaDir,
                    stripLeadingComponents = 1,
                )
            }
            finalizeMesaDir(rootfsDir, mesaDir)
            if (File(mesaDir, "lib/libvulkan_freedreno.so").isFile) {
                File(mesaDir, MARKER_FILE).writeText("mesa=26.2.8\nturnip=kgsl\ncustom=false\n")
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            Log.e("MesaDriverInstaller", "Failed to install Mesa driver bundle", t)
            false
        }
    }

    fun resetToBundled(context: Context, rootfsDir: File): Boolean {
        if (!rootfsDir.isDirectory) return false
        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")
        if (mesaDir.exists() || Files.isSymbolicLink(mesaDir.toPath())) {
            deleteTreeNoFollow(mesaDir)
        }
        return ensureInstalled(context, rootfsDir)
    }

    fun installCustomDriver(
        context: Context?,
        rootfsDir: File,
        archiveName: String,
        inputStream: InputStream,
    ): Result<MesaDriverStatus> = runCatching {
        if (!rootfsDir.isDirectory) {
            throw IOException("Rootfs is not installed")
        }
        val lower = archiveName.lowercase()
        val safeLabel = archiveName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(SAFE_NAME_REGEX, "_")
            .take(48)
            .ifBlank { "turnip-custom" }
        val mesaDir = File(rootfsDir, "opt/lunixis-mesa")

        when {
            lower.endsWith(".zip") || lower.endsWith(".adpkg") -> {
                // Keep bundled Zink/OpenGL libraries intact; overlay the custom Turnip Vulkan ICD .so.
                if (context != null && !isInstalled(rootfsDir)) {
                    ensureInstalled(context, rootfsDir)
                }
                val libDir = File(mesaDir, "lib").apply { mkdirs() }
                val installedSo = extractCustomZipSo(inputStream, libDir)
                val primaryVulkanSo = installedSo.firstOrNull { it == "libvulkan_freedreno.so" }
                    ?: installedSo.firstOrNull { it.contains("vulkan", ignoreCase = true) && it.endsWith(".so") }
                    ?: throw IOException("No Vulkan Turnip .so library found inside $archiveName")
                writeIcdManifest(mesaDir, "$GUEST_MESA_PATH/lib/$primaryVulkanSo")
                finalizeMesaDir(rootfsDir, mesaDir)
                File(mesaDir, MARKER_FILE).writeText("custom=true\nname=$safeLabel\nso=$primaryVulkanSo\n")
            }

            lower.endsWith(".tar.xz") || lower.endsWith(".txz") ||
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> {
                val staging = File(rootfsDir, "opt/.lunixis-mesa-staging")
                deleteTreeNoFollow(staging)
                staging.mkdirs()
                try {
                    TarGzExtractor().extractStream(
                        inputStream = inputStream,
                        archiveName = archiveName,
                        targetDir = staging,
                        stripLeadingComponents = 1,
                    )
                    val stagedLibDir = File(staging, "lib")
                    val hasVulkan = File(stagedLibDir, "libvulkan_freedreno.so").isFile ||
                        File(stagedLibDir, "vulkan.adreno.so").isFile
                    if (!hasVulkan) {
                        throw IOException("Archive does not contain lib/libvulkan_freedreno.so or lib/vulkan.adreno.so")
                    }
                    if (mesaDir.exists() || Files.isSymbolicLink(mesaDir.toPath())) {
                        deleteTreeNoFollow(mesaDir)
                    }
                    if (!staging.renameTo(mesaDir)) {
                        throw IOException("Could not activate staged Mesa driver directory")
                    }
                    finalizeMesaDir(rootfsDir, mesaDir)
                    val primarySo = if (File(mesaDir, "lib/libvulkan_freedreno.so").isFile) {
                        "libvulkan_freedreno.so"
                    } else {
                        "vulkan.adreno.so"
                    }
                    val icdFile = File(mesaDir, "share/vulkan/icd.d/freedreno_icd.aarch64.json")
                    if (!icdFile.isFile) {
                        writeIcdManifest(mesaDir, "$GUEST_MESA_PATH/lib/$primarySo")
                    }
                    File(mesaDir, MARKER_FILE).writeText("custom=true\nname=$safeLabel\nso=$primarySo\n")
                } finally {
                    deleteTreeNoFollow(staging)
                }
            }

            else -> throw IOException("Unsupported driver archive (use .zip, .adpkg, .tar.xz, or .tar.gz)")
        }

        driverStatus(rootfsDir)
    }

    private fun extractCustomZipSo(inputStream: InputStream, libDir: File): List<String> {
        val extracted = mutableListOf<String>()
        var totalBytes = 0L
        var entryCount = 0
        val buf = ByteArray(16 * 1024)
        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_CUSTOM_ZIP_ENTRIES) {
                    throw IOException("Driver zip contains too many entries")
                }
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val baseName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                if (baseName.isEmpty() || baseName.contains("..") || !baseName.endsWith(".so")) {
                    zis.closeEntry()
                    continue
                }
                val outFile = File(libDir, baseName)
                if (!outFile.canonicalPath.startsWith(libDir.canonicalPath + File.separator)) {
                    throw IOException("Unsafe path in driver archive: ${entry.name}")
                }
                outFile.outputStream().use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        totalBytes += n
                        if (totalBytes > MAX_CUSTOM_ZIP_BYTES) {
                            throw IOException("Driver archive exceeds 128 MB limit")
                        }
                        out.write(buf, 0, n)
                    }
                }
                outFile.setExecutable(true, false)
                extracted.add(baseName)
                zis.closeEntry()
            }
        }
        return extracted
    }

    private fun writeIcdManifest(mesaDir: File, libraryPath: String) {
        val icdDir = File(mesaDir, "share/vulkan/icd.d").apply { mkdirs() }
        val icdFile = File(icdDir, "freedreno_icd.aarch64.json")
        icdFile.writeText(
            """
            {
                "ICD": {
                    "api_version": "1.3.296",
                    "library_path": "$libraryPath"
                },
                "file_format_version": "1.0.0"
            }
            """.trimIndent() + "\n",
        )
    }

    private fun finalizeMesaDir(rootfsDir: File, mesaDir: File) {
        val icdFile = File(mesaDir, "share/vulkan/icd.d/freedreno_icd.aarch64.json")
        if (icdFile.isFile) {
            val updated = icdFile.readText().replace("/opt/vexlin-mesa/", "$GUEST_MESA_PATH/")
            icdFile.writeText(updated)
        }
        // Keep compatibility with the compiled-in drirc.d prefix from the upstream bundle.
        val legacyLink = File(rootfsDir, "opt/vexlin-mesa")
        if (!Files.isSymbolicLink(legacyLink.toPath()) && !legacyLink.exists()) {
            runCatching { Os.symlink("lunixis-mesa", legacyLink.absolutePath) }
                .onFailure {
                    runCatching {
                        Files.createSymbolicLink(
                            legacyLink.toPath(),
                            java.nio.file.Paths.get("lunixis-mesa"),
                        )
                    }
                }
        }
    }
}
