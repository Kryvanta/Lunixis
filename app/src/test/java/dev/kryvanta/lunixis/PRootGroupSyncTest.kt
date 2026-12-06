// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PRootGroupSyncTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesProcessGidsAndCurrentGid() {
        val status = """
            Name:	bash
            Uid:	10347	10347	10347	10347
            Gid:	10347	10347	10347	10347
            Groups:	3003 9997 20347 50347
        """.trimIndent()

        val gids = PRootEnvironment.parseProcessGids(status, currentGid = 10347)
        assertEquals(listOf(10347, 3003, 9997, 20347, 50347), gids)
    }

    @Test
    fun mergesOnlyMissingGidsIntoEtcGroup() {
        val initial = "root:x:0:\nusers:x:100:\n"
        val merged = PRootEnvironment.mergeMissingGidsIntoEtcGroup(
            initial,
            listOf(0, 3003, 9997, 20347, 50347),
        )!!

        assertTrue(merged.contains("aid_inet:x:3003:root\n"))
        assertTrue(merged.contains("aid_everybody:x:9997:root\n"))
        assertTrue(merged.contains("aid_gid_20347:x:20347:root\n"))
        assertTrue(merged.contains("aid_gid_50347:x:50347:root\n"))

        // Second pass should return null (idempotent, no duplicates).
        assertNull(PRootEnvironment.mergeMissingGidsIntoEtcGroup(merged, listOf(3003, 9997, 20347, 50347)))
    }

    @Test
    fun deleteTreeNoFollowDeletesSymlinksWithoutTouchingExternalTarget() {
        val outsideDir = tempFolder.newFolder("outside")
        val secretFile = File(outsideDir, "secret.txt").apply { writeText("keep") }

        val targetTree = tempFolder.newFolder("rootfs_tree")
        val nestedDir = File(targetTree, "sub").apply { mkdirs() }
        File(nestedDir, "data.txt").writeText("remove")
        Files.createSymbolicLink(File(targetTree, "escape").toPath(), outsideDir.toPath())

        DistroRepository.deleteTreeNoFollow(targetTree)

        assertFalse(targetTree.exists())
        assertTrue(secretFile.exists())
        assertEquals("keep", secretFile.readText())
    }
}
