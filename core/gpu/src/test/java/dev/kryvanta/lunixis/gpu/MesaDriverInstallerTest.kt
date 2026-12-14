// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MesaDriverInstallerTest {
    @Test
    fun installCustomZipTurnipOverlaysVulkanIcdAndWritesMarker() {
        val rootfs = Files.createTempDirectory("lunixis-mesa-test").toFile()
        try {
            val zipBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("meta.json"))
                    zos.write("""{"name":"Turnip-25.2.0"}""".toByteArray())
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("vulkan.adreno.so"))
                    zos.write(ByteArray(64) { 0x7f })
                    zos.closeEntry()
                }
            }.toByteArray()

            val result = MesaDriverInstaller.installCustomDriver(
                context = null,
                rootfsDir = rootfs,
                archiveName = "Turnip-25.2.0-R5.adpkg",
                inputStream = ByteArrayInputStream(zipBytes),
            )
            assertTrue("Expected success, got: ${result.exceptionOrNull()}", result.isSuccess)
            val status = result.getOrThrow()
            assertTrue(status.installed)
            assertTrue(status.custom)
            assertEquals("Custom: Turnip-25.2.0-R5.adpkg", status.label)
            assertTrue(MesaDriverInstaller.isInstalled(rootfs))

            val icd = File(rootfs, "opt/lunixis-mesa/share/vulkan/icd.d/freedreno_icd.aarch64.json").readText()
            assertTrue(icd.contains("/opt/lunixis-mesa/lib/vulkan.adreno.so"))
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun installCustomZipWithoutVulkanLibraryFails() {
        val rootfs = Files.createTempDirectory("lunixis-mesa-empty").toFile()
        try {
            val zipBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("readme.txt"))
                    zos.write("not a driver".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()

            val result = MesaDriverInstaller.installCustomDriver(
                context = null,
                rootfsDir = rootfs,
                archiveName = "empty.zip",
                inputStream = ByteArrayInputStream(zipBytes),
            )
            assertTrue(result.isFailure)
            assertFalse(MesaDriverInstaller.isInstalled(rootfs))
        } finally {
            rootfs.deleteRecursively()
        }
    }
}
