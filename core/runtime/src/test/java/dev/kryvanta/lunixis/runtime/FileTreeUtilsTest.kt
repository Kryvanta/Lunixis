package dev.kryvanta.lunixis.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class FileTreeUtilsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun parsesMountInfoAndDetectsSdcardBindMount() {
        val mountInfo = """
            24 1 253:1 / /data rw,relatime - ext4 /dev/block/dm-1 rw
            99 24 0:50 / /data/user/0/dev.kryvanta.lunixis/files/rootfs/ubuntu-24.04/mnt/sdcard rw - fuse /dev/fuse rw
        """.trimIndent()
        val mounts = parseMountPointsFromMountInfo(mountInfo)
        val target = File("/data/data/dev.kryvanta.lunixis/files/rootfs/ubuntu-24.04")
        val active = findActiveMountsUnder(target, mounts)
        assertEquals(1, active.size)
        assertTrue(active.first().endsWith("/mnt/sdcard"))
    }

    @Test
    fun assertNoActiveMountsThrowsWhenMounted() {
        val target = File("/data/user/0/dev.kryvanta.lunixis/files/rootfs/ubuntu")
        try {
            assertNoActiveMountsUnder(target, listOf("/data/user/0/dev.kryvanta.lunixis/files/rootfs/ubuntu/proc"))
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("active mountpoint"))
        }
    }

    @Test
    fun deleteTreeNoFollowRemovesFilesInsideTarget() {
        val dir = tmp.newFolder("rootfs")
        File(dir, "a/b.txt").apply { parentFile!!.mkdirs(); writeText("ok") }
        assertTrue(deleteTreeNoFollow(dir))
        assertFalse(dir.exists())
    }
}
