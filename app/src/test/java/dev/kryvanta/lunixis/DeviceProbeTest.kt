// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DeviceProbeTest {

    @Test
    fun scanDirectoryUsageCountsSinglePassAndSkipsProcAndSymlinks() {
        val tempRoot = Files.createTempDirectory("lunixis-probe-test").toFile()
        try {
            val rootfsDir = File(tempRoot, "rootfs/ubuntu-24.04-arm64")
            val downloadFile = File(tempRoot, "downloads/a.tar.gz").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(120))
            }
            val bashFile = File(rootfsDir, "usr/bin/bash").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(350))
            }
            val aptDebFile = File(rootfsDir, "var/cache/apt/archives/pkg.deb").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(80))
            }
            File(rootfsDir, "proc/fake").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(999))
            }
            File(rootfsDir, "sys/kernel").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(500))
            }
            File(rootfsDir, "dev/null").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(250))
            }
            val symlinkTarget = File(rootfsDir, "usr/bin/sh")
            Files.createSymbolicLink(symlinkTarget.toPath(), bashFile.toPath())

            val (appUsed, rootfsUsed, cacheBytes) = DeviceProbe.scanDirectoryUsage(
                filesRoot = tempRoot,
                rootfsDir = rootfsDir,
            )

            val expectedRootfs = bashFile.length() + aptDebFile.length()
            val expectedApp = downloadFile.length() + expectedRootfs
            val expectedCache = downloadFile.length() + aptDebFile.length()

            assertEquals(expectedApp, appUsed)
            assertEquals(expectedRootfs, rootfsUsed)
            assertEquals(expectedCache, cacheBytes)

            val cancelled = DeviceProbe.scanDirectoryUsage(
                filesRoot = tempRoot,
                rootfsDir = rootfsDir,
                isCancelled = { true },
            )
            assertEquals(Triple(0L, 0L, 0L), cancelled)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
