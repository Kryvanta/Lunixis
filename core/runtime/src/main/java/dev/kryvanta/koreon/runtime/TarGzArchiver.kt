// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

import android.system.Os
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.GZIPOutputStream

/**
 * Pure-Java POSIX ustar + GNU LongLink .tar.gz writer for backing up rootfs directories cleanly
 * without following symlinks outside the rootfs or descending into mounted pseudo-filesystems.
 */
class TarGzArchiver {

    fun archiveDirectory(
        sourceDir: File,
        outputFile: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (entries: Int, currentPath: String) -> Unit = { _, _ -> },
    ): Int {
        if (!sourceDir.isDirectory) {
            throw IOException("Source rootfs directory does not exist: ${sourceDir.absolutePath}")
        }
        outputFile.parentFile?.mkdirs()
        val tempOut = File(outputFile.parentFile, "${outputFile.name}.tmp")
        if (tempOut.exists()) tempOut.delete()

        val rootPath = sourceDir.toPath().toAbsolutePath().normalize()
        var entries = 0
        try {
            GZIPOutputStream(BufferedOutputStream(FileOutputStream(tempOut), 64 * 1024)).use { tarOut ->
                Files.walkFileTree(
                    rootPath,
                    object : SimpleFileVisitor<Path>() {
                        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (isCancelled()) throw IOException("Backup cancelled")
                            if (dir == rootPath) return FileVisitResult.CONTINUE
                            val rel = toTarRelPath(rootPath, dir)
                            if (shouldSkipRelativePath(rel)) {
                                return FileVisitResult.SKIP_SUBTREE
                            }
                            writeDirectoryEntry(tarOut, rel, readUnixMode(dir.toFile(), isDir = true))
                            entries++
                            if (entries % 200 == 0) onProgress(entries, rel)
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (isCancelled()) throw IOException("Backup cancelled")
                            val rel = toTarRelPath(rootPath, file)
                            if (shouldSkipRelativePath(rel)) {
                                return FileVisitResult.CONTINUE
                            }
                            if (Files.isSymbolicLink(file)) {
                                val target = Files.readSymbolicLink(file).toString()
                                writeSymlinkEntry(tarOut, rel, target)
                                entries++
                            } else if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                                writeRegularFileEntry(
                                    out = tarOut,
                                    relPath = rel,
                                    file = file.toFile(),
                                    mode = readUnixMode(file.toFile(), isDir = false),
                                    isCancelled = isCancelled,
                                )
                                entries++
                            }
                            if (entries % 200 == 0) onProgress(entries, rel)
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                            System.err.println("TarGzArchiver: skipping unreadable path $file: ${exc.message}")
                            return FileVisitResult.CONTINUE
                        }
                    },
                )
                // Two 512-byte zero blocks terminate the tar archive.
                tarOut.write(ByteArray(1024))
                tarOut.flush()
            }
            if (outputFile.exists() && !outputFile.delete()) {
                throw IOException("Cannot replace existing backup: ${outputFile.absolutePath}")
            }
            if (!tempOut.renameTo(outputFile)) {
                throw IOException("Cannot finalize backup archive: ${outputFile.absolutePath}")
            }
            onProgress(entries, outputFile.name)
            return entries
        } catch (t: Throwable) {
            tempOut.delete()
            throw t
        }
    }

    private fun toTarRelPath(rootPath: Path, entry: Path): String {
        val rel = rootPath.relativize(entry).toString().replace('\\', '/')
        return rel.trimStart('/')
    }

    private fun shouldSkipRelativePath(rel: String): Boolean {
        val clean = rel.trimEnd('/')
        return clean == "proc" || clean.startsWith("proc/") ||
            clean == "sys" || clean.startsWith("sys/") ||
            clean == "dev" || clean.startsWith("dev/") ||
            clean == "tmp" || clean.startsWith("tmp/") ||
            clean == "mnt/sdcard" || clean.startsWith("mnt/sdcard/") ||
            clean == "var/cache/apt/archives" || clean.startsWith("var/cache/apt/archives/")
    }

    private fun readUnixMode(file: File, isDir: Boolean): Int {
        return try {
            Os.lstat(file.absolutePath).st_mode and 0x0FFF
        } catch (_: Throwable) {
            when {
                isDir -> 493 // 0755
                file.canExecute() -> 493 // 0755
                else -> 420 // 0644
            }
        }
    }

    private fun writeDirectoryEntry(out: OutputStream, relPath: String, mode: Int) {
        val dirPath = if (relPath.endsWith("/")) relPath else "$relPath/"
        writeHeaderWithLongSupport(out, dirPath, null, '5', mode, 0L, 0L)
    }

    private fun writeSymlinkEntry(out: OutputStream, relPath: String, linkTarget: String) {
        writeHeaderWithLongSupport(out, relPath, linkTarget, '2', 511, 0L, 0L) // 0777
    }

    private fun writeRegularFileEntry(
        out: OutputStream,
        relPath: String,
        file: File,
        mode: Int,
        isCancelled: () -> Boolean,
    ) {
        val size = file.length()
        val mtimeSec = (file.lastModified() / 1000L).coerceAtLeast(0L)
        writeHeaderWithLongSupport(out, relPath, null, '0', mode, size, mtimeSec)

        val buf = ByteArray(32 * 1024)
        var remaining = size
        BufferedInputStream(FileInputStream(file), 32 * 1024).use { fis ->
            while (remaining > 0L) {
                if (isCancelled()) throw IOException("Backup cancelled")
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = fis.read(buf, 0, toRead)
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
        }
        if (remaining > 0L) {
            val zeroPad = ByteArray(minOf(4096L, remaining).toInt())
            while (remaining > 0L) {
                val chunk = minOf(zeroPad.size.toLong(), remaining).toInt()
                out.write(zeroPad, 0, chunk)
                remaining -= chunk
            }
        }
        val pad = ((512L - (size % 512L)) % 512L).toInt()
        if (pad > 0) {
            out.write(ByteArray(pad))
        }
    }

    private fun writeHeaderWithLongSupport(
        out: OutputStream,
        name: String,
        linkName: String?,
        typeFlag: Char,
        mode: Int,
        size: Long,
        mtimeSec: Long,
    ) {
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        if (nameBytes.size > 100) {
            writeLongBlock(out, 'L', nameBytes)
        }
        val linkBytes = linkName?.toByteArray(StandardCharsets.UTF_8)
        if (linkBytes != null && linkBytes.size > 100) {
            writeLongBlock(out, 'K', linkBytes)
        }

        val header = ByteArray(512)
        writeAscii(header, 0, 100, nameBytes)
        writeOctal(header, 100, 8, mode.toLong())
        writeOctal(header, 108, 8, 0L)
        writeOctal(header, 116, 8, 0L)
        writeOctal(header, 124, 12, size)
        writeOctal(header, 136, 12, mtimeSec)
        for (i in 148 until 156) {
            header[i] = ' '.code.toByte()
        }
        header[156] = typeFlag.code.toByte()
        if (linkBytes != null) {
            writeAscii(header, 157, 100, linkBytes)
        }
        val ustar = "ustar\u000000".toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(ustar, 0, header, 257, ustar.size)

        var sum = 0
        for (b in header) {
            sum += (b.toInt() and 0xFF)
        }
        writeOctal(header, 148, 7, sum.toLong())
        header[155] = 0
        out.write(header)
    }

    private fun writeLongBlock(out: OutputStream, typeFlag: Char, payloadBytes: ByteArray) {
        val withNull = ByteArray(payloadBytes.size + 1)
        System.arraycopy(payloadBytes, 0, withNull, 0, payloadBytes.size)
        val header = ByteArray(512)
        writeAscii(header, 0, 100, "././@LongLink".toByteArray(StandardCharsets.US_ASCII))
        writeOctal(header, 100, 8, 420L)
        writeOctal(header, 108, 8, 0L)
        writeOctal(header, 116, 8, 0L)
        writeOctal(header, 124, 12, withNull.size.toLong())
        writeOctal(header, 136, 12, 0L)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = typeFlag.code.toByte()
        val ustar = "ustar\u000000".toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(ustar, 0, header, 257, ustar.size)
        var sum = 0
        for (b in header) sum += (b.toInt() and 0xFF)
        writeOctal(header, 148, 7, sum.toLong())
        header[155] = 0
        out.write(header)
        out.write(withNull)
        val rem = (512 - (withNull.size % 512)) % 512
        if (rem > 0) out.write(ByteArray(rem))
    }

    private fun writeAscii(dst: ByteArray, off: Int, len: Int, src: ByteArray) {
        val copyLen = minOf(len, src.size)
        System.arraycopy(src, 0, dst, off, copyLen)
    }

    private fun writeOctal(dst: ByteArray, off: Int, len: Int, value: Long) {
        if (len <= 0) return
        val oct = java.lang.Long.toOctalString(value.coerceAtLeast(0L))
        val digits = len - 1
        for (i in 0 until digits) {
            dst[off + i] = '0'.code.toByte()
        }
        val start = (digits - oct.length).coerceAtLeast(0)
        val octOffset = (oct.length - digits).coerceAtLeast(0)
        for (i in start until digits) {
            dst[off + i] = oct[octOffset + (i - start)].code.toByte()
        }
        dst[off + len - 1] = 0
    }
}
