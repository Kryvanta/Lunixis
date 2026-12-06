// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPOutputStream

class TarGzExtractorSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractsRegularFilesAndInternalSymlinks() {
        val tarGz = buildTarGz(
            TarEntrySpec("usr/bin/hello", '0', "echo ok\n".toByteArray(), mode = 0b111_101_101),
            TarEntrySpec("bin/sh", '2', ByteArray(0), linkName = "/usr/bin/hello"),
        )
        val archive = tempFolder.newFile("valid.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs")

        val result = TarGzExtractor().extract(archive, outDir)
        assertEquals(2, result.entriesExtracted)
        val target = File(outDir, "usr/bin/hello")
        assertTrue(target.isFile)
        assertEquals("echo ok\n", target.readText())
        val symlink = File(outDir, "bin/sh").toPath()
        assertTrue(Files.isSymbolicLink(symlink))
        assertEquals("/usr/bin/hello", Files.readSymbolicLink(symlink).toString())
    }

    @Test(expected = ArchiveSecurityException::class)
    fun rejectsPathTraversal() {
        val tarGz = buildTarGz(
            TarEntrySpec("../../outside.txt", '0', "bad".toByteArray()),
        )
        val archive = tempFolder.newFile("traversal.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs")

        TarGzExtractor().extract(archive, outDir)
    }

    @Test(expected = ArchiveSecurityException::class)
    fun rejectsSymlinkEscapingTargetDir() {
        val tarGz = buildTarGz(
            TarEntrySpec("etc/escape", '2', ByteArray(0), linkName = "../../../../etc/passwd"),
        )
        val archive = tempFolder.newFile("escape_link.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs")

        TarGzExtractor().extract(archive, outDir)
    }

    @Test(expected = ArchiveSecurityException::class)
    fun rejectsArchiveExceedingMaxTotalBytes() {
        val tarGz = buildTarGz(
            TarEntrySpec("big.bin", '0', ByteArray(2048)),
        )
        val archive = tempFolder.newFile("bomb.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs")

        TarGzExtractor(maxTotalBytes = 1024L).extract(archive, outDir)
    }

    @Test
    fun extractsHardlinkAndCopyFallbackPreservesContentAndExecBit() {
        val tarGz = buildTarGz(
            TarEntrySpec("usr/bin/a", '0', "binary-a".toByteArray(), mode = 0b111_101_101),
            TarEntrySpec("usr/bin/b", '1', ByteArray(0), linkName = "usr/bin/a"),
        )
        val archive = tempFolder.newFile("hardlink.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs")

        val result = TarGzExtractor().extract(archive, outDir)
        assertEquals(2, result.entriesExtracted)
        val fileA = File(outDir, "usr/bin/a")
        val fileB = File(outDir, "usr/bin/b")
        assertEquals("binary-a", fileB.readText())

        // Also directly verify copyHardlinkFallback (used when Android SELinux blocks link(2) with EACCES).
        val copied = File(outDir, "usr/bin/c")
        AndroidTarFileOps.copyHardlinkFallback(copied, fileA)
        assertEquals("binary-a", copied.readText())
        assertTrue(copied.canExecute())
    }

    @Test(expected = ArchiveSecurityException::class)
    fun rejectsHardlinkOutsideTargetDir() {
        val tarGz = buildTarGz(
            TarEntrySpec("usr/bin/evil", '1', ByteArray(0), linkName = "../../etc/shadow"),
        )
        val archive = tempFolder.newFile("evil_hardlink.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs")

        TarGzExtractor().extract(archive, outDir)
    }

    @Test
    fun cancelsExtractionWhenIsCancelledTurnsTrue() {
        val tarGz = buildTarGz(
            TarEntrySpec("first.txt", '0', "one".toByteArray()),
            TarEntrySpec("second.txt", '0', "two".toByteArray()),
        )
        val archive = tempFolder.newFile("cancel.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs_cancel")
        val cancelled = AtomicBoolean(false)

        var threw = false
        try {
            TarGzExtractor().extract(
                archiveFile = archive,
                targetDir = outDir,
                isCancelled = {
                    val c = cancelled.get()
                    cancelled.set(true)
                    c
                },
            )
        } catch (e: IOException) {
            threw = e.message?.contains("cancelled", ignoreCase = true) == true
        }
        assertTrue(threw)
        assertTrue(File(outDir, "first.txt").exists())
        assertTrue(!File(outDir, "second.txt").exists())
    }

    @Test
    fun preservesExistingMergedUsrSymlinkWhenTarContainsDirectoryEntry() {
        val tarGz = buildTarGz(
            TarEntrySpec("usr/bin/hello", '0', "ok\n".toByteArray(), mode = 0b111_101_101),
            TarEntrySpec("bin", '2', ByteArray(0), linkName = "usr/bin"),
            TarEntrySpec("bin/", '5', ByteArray(0), mode = 0b111_101_101),
        )
        val archive = tempFolder.newFile("merged_usr.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("rootfs_merged")

        TarGzExtractor().extract(archive, outDir)
        val binPath = File(outDir, "bin").toPath()
        assertTrue(Files.isSymbolicLink(binPath))
        assertEquals("usr/bin", Files.readSymbolicLink(binPath).toString())
    }

    @Test
    fun stripsLeadingComponentsAndStillEnforcesPathSafety() {
        val tarGz = buildTarGz(
            TarEntrySpec("pkg-root/", '5', ByteArray(0), mode = 0b111_101_101),
            TarEntrySpec("pkg-root/lib/libdemo.so", '0', "so-bytes".toByteArray(), mode = 0b111_101_101),
        )
        val archive = tempFolder.newFile("strip.tar.gz").apply { writeBytes(tarGz) }
        val outDir = tempFolder.newFolder("mesa_out")

        TarGzExtractor().extract(archive, outDir, stripLeadingComponents = 1)
        val extracted = File(outDir, "lib/libdemo.so")
        assertTrue(extracted.isFile)
        assertEquals("so-bytes", extracted.readText())
    }

    private data class TarEntrySpec(
        val name: String,
        val typeFlag: Char,
        val data: ByteArray,
        val linkName: String = "",
        val mode: Int = 0b110_100_100,
    )

    private fun buildTarGz(vararg entries: TarEntrySpec): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            for (e in entries) {
                val hdr = ByteArray(512)
                writeAscii(hdr, 0, 100, e.name)
                writeOctal(hdr, 100, 8, e.mode.toLong())
                writeOctal(hdr, 108, 8, 0L)
                writeOctal(hdr, 116, 8, 0L)
                writeOctal(hdr, 124, 12, e.data.size.toLong())
                writeOctal(hdr, 136, 12, 0L)
                for (i in 148 until 156) hdr[i] = ' '.code.toByte()
                hdr[156] = e.typeFlag.code.toByte()
                writeAscii(hdr, 157, 100, e.linkName)
                writeAscii(hdr, 257, 6, "ustar")
                hdr[263] = '0'.code.toByte()
                hdr[264] = '0'.code.toByte()
                val sum = hdr.sumOf { it.toInt() and 0xFF }
                writeOctal(hdr, 148, 7, sum.toLong())
                gz.write(hdr)
                if (e.data.isNotEmpty()) {
                    gz.write(e.data)
                    val rem = (512 - (e.data.size % 512)) % 512
                    if (rem > 0) gz.write(ByteArray(rem))
                }
            }
            gz.write(ByteArray(1024))
        }
        return baos.toByteArray()
    }

    private fun writeAscii(buf: ByteArray, offset: Int, maxLen: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        System.arraycopy(bytes, 0, buf, offset, minOf(bytes.size, maxLen))
    }

    private fun writeOctal(buf: ByteArray, offset: Int, len: Int, value: Long) {
        val digits = value.toString(8).padStart(len - 1, '0')
        writeAscii(buf, offset, len - 1, digits)
        buf[offset + len - 1] = 0
    }
}
