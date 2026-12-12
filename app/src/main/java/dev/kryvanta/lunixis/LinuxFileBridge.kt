// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.kryvanta.lunixis.runtime.deleteTreeNoFollow
import dev.kryvanta.lunixis.runtime.isWithinDirectory
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class LinuxFileEntry(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val modifiedMs: Long,
)

/**
 * Safe in-app file manager for exchanging files directly between Android and `<rootfs>/root`.
 */
object LinuxFileBridge {

    private const val IO_BUFFER_SIZE = 256 * 1024

    fun homeDir(rootfsDir: File): File = File(rootfsDir, "root").apply { mkdirs() }

    fun resolveSafeHomeDir(rootfsDir: File, relDir: String): File? {
        val home = homeDir(rootfsDir)
        val clean = relDir.trim().trim('/')
        if (clean.isEmpty()) return home
        for (seg in clean.split('/')) {
            if (seg == ".." || seg == "." || seg.isEmpty()) return null
        }
        val cand = File(home, clean)
        return if (isWithinDirectory(home, cand, allowEqual = true)) {
            runCatching { cand.canonicalFile }.getOrNull()
        } else {
            null
        }
    }

    fun sanitizeFilename(raw: String?): String {
        val cleaned = (raw ?: "")
            .trim()
            .replace('/', '_')
            .replace('\\', '_')
            .filter { ch -> ch.code >= 32 && ch.code != 127 }
            .trimStart('.', '_')
            .trim()
        val safe = if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "file" else cleaned
        return if (safe.length > 180) safe.take(180) else safe
    }

    fun listDirectory(rootfsDir: File, relDir: String = ""): List<LinuxFileEntry> {
        val dir = resolveSafeHomeDir(rootfsDir, relDir) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        return children
            .filter { !it.name.startsWith(".") }
            .map { f ->
                LinuxFileEntry(
                    file = f,
                    name = f.name,
                    sizeBytes = if (f.isDirectory) 0L else f.length(),
                    isDirectory = f.isDirectory,
                    modifiedMs = f.lastModified(),
                )
            }
            .sortedWith(compareBy<LinuxFileEntry> { !it.isDirectory }.thenByDescending { it.modifiedMs })
    }

    fun uniqueTarget(root: File, name: String): File {
        val clean = sanitizeFilename(name)
        var candidate = File(root, clean)
        if (!candidate.exists()) return candidate
        val dot = clean.lastIndexOf('.')
        val (base, ext) = if (dot > 0) clean.substring(0, dot) to clean.substring(dot) else clean to ""
        var idx = 2
        while (candidate.exists()) {
            candidate = File(root, "$base ($idx)$ext")
            idx++
        }
        return candidate
    }

    fun importUriToDirectory(context: Context, rootfsDir: File, relDir: String, uri: Uri): Result<File> = runCatching {
        val targetDir = resolveSafeHomeDir(rootfsDir, relDir)?.apply { mkdirs() }
            ?: throw IllegalArgumentException("Invalid directory path")
        val displayName = resolveDisplayName(context, uri)
        val cleanName = sanitizeFilename(displayName)
        val temp = File(targetDir, ".import-${UUID.randomUUID()}.part")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Cannot open selected URI")
            input.use { src ->
                BufferedOutputStream(FileOutputStream(temp), IO_BUFFER_SIZE).use { dst ->
                    src.copyTo(dst, bufferSize = IO_BUFFER_SIZE)
                    dst.flush()
                }
            }
            val dest = uniqueTarget(targetDir, cleanName)
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }
            dest
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    fun exportFileToUri(context: Context, source: File, targetUri: Uri): Result<Long> = runCatching {
        var total = 0L
        source.inputStream().use { src ->
            val output = context.contentResolver.openOutputStream(targetUri)
                ?: throw IllegalStateException("Cannot write destination URI")
            BufferedOutputStream(output, IO_BUFFER_SIZE).use { dst ->
                val buf = ByteArray(IO_BUFFER_SIZE)
                while (true) {
                    val n = src.read(buf)
                    if (n <= 0) break
                    dst.write(buf, 0, n)
                    total += n
                }
                dst.flush()
            }
        }
        total
    }

    fun deleteHomeEntry(rootfsDir: File, target: File): Boolean {
        val homeDir = File(rootfsDir, "root")
        if (!isWithinDirectory(homeDir, target)) return false
        deleteTreeNoFollow(target)
        return !target.exists()
    }

    internal fun resolveDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment
    }
}
