// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class TarGzArchiverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripPreservesFilesLongPathsSymlinksAndSkipsProcTmp() {
        val src = tempFolder.newFolder("src-rootfs")
        File(src, "bin").mkdirs()
        val script = File(src, "bin/hello.sh")
        script.writeText("#!/bin/sh\necho ok\n")
        script.setExecutable(true, false)

        val deepDir = File(src, "usr/share/very_long_directory_name_segment_one/very_long_directory_name_segment_two/sub_segment_three")
        deepDir.mkdirs()
        val deepFile = File(deepDir, "configuration_data_with_long_filename_beyond_100_bytes.txt")
        deepFile.writeText("lunixis-backup-ok")

        Files.createSymbolicLink(File(src, "bin/sh").toPath(), File(src, "bin/hello.sh").name.let { java.nio.file.Paths.get(it) })

        // Pseudo-filesystems should be skipped cleanly.
        File(src, "proc").mkdirs()
        File(src, "proc/cmdline").writeText("secret")
        File(src, "tmp").mkdirs()
        File(src, "tmp/socket").writeText("ignored")

        val archive = File(tempFolder.root, "backup.tar.gz")
        val count = TarGzArchiver().archiveDirectory(src, archive)
        assertTrue(count >= 4)
        assertTrue(archive.isFile)

        val restored = tempFolder.newFolder("restored-rootfs")
        TarGzExtractor().extract(archive, restored)

        assertEquals("#!/bin/sh\necho ok\n", File(restored, "bin/hello.sh").readText())
        assertTrue(File(restored, "bin/hello.sh").canExecute())
        assertTrue(Files.isSymbolicLink(File(restored, "bin/sh").toPath()))
        assertEquals(
            "lunixis-backup-ok",
            File(restored, "usr/share/very_long_directory_name_segment_one/very_long_directory_name_segment_two/sub_segment_three/configuration_data_with_long_filename_beyond_100_bytes.txt").readText(),
        )
        assertFalse(File(restored, "proc/cmdline").exists())
        assertFalse(File(restored, "tmp/socket").exists())
    }
}
