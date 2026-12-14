// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import dev.kryvanta.lunixis.runtime.DistroCatalog
import dev.kryvanta.lunixis.runtime.DistroEntry
import dev.kryvanta.lunixis.runtime.PackageManagerType
import dev.kryvanta.lunixis.runtime.ResumableDownloader
import dev.kryvanta.lunixis.runtime.TarGzArchiver
import dev.kryvanta.lunixis.runtime.TarGzExtractor
import dev.kryvanta.lunixis.runtime.assertNoActiveMountsUnder
import dev.kryvanta.lunixis.runtime.deleteTreeNoFollow
import dev.kryvanta.lunixis.runtime.isWithinDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.atomic.AtomicBoolean

sealed interface InstallState {
    data object NotInstalled : InstallState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long?) : InstallState
    data object Verifying : InstallState
    data class Extracting(val entries: Int, val currentEntry: String) : InstallState
    data class Ready(
        val installedDesktops: Set<DesktopEnvironment>,
    ) : InstallState {
        fun isDesktopReady(de: DesktopEnvironment): Boolean = de in installedDesktops
    }
    data class Error(val message: String) : InstallState
}

data class RootfsBackupInfo(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
)

/**
 * Manages download, SHA-256 verification, safe extraction, and desktop availability
 * checks for the Ubuntu 24.04 ARM64 PRoot rootfs.
 */
class DistroRepository(
    private val prootEnv: PRootEnvironment,
    private val downloader: ResumableDownloader = ResumableDownloader(),
    private val extractor: TarGzExtractor = TarGzExtractor(),
    private val archiver: TarGzArchiver = TarGzArchiver(),
) {
    private val entry: DistroEntry
        get() = prootEnv.activeDistro
    private val downloadsDir: File = File(prootEnv.filesRoot, "downloads")
    private val archiveFile: File
        get() = File(downloadsDir, "${entry.id}.tar.gz")
    private val receiptFile: File
        get() = File(prootEnv.rootfsDir, ".lunixis_installed")
    private val stagingDir: File
        get() = File(prootEnv.rootfsDir.parentFile ?: prootEnv.filesRoot, ".${prootEnv.rootfsDir.name}.staging")
    private val backupDir: File
        get() = File(prootEnv.rootfsDir.parentFile ?: prootEnv.filesRoot, ".${prootEnv.rootfsDir.name}.backup")
    val backupsDir: File = File(prootEnv.filesRoot, "backups")

    fun selectDistro(distroId: String): DistroEntry {
        val next = DistroCatalog.byId(distroId)
        prootEnv.activeDistro = next
        return next
    }

    fun listInstalledDistroIds(): Set<String> {
        val out = LinkedHashSet<String>()
        val rootfsRoot = File(prootEnv.filesRoot, "rootfs")
        for (d in DistroCatalog.ALL) {
            val dir = File(rootfsRoot, d.id)
            if (File(dir, ".lunixis_installed").isFile) {
                out.add(d.id)
            }
        }
        return out
    }

    fun currentState(): InstallState {
        val shellOk = hasGuestShell(prootEnv.rootfsDir, entry.shellPath)
        return if (receiptFile.isFile && shellOk) {
            InstallState.Ready(
                installedDesktops = installedDesktops(),
            )
        } else {
            InstallState.NotInstalled
        }
    }

    fun installedDesktops(): Set<DesktopEnvironment> =
        DesktopEnvironment.entries.filterTo(LinkedHashSet()) { isDesktopInstalled(it) }

    fun verifyRootfsIntegrity(de: DesktopEnvironment = DesktopEnvironment.XFCE4): List<String> {
        val issues = mutableListOf<String>()
        val root = prootEnv.rootfsDir
        if (!receiptFile.isFile) {
            issues += "Missing .lunixis_installed receipt"
        }
        val hasShell = hasGuestShell(root, entry.shellPath)
        if (!hasShell) {
            issues += "Missing guest shell (/bin/bash or /bin/sh)"
        }
        if (!File(root, "etc/resolv.conf").exists()) {
            issues += "Missing /etc/resolv.conf (DNS may fail)"
        }
        if (!File(root, "root").isDirectory) {
            issues += "Missing /root home directory"
        }
        if (!isDesktopInstalled(de)) {
            issues += "${de.label} desktop packages not installed yet"
        }
        if (prootEnv.filesRoot.usableSpace < MIN_FREE_STORAGE_BYTES) {
            issues += "Low free storage (< 150 MB)"
        }
        return issues
    }

    fun isXfceInstalled(): Boolean {
        val root = prootEnv.rootfsDir
        val hasCoreXfce = File(root, "usr/bin/startxfce4").exists() &&
            File(root, "usr/bin/xfwm4").exists() &&
            File(root, "usr/bin/thunar").exists()
        if (!hasCoreXfce) return false
        return if (entry.packageManager == PackageManagerType.APK) {
            true
        } else {
            File(root, "usr/bin/chromium").exists() &&
                File(root, "usr/bin/mousepad").exists() &&
                File(root, "usr/bin/galculator").exists()
        }
    }

    fun isDesktopInstalled(de: DesktopEnvironment = DesktopEnvironment.XFCE4): Boolean {
        val root = prootEnv.rootfsDir
        return when (de) {
            DesktopEnvironment.XFCE4 -> isXfceInstalled()
            DesktopEnvironment.LXQT -> File(root, "usr/bin/startlxqt").exists()
            DesktopEnvironment.OPENBOX -> File(root, "usr/bin/openbox-session").exists()
            DesktopEnvironment.I3 -> File(root, "usr/bin/i3").exists()
        }
    }

    fun isTargetInstalled(target: BootTarget, de: DesktopEnvironment = DesktopEnvironment.XFCE4): Boolean = when (target) {
        BootTarget.TERMINAL -> currentState() is InstallState.Ready
        BootTarget.DESKTOP_XFCE -> currentState() is InstallState.Ready && isDesktopInstalled(de)
    }

    suspend fun installRootfs(
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onState: (InstallState) -> Unit,
    ): Result<InstallState.Ready> = withContext(Dispatchers.IO) {
        try {
            if (prootEnv.filesRoot.usableSpace < MIN_FREE_STORAGE_BYTES) {
                throw IOException("Insufficient storage: need at least 150 MB free")
            }
            downloadsDir.mkdirs()
            onState(InstallState.Downloading(0L, null))
            downloader.downloadAndVerify(
                url = entry.downloadUrl,
                destinationFile = archiveFile,
                expectedSha256 = entry.sha256,
                cancelled = cancelled,
                onProgress = { progress ->
                    val total = progress.totalBytes
                    if (total != null && progress.downloadedBytes >= total) {
                        onState(InstallState.Verifying)
                    } else {
                        onState(InstallState.Downloading(progress.downloadedBytes, total))
                    }
                },
            )

            onState(InstallState.Extracting(0, ""))
            prootEnv.rootfsDir.parentFile?.mkdirs()
            deleteTreeNoFollow(stagingDir)
            stagingDir.mkdirs()

            extractor.extract(
                archiveFile = archiveFile,
                targetDir = stagingDir,
                isCancelled = { cancelled.get() },
            ) { ext ->
                onState(InstallState.Extracting(ext.entriesExtracted, ext.currentEntry))
            }

            val hasShell = hasGuestShell(stagingDir)
            if (!hasShell) {
                throw IOException("Extracted archive missing shell (/bin/bash or /bin/sh)")
            }

            swapStagingIntoPlace(stagingDir, prootEnv.rootfsDir, backupDir)

            prootEnv.prepareRootfs()
            receiptFile.writeText("id=${entry.id}\nversion=${entry.version}\nsha256=${entry.sha256}\n")
            archiveFile.delete()

            val ready = InstallState.Ready(
                installedDesktops = installedDesktops(),
            )
            onState(ready)
            Result.success(ready)
        } catch (t: Throwable) {
            val err = InstallState.Error(t.message ?: t.javaClass.simpleName)
            onState(err)
            Result.failure(t)
        } finally {
            deleteTreeNoFollow(stagingDir)
        }
    }

    private fun swapStagingIntoPlace(staging: File, target: File, backup: File) {
        assertNoActiveMountsUnder(target)
        assertNoActiveMountsUnder(backup)
        deleteTreeNoFollow(backup)
        val targetPath = target.toPath()
        val movedExisting = if (Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(targetPath)) {
            if (!target.renameTo(backup)) {
                throw IOException("Could not prepare existing rootfs for replacement")
            }
            true
        } else {
            false
        }
        if (!staging.renameTo(target)) {
            if (movedExisting) {
                backup.renameTo(target)
            }
            throw IOException("Could not activate staged rootfs")
        }
        if (movedExisting) {
            deleteTreeNoFollow(backup)
        }
    }

    suspend fun cleanCaches(): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        val aptArchives = File(prootEnv.rootfsDir, "var/cache/apt/archives")
        aptArchives.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".deb")) {
                val len = file.length()
                if (file.delete()) freed += len
            }
        }
        downloadsDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val len = file.length()
                if (file.delete()) freed += len
            }
        }
        freed
    }

    suspend fun deleteRootfs(): InstallState = withContext(Dispatchers.IO) {
        assertNoActiveMountsUnder(prootEnv.rootfsDir)
        assertNoActiveMountsUnder(backupDir)
        if (!deleteTreeNoFollow(prootEnv.rootfsDir)) {
            throw IOException("Could not remove rootfs directory safely (active mount or locked files)")
        }
        deleteTreeNoFollow(stagingDir)
        deleteTreeNoFollow(backupDir)
        archiveFile.delete()
        File(downloadsDir, "${archiveFile.name}.part").delete()
        InstallState.NotInstalled
    }

    fun listBackups(): List<RootfsBackupInfo> {
        if (!backupsDir.isDirectory) return emptyList()
        val prefix = "lunixis-${entry.id}-backup-"
        return backupsDir.listFiles { f ->
            f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".tar.gz")
        }?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                RootfsBackupInfo(
                    file = f,
                    name = f.name,
                    sizeBytes = f.length(),
                    modifiedMs = f.lastModified(),
                )
            }.orEmpty()
    }

    fun latestBackupFile(): File? = listBackups().firstOrNull()?.file

    fun deleteBackup(file: File): Boolean {
        if (!isWithinDirectory(backupsDir, file)) return false
        return runCatching { file.canonicalFile.delete() }.getOrDefault(false)
    }

    suspend fun exportBackupToStream(file: File, outputStream: java.io.OutputStream): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!isWithinDirectory(backupsDir, file) || !file.isFile) {
                    throw IOException("Backup file not found")
                }
                var copied = 0L
                val buf = ByteArray(64 * 1024)
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        outputStream.write(buf, 0, n)
                        copied += n
                    }
                    outputStream.flush()
                }
                copied
            }
        }

    suspend fun importBackupFromStream(displayName: String, inputStream: java.io.InputStream): Result<RootfsBackupInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                backupsDir.mkdirs()
                val header = ByteArray(2)
                var headerRead = 0
                while (headerRead < 2) {
                    val n = inputStream.read(header, headerRead, 2 - headerRead)
                    if (n <= 0) break
                    headerRead += n
                }
                if (headerRead < 2 || header[0] != 0x1f.toByte() || header[1] != 0x8b.toByte()) {
                    throw IOException("Invalid backup archive (expected gzip .tar.gz file)")
                }
                val baseTag = displayName
                    .substringAfterLast('/')
                    .substringAfterLast('\\')
                    .removeSuffix(".tar.gz")
                    .removeSuffix(".tgz")
                    .replace(BACKUP_TAG_SANITIZE_REGEX, "-")
                    .trim('-')
                    .take(20)
                    .ifEmpty { "imported" }
                val targetFile = File(backupsDir, "lunixis-${entry.id}-backup-$baseTag-${System.currentTimeMillis()}.tar.gz")
                val tmpFile = File(backupsDir, ".${targetFile.name}.part")
                try {
                    tmpFile.outputStream().use { out ->
                        out.write(header, 0, 2)
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inputStream.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                        out.flush()
                    }
                    if (!tmpFile.renameTo(targetFile)) {
                        throw IOException("Could not finalize imported backup")
                    }
                    RootfsBackupInfo(
                        file = targetFile,
                        name = targetFile.name,
                        sizeBytes = targetFile.length(),
                        modifiedMs = targetFile.lastModified(),
                    )
                } finally {
                    if (tmpFile.exists()) tmpFile.delete()
                }
            }
        }

    suspend fun backupRootfs(customTag: String? = null): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (currentState() !is InstallState.Ready) {
                throw IOException("Rootfs is not installed for ${entry.displayName}")
            }
            backupsDir.mkdirs()
            val safeTag = (customTag ?: "")
                .trim()
                .replace(BACKUP_TAG_SANITIZE_REGEX, "-")
                .trim('-')
                .take(24)
            val tagPart = if (safeTag.isNotEmpty()) "$safeTag-" else ""
            val outFile = File(backupsDir, "lunixis-${entry.id}-backup-$tagPart${System.currentTimeMillis()}.tar.gz")
            archiver.archiveDirectory(prootEnv.rootfsDir, outFile)
            outFile
        }
    }

    suspend fun importCustomRootfsArchive(archiveFile: File): Result<InstallState.Ready> = withContext(Dispatchers.IO) {
        val lower = archiveFile.name.lowercase()
        val validExt = lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ||
            lower.endsWith(".tar.xz") || lower.endsWith(".txz")
        if (!validExt) {
            return@withContext Result.failure(IOException("Unsupported archive extension (expected .tar.gz or .tar.xz)"))
        }
        restoreRootfs(archiveFile)
    }

    suspend fun restoreRootfs(sourceArchive: File): Result<InstallState.Ready> = withContext(Dispatchers.IO) {
        try {
            if (!sourceArchive.isFile) {
                throw IOException("Backup archive not found: ${sourceArchive.absolutePath}")
            }
            deleteTreeNoFollow(stagingDir)
            stagingDir.mkdirs()
            extractor.extract(sourceArchive, stagingDir)
            val hasShell = hasGuestShell(stagingDir)
            if (!hasShell) {
                throw IOException("Invalid rootfs backup: missing shell binary")
            }
            prootEnv.rootfsDir.parentFile?.mkdirs()
            swapStagingIntoPlace(stagingDir, prootEnv.rootfsDir, backupDir)
            prootEnv.prepareRootfs()
            if (!receiptFile.isFile) {
                receiptFile.writeText("id=${entry.id}\nversion=${entry.version}\nsha256=${entry.sha256}\n")
            }
            Result.success(InstallState.Ready(installedDesktops = installedDesktops()))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            deleteTreeNoFollow(stagingDir)
        }
    }

    companion object {
        private const val MIN_FREE_STORAGE_BYTES = 150L * 1024L * 1024L
        private val BACKUP_TAG_SANITIZE_REGEX = Regex("[^A-Za-z0-9_-]")

        internal fun hasGuestShell(root: File, preferredPath: String? = null): Boolean {
            if (!preferredPath.isNullOrBlank() && File(root, preferredPath.trimStart('/')).exists()) {
                return true
            }
            return File(root, "bin/bash").exists() ||
                File(root, "usr/bin/bash").exists() ||
                File(root, "bin/sh").exists()
        }
    }
}
