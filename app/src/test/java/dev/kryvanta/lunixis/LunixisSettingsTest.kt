// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import dev.kryvanta.koreon.gpu.GpuDriverMode
import dev.kryvanta.koreon.runtime.DistroCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LunixisSettingsTest {

    @Test
    fun toLorieViewConfigMapsResolutionAndScale() {
        val settings = LunixisSettings(
            displayScale = 125,
            resolutionMode = ResolutionMode.EXACT_1080P,
            nearestFiltering = true,
            displayStretch = true,
            clipboardSync = false,
            adjustResolution = false,
        )
        val cfg = settings.toLorieViewConfig()
        assertEquals("exact", cfg.displayResolutionMode)
        assertEquals(125, cfg.displayScale)
        assertEquals("1920x1080", cfg.displayResolutionExact)
        assertTrue(cfg.nearestFiltering)
        assertTrue(cfg.displayStretch)
        assertEquals(false, cfg.clipboardEnable)
        assertEquals(false, cfg.adjustResolution)
    }

    @Test
    fun parsesExtraEnvAndProotArgsAndHonorsSafeMode() {
        val settings = LunixisSettings(
            extraEnvVars = "# comment\nLANG=vi_VN.UTF-8\nFOO=bar=baz\ninvalid line\n",
            extraProotArgs = " -v 1  --kill-on-exit ",
            safeMode = false,
        )
        assertEquals(mapOf("LANG" to "vi_VN.UTF-8", "FOO" to "bar=baz"), settings.parseExtraEnvVars())
        assertEquals(listOf("-v", "1", "--kill-on-exit"), settings.parseExtraProotArgs())

        val safe = settings.copy(safeMode = true)
        assertTrue(safe.parseExtraEnvVars().isEmpty())
        assertTrue(safe.parseExtraProotArgs().isEmpty())
    }

    @Test
    fun phase2SettingsDefaultsAndOverridesWorkAsExpected() {
        val defaults = LunixisSettings()
        assertEquals(GpuDriverMode.AUTO, defaults.gpuDriverMode)
        assertTrue(defaults.audioEnabled)
        assertFalse(defaults.shareAndroidStorage)
        assertEquals(BootTarget.DESKTOP_XFCE, defaults.lastBootTarget)
        assertEquals(BootTarget.DESKTOP_XFCE, defaults.effectiveBootTarget())

        val custom = defaults.copy(
            gpuDriverMode = GpuDriverMode.TURNIP_ZINK,
            audioEnabled = false,
            shareAndroidStorage = true,
        )
        assertEquals(GpuDriverMode.TURNIP_ZINK, custom.gpuDriverMode)
        assertFalse(custom.audioEnabled)
        assertTrue(custom.shareAndroidStorage)
        assertEquals(ExecutionBackend.PROOT, defaults.executionBackend)
        assertEquals(ExecutionBackend.CHROOT_ROOT, custom.copy(executionBackend = ExecutionBackend.CHROOT_ROOT).executionBackend)
        assertEquals(DistroCatalog.UBUNTU_24_04_ARM64.id, defaults.selectedDistroId)
        assertEquals(PerformanceProfile.BALANCED, defaults.performanceProfile)
        assertFalse(defaults.showStatsOverlay)
        assertTrue(defaults.externalDisplayEnabled)

        val multi = defaults.copy(
            selectedDistroId = DistroCatalog.ALPINE_3_21_ARM64.id,
            performanceProfile = PerformanceProfile.MAX_PERFORMANCE,
            showStatsOverlay = true,
            externalDisplayEnabled = false,
        )
        assertEquals("alpine-3.21-arm64", multi.selectedDistroId)
        assertEquals(PerformanceProfile.MAX_PERFORMANCE, multi.performanceProfile)
        assertTrue(multi.showStatsOverlay)
        assertFalse(multi.externalDisplayEnabled)
        assertEquals("", defaults.autostartScript)
        assertEquals("/usr/sbin/sshd -p 2222", multi.copy(autostartScript = "/usr/sbin/sshd -p 2222").autostartScript)

        val headless = PRootEnvironment.buildHeadlessCommandScript(safeMode = false)
        assertTrue(headless.contains(".lunixis_autostart.sh"))
        assertTrue(headless.contains("sshd -p 2222"))
        val safeHeadless = PRootEnvironment.buildHeadlessCommandScript(safeMode = true)
        assertFalse(safeHeadless.contains(".lunixis_autostart.sh"))
    }

    @Test
    fun chrootScriptBindsVirtualFilesystemsAndCleansUpOnExit() {
        val script = PRootEnvironment.buildChrootScript(
            rootfs = "/data/user/0/dev.kryvanta.lunixis/files/rootfs/ubuntu-24.04-arm64",
            sharedTmp = "/data/user/0/dev.kryvanta.lunixis/files/tmp",
            shmDir = "/data/user/0/dev.kryvanta.lunixis/files/rootfs/ubuntu-24.04-arm64/root",
            sdcardDir = "/storage/emulated/0",
            guestArgs = listOf("/bin/bash", "-l"),
            envVars = listOf("DISPLAY=:0"),
        )
        assertTrue(script.contains("mount -t proc proc"))
        assertTrue(script.contains("mount -t sysfs sysfs"))
        assertTrue(script.contains("mount --bind /dev"))
        assertTrue(script.contains("mount --bind '/data/user/0/dev.kryvanta.lunixis/files/tmp' \"\$ROOTFS/tmp\""))
        assertTrue(script.contains("trap cleanup EXIT INT TERM"))
        assertTrue(script.contains("umount -l"))
        assertTrue(script.contains("chroot '/data/user/0/dev.kryvanta.lunixis/files/rootfs/ubuntu-24.04-arm64' /usr/bin/env -i 'DISPLAY=:0' '/bin/bash' '-l'"))
    }
}
