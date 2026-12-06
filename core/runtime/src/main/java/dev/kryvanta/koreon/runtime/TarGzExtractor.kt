// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

import android.system.ErrnoException
import android.system.Os
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.GZIPInputStream

class ArchiveSecurityException(message: String) : IOException(message)

interface TarFileOps {
    fun chmod(file: File, mode: Int)
    fun createSymlink(linkFile: File, target: String)
    fun createHardlink(linkFile: File, existingFile: File)
}

object AndroidTarFileOps : TarFileOps {
    override fun chmod(file: File, mode: Int) {
        try {
            Os.chmod(file.absolutePath, mode and 0x0FFF)
        } catch (_: Throwable) {
            file.setReadable((mode and 0b100_000_000) != 0, false)
            file.setWritable((mode and 0b010_000_000) != 0, true)
            file.setExecutable((mode and 0b001_000_000) != 0, false)
        }
    }

    override fun createSymlink(linkFile: File, target: String) {
        if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
            linkFile.delete()
        }
        try {
            Os.symlink(target, linkFile.absolutePath)
        } catch (e: Throwable) {
            if (e is LinkageError || (e is RuntimeException && e.message?.contains("not mocked") == true)) {
                Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Paths.get(target))
            } else {
                throw e
            }
        }
    }

    override fun createHardlink(linkFile: File, existingFile: File) {
        if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
            linkFile.delete()
        }
        try {
            Os.link(existingFile.absolutePath, linkFile.absolutePath)
        } catch (e: Throwable) {
            when {
                e is ErrnoException || e is SecurityException || e is UnsupportedOperationException -> {
                    copyHardlinkFallback(linkFile, existingFile)
                }
                e is LinkageError || (e is RuntimeException && e.message?.contains("not mocked") == true) -> {
                    try {
                        Files.createLink(linkFile.toPath(), existingFile.toPath())
                    } catch (_: IOException) {
                        copyHardlinkFallback(linkFile, existingFile)
                    } catch (_: UnsupportedOperationException) {
                        copyHardlinkFallback(linkFile, existingFile)
                    }
                }
                else -> throw e
            }
        }
    }

    internal fun copyHardlinkFallback(linkFile: File, existingFile: File) {
        val existingPath = existingFile.toPath()
        if (Files.isSymbolicLink(existingPath)) {
            val target = Files.readSymbolicLink(existingPath).toString()
            createSymlink(linkFile, target)
            return
        }
        existingFile.copyTo(linkFile, overwrite = true)
        try {
            val mode = Os.stat(existingFile.absolutePath).st_mode
            chmod(linkFile, mode)
        } catch (_: Throwable) {
            if (existingFile.canExecute()) {
                linkFile.setExecutable(true, false)
            }
        }
    }
}

data class ExtractProgress(
    val entriesExtracted: Int,
    val bytesExtracted: Long,
    val currentEntry: String,
)

/**
 * Hardened .tar.gz extractor for Linux rootfs archives.
 * Enforces path-traversal prevention, symlink/hardlink confinement inside [targetDir],
 * and entry/byte limits against archive bombs.
 */
class TarGzExtractor(
    private val maxEntries: Int = 250_000,
    private val maxTotalBytes: Long = 4L * 1024L * 1024L * 1024L,
    private val fileOps: TarFileOps = AndroidTarFileOps,
) {
    fun extract(
        archiveFile: File,
        targetDir: File,
        isCancelled: () -> Boolean = { false },
        stripLeadingComponents: Int = 0,
        onProgress: (ExtractProgress) -> Unit = {},
    ): ExtractProgress {
        BufferedInputStream(archiveFile.inputStream(), 64 * 1024).use { bis ->
            val tarStream: InputStream = when {
                archiveFile.name.endsWith(".tar.xz", ignoreCase = true) ||
                    archiveFile.name.endsWith(".txz", ignoreCase = true) -> XZInputStream(bis)
                archiveFile.name.endsWith(".tar.gz", ignoreCase = true) ||
                    archiveFile.name.endsWith(".tgz", ignoreCase = true) -> GZIPInputStream(bis, 64 * 1024)
                else -> bis
            }
            return extractTarStream(tarStream, targetDir, isCancelled, stripLeadingComponents, onProgress)
        }
    }

    private fun extractTarStream(
        tarStream: InputStream,
        targetDir: File,
        isCancelled: () -> Boolean = { false },
        stripLeadingComponents: Int = 0,
        onProgress: (ExtractProgress) -> Unit = {},
    ): ExtractProgress {
        targetDir.mkdirs()
        val rootPath = targetDir.toPath().toAbsolutePath().normalize()
        val realRoot = rootPath.toRealPath()
        val header = ByteArray(512)
        val ioBuffer = ByteArray(64 * 1024)
        var totalBytes = 0L
        var entries = 0
        var lastEntry = ""

        var paxPath: String? = null
        var paxLinkPath: String? = null
        var gnuLongName: String? = null
        var gnuLongLink: String? = null
        val pendingDirModes = ArrayList<Pair<File, Int>>()

        BufferedInputStream(tarStream, 64 * 1024).use { gz ->
            while (true) {
                if (isCancelled()) throw IOException("Extraction cancelled")
                val read = readFully(gz, header)
                if (read == 0) break
                if (read < 512) throw IOException("Truncated tar header")
                if (isAllZero(header)) break

                val typeFlag = header[156].toInt().toChar()
                val size = parseOctalOrBase256(header, 124, 12)
                if (size < 0) throw IOException("Negative tar entry size")

                when (typeFlag) {
                    'x' -> {
                        val payload = readPayloadBytes(gz, size, ioBuffer)
                        val attrs = parsePaxAttributes(payload)
                        paxPath = attrs["path"] ?: paxPath
                        paxLinkPath = attrs["linkpath"] ?: paxLinkPath
                        continue
                    }
                    'g' -> {
                        skipPayload(gz, size, ioBuffer)
                        continue
                    }
                    'L' -> {
                        gnuLongName = readPayloadBytes(gz, size, ioBuffer).toString(Charsets.UTF_8).trimEnd('\u0000')
                        continue
                    }
                    'K' -> {
                        gnuLongLink = readPayloadBytes(gz, size, ioBuffer).toString(Charsets.UTF_8).trimEnd('\u0000')
                        continue
                    }
                }

                entries++
                if (entries > maxEntries) {
                    throw ArchiveSecurityException("Archive exceeds max entry limit ($maxEntries)")
                }

                val rawName = paxPath ?: gnuLongName ?: buildUstarName(header)
                val rawLinkName = paxLinkPath ?: gnuLongLink ?: readAscii(header, 157, 100)
                paxPath = null
                paxLinkPath = null
                gnuLongName = null
                gnuLongLink = null

                val mode = parseOctalOrBase256(header, 100, 8).toInt()
                val cleanRelPath = stripComponents(normalizeRelativePath(rawName), stripLeadingComponents)
                if (cleanRelPath.isEmpty()) {
                    skipPayload(gz, size, ioBuffer)
                    continue
                }

                val destPath = rootPath.resolve(cleanRelPath).normalize()
                if (!destPath.startsWith(rootPath) || destPath == rootPath) {
                    throw ArchiveSecurityException("Blocked path traversal entry: $rawName")
                }
                ensureSafeAncestors(rootPath, realRoot, destPath)
                val destFile = destPath.toFile()
                lastEntry = cleanRelPath

                when (typeFlag) {
                    '5' -> {
                        if (!Files.isSymbolicLink(destPath)) {
                            destFile.mkdirs()
                            pendingDirModes.add(destFile to mode)
                        }
                        skipPayload(gz, size, ioBuffer)
                    }
                    '0', '\u0000' -> {
                        totalBytes += size
                        if (totalBytes > maxTotalBytes) {
                            throw ArchiveSecurityException("Archive exceeds max extracted size ($maxTotalBytes bytes)")
                        }
                        destFile.parentFile?.mkdirs()
                        if (destFile.exists() || Files.isSymbolicLink(destPath)) {
                            destFile.delete()
                        }
                        FileOutputStream(destFile).use { out ->
                            copyExact(gz, out, size, ioBuffer, isCancelled)
                        }
                        skipPadding(gz, size, ioBuffer)
                        fileOps.chmod(destFile, mode)
                    }
                    '2' -> {
                        validateSymlinkTarget(rootPath, destPath, rawLinkName)
                        destFile.parentFile?.mkdirs()
                        fileOps.createSymlink(destFile, rawLinkName)
                        skipPayload(gz, size, ioBuffer)
                    }
                    '1' -> {
                        val linkRel = stripComponents(normalizeRelativePath(rawLinkName), stripLeadingComponents)
                        if (linkRel.isEmpty()) {
                            throw ArchiveSecurityException("Empty hardlink target after stripping prefix: $rawLinkName")
                        }
                        val linkTarget = rootPath.resolve(linkRel).normalize()
                        if (!linkTarget.startsWith(rootPath) || linkTarget == rootPath) {
                            throw ArchiveSecurityException("Blocked hardlink outside target dir: $rawLinkName")
                        }
                        ensureSafeAncestors(rootPath, realRoot, linkTarget)
                        destFile.parentFile?.mkdirs()
                        fileOps.createHardlink(destFile, linkTarget.toFile())
                        skipPayload(gz, size, ioBuffer)
                    }
                    else -> {
                        // Device nodes ('3','4'), FIFOs ('6'), etc. cannot be created without root in PRoot.
                        skipPayload(gz, size, ioBuffer)
                    }
                }

                if (entries % 200 == 0) {
                    onProgress(ExtractProgress(entries, totalBytes, lastEntry))
                }
            }
        }

        // Apply directory permissions bottom-up so read-only dirs do not block child extraction.
        for ((dir, mode) in pendingDirModes.asReversed()) {
            fileOps.chmod(dir, mode)
        }

        val finalProgress = ExtractProgress(entries, totalBytes, lastEntry)
        onProgress(finalProgress)
        return finalProgress
    }

    private fun normalizeRelativePath(raw: String): String {
        val trimmed = raw.trim().replace('\\', '/')
        if (trimmed.startsWith("/")) {
            throw ArchiveSecurityException("Absolute archive path blocked: $raw")
        }
        val segments = trimmed.split('/')
        val out = ArrayList<String>(segments.size)
        for (seg in segments) {
            when (seg) {
                "", "." -> Unit
                ".." -> throw ArchiveSecurityException("Path traversal '..' blocked: $raw")
                else -> out.add(seg)
            }
        }
        return out.joinToString("/")
    }

    private fun stripComponents(relPath: String, count: Int): String {
        if (count <= 0 || relPath.isEmpty()) return relPath
        val parts = relPath.split('/')
        if (parts.size <= count) return ""
        return parts.drop(count).joinToString("/")
    }

    private fun validateSymlinkTarget(
        rootPath: java.nio.file.Path,
        linkPath: java.nio.file.Path,
        rawTarget: String,
    ) {
        if (rawTarget.isEmpty()) {
            throw ArchiveSecurityException("Empty symlink target")
        }
        val normalizedTarget = if (rawTarget.startsWith("/")) {
            // Inside a Linux rootfs, absolute symlinks (e.g. /bin/sh -> /usr/bin/dash) resolve relative to rootfs root.
            rootPath.resolve(rawTarget.trimStart('/')).normalize()
        } else {
            val parent = linkPath.parent ?: rootPath
            parent.resolve(rawTarget).normalize()
        }
        if (!normalizedTarget.startsWith(rootPath)) {
            throw ArchiveSecurityException("Blocked symlink escaping target dir: $rawTarget")
        }
    }

    private fun ensureSafeAncestors(
        rootPath: java.nio.file.Path,
        realRoot: java.nio.file.Path,
        destPath: java.nio.file.Path,
    ) {
        val rel = rootPath.relativize(destPath)
        var current = rootPath
        for (i in 0 until rel.nameCount - 1) {
            current = current.resolve(rel.getName(i))
            if (Files.isSymbolicLink(current)) {
                val symTarget = Files.readSymbolicLink(current)
                if (symTarget.isAbsolute) {
                    throw ArchiveSecurityException(
                        "Blocked extraction through absolute symlink ancestor: $current to $symTarget",
                    )
                }
                if (Files.exists(current)) {
                    val realCur = current.toRealPath()
                    if (!realCur.startsWith(realRoot)) {
                        throw ArchiveSecurityException(
                            "Blocked extraction through escaping symlink ancestor: $current to $realCur",
                        )
                    }
                } else {
                    val lexical = (current.parent ?: rootPath).resolve(symTarget).normalize()
                    if (!lexical.startsWith(rootPath)) {
                        throw ArchiveSecurityException(
                            "Blocked extraction through escaping symlink ancestor: $current to $symTarget",
                        )
                    }
                }
            }
        }
    }

    private fun buildUstarName(header: ByteArray): String {
        val name = readAscii(header, 0, 100)
        val prefix = readAscii(header, 345, 155)
        return if (prefix.isNotEmpty()) "$prefix/$name" else name
    }

    private fun readAscii(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = offset + length
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctalOrBase256(buf: ByteArray, offset: Int, length: Int): Long {
        val first = buf[offset].toInt() and 0xFF
        if ((first and 0x80) != 0) {
            var value = 0L
            for (i in 1 until length) {
                value = (value shl 8) or (buf[offset + i].toLong() and 0xFF)
            }
            return value
        }
        val str = readAscii(buf, offset, length).trim()
        if (str.isEmpty()) return 0L
        return str.toLong(8)
    }

    private fun parsePaxAttributes(data: ByteArray): Map<String, String> {
        val map = HashMap<String, String>()
        var idx = 0
        while (idx < data.size) {
            val space = indexOfByte(data, idx, ' '.code.toByte())
            if (space <= idx) break
            val recLen = String(data, idx, space - idx, Charsets.US_ASCII).toIntOrNull() ?: break
            val recEnd = idx + recLen
            if (recEnd > data.size || recEnd <= space + 1) break
            val eq = indexOfByte(data, space + 1, '='.code.toByte(), recEnd)
            if (eq > space + 1) {
                val key = String(data, space + 1, eq - (space + 1), Charsets.UTF_8)
                val value = String(data, eq + 1, recEnd - 1 - (eq + 1), Charsets.UTF_8)
                map[key] = value
            }
            idx = recEnd
        }
        return map
    }

    private fun indexOfByte(data: ByteArray, start: Int, target: Byte, end: Int = data.size): Int {
        for (i in start until end) {
            if (data[i] == target) return i
        }
        return -1
    }

    private fun readPayloadBytes(input: InputStream, size: Long, ioBuffer: ByteArray): ByteArray {
        if (size > 1024 * 1024) throw ArchiveSecurityException("Metadata record too large: $size")
        val bytes = ByteArray(size.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val r = input.read(bytes, offset, bytes.size - offset)
            if (r <= 0) throw IOException("Unexpected EOF in tar metadata")
            offset += r
        }
        skipPadding(input, size, ioBuffer)
        return bytes
    }

    private fun copyExact(
        input: InputStream,
        output: FileOutputStream,
        size: Long,
        buffer: ByteArray,
        isCancelled: () -> Boolean = { false },
    ) {
        var remaining = size
        while (remaining > 0) {
            if (isCancelled()) throw IOException("Extraction cancelled")
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val r = input.read(buffer, 0, toRead)
            if (r <= 0) throw IOException("Unexpected EOF while extracting entry")
            output.write(buffer, 0, r)
            remaining -= r
        }
    }

    private fun skipPayload(input: InputStream, size: Long, buffer: ByteArray) {
        skipExact(input, size, buffer)
        skipPadding(input, size, buffer)
    }

    private fun skipPadding(input: InputStream, size: Long, buffer: ByteArray) {
        val rem = (512 - (size % 512)) % 512
        if (rem > 0) skipExact(input, rem, buffer)
    }

    private fun skipExact(input: InputStream, count: Long, buf: ByteArray) {
        var rem = count
        while (rem > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (r <= 0) throw IOException("Unexpected EOF while skipping tar bytes")
            rem -= r
        }
    }

    private fun readFully(input: InputStream, dst: ByteArray): Int {
        var total = 0
        while (total < dst.size) {
            val r = input.read(dst, total, dst.size - total)
            if (r < 0) return total
            total += r
        }
        return total
    }

    private fun isAllZero(block: ByteArray): Boolean {
        for (b in block) {
            if (b != 0.toByte()) return false
        }
        return true
    }
}
