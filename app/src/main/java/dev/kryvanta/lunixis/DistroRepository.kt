// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import dev.kryvanta.koreon.runtime.DistroCatalog
import dev.kryvanta.koreon.runtime.DistroEntry
import dev.kryvanta.koreon.runtime.PackageManagerType
import dev.kryvanta.koreon.runtime.ResumableDownloader
import dev.kryvanta.koreon.runtime.TarGzArchiver
import dev.kryvanta.koreon.runtime.TarGzExtractor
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
        val xfceInstalled: Boolean,
    ) : InstallState
    data class Error(val message: String) : InstallState
}

/**
 * Manages download, SHA-256 verification, safe extraction, and desktop availability
 * checks for the Ubuntu 24.04 ARM64 PRoot rootfs.
 */
class DistroRepository(
    private val prootEnv: PRootEnvironment,
    private val defaultEntry: DistroEntry = DistroCatalog.UBUNTU_24_04_ARM64,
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
        get() = File(prootEnv.rootfsDir, ".koreon_installed")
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
            if (File(dir, ".koreon_installed").isFile) {
                out.add(d.id)
            }
        }
        return out
    }

    fun currentState(): InstallState {
        val shellOk = File(prootEnv.rootfsDir, entry.shellPath.trimStart('/')).exists() ||
            File(prootEnv.rootfsDir, "bin/bash").exists() ||
            File(prootEnv.rootfsDir, "bin/sh").exists()
        return if (receiptFile.isFile && shellOk) {
            InstallState.Ready(
                xfceInstalled = isXfceInstalled(),
            )
        } else {
            InstallState.NotInstalled
        }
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

    fun isTargetInstalled(target: BootTarget): Boolean = when (target) {
        BootTarget.TERMINAL -> currentState() is InstallState.Ready
        BootTarget.DESKTOP_XFCE -> currentState() is InstallState.Ready && isXfceInstalled()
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

            val hasShell = File(stagingDir, "bin/bash").exists() ||
                File(stagingDir, "usr/bin/bash").exists() ||
                File(stagingDir, "bin/sh").exists()
            if (!hasShell) {
                throw IOException("Extracted archive missing shell (/bin/bash or /bin/sh)")
            }

            swapStagingIntoPlace(stagingDir, prootEnv.rootfsDir, backupDir)

            prootEnv.prepareRootfs()
            receiptFile.writeText("id=${entry.id}\nversion=${entry.version}\nsha256=${entry.sha256}\n")
            archiveFile.delete()

            val ready = InstallState.Ready(
                xfceInstalled = isXfceInstalled(),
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
        deleteTreeNoFollow(prootEnv.rootfsDir)
        deleteTreeNoFollow(stagingDir)
        deleteTreeNoFollow(backupDir)
        archiveFile.delete()
        File(downloadsDir, "${archiveFile.name}.part").delete()
        InstallState.NotInstalled
    }

    fun latestBackupFile(): File? {
        if (!backupsDir.isDirectory) return null
        val prefix = "lunixis-${entry.id}-backup-"
        return backupsDir.listFiles { f ->
            f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".tar.gz")
        }?.maxByOrNull { it.lastModified() }
    }

    suspend fun backupRootfs(): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (currentState() !is InstallState.Ready) {
                throw IOException("Rootfs is not installed for ${entry.displayName}")
            }
            backupsDir.mkdirs()
            val outFile = File(backupsDir, "lunixis-${entry.id}-backup-${System.currentTimeMillis()}.tar.gz")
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
            val hasShell = File(stagingDir, "bin/bash").exists() ||
                File(stagingDir, "usr/bin/bash").exists() ||
                File(stagingDir, "bin/sh").exists()
            if (!hasShell) {
                throw IOException("Invalid rootfs backup: missing shell binary")
            }
            prootEnv.rootfsDir.parentFile?.mkdirs()
            swapStagingIntoPlace(stagingDir, prootEnv.rootfsDir, backupDir)
            prootEnv.prepareRootfs()
            if (!receiptFile.isFile) {
                receiptFile.writeText("id=${entry.id}\nversion=${entry.version}\nsha256=${entry.sha256}\n")
            }
            Result.success(InstallState.Ready(xfceInstalled = isXfceInstalled()))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            deleteTreeNoFollow(stagingDir)
        }
    }

    companion object {
        private const val MIN_FREE_STORAGE_BYTES = 150L * 1024L * 1024L

        internal fun deleteTreeNoFollow(dir: File) {
            dev.kryvanta.koreon.runtime.deleteTreeNoFollow(dir)
        }
    }
}
