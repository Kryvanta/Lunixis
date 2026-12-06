// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuProbeTest {

    private val adrenoHw = GpuHardwareInfo(
        vendor = GpuVendor.ADRENO,
        deviceLabel = "Qualcomm Adreno (KGSL RW)",
        kgslPresent = true,
        kgslReadWrite = true,
        recommendedMode = GpuDriverMode.TURNIP_ZINK,
    )

    private val maliHw = GpuHardwareInfo(
        vendor = GpuVendor.MALI,
        deviceLabel = "ARM Mali",
        kgslPresent = false,
        kgslReadWrite = false,
        recommendedMode = GpuDriverMode.SOFTWARE_LLVMPIPE,
    )

    @Test
    fun autoSelectsTurnipZinkOnAdrenoWithKgslReadWriteAndMesaInstalled() {
        val cfg = GpuProbe.resolveConfig(
            requestedMode = GpuDriverMode.AUTO,
            hardware = adrenoHw,
            mesaInstalled = true,
            safeMode = false,
        )

        assertEquals(GpuDriverMode.TURNIP_ZINK, cfg.resolvedMode)
        assertTrue(cfg.isHardwareAccelerated)
        assertFalse(cfg.envVars.containsKey("LIBGL_ALWAYS_SOFTWARE"))
        assertEquals("/opt/lunixis-mesa/lib", cfg.envVars["LD_LIBRARY_PATH"])
        assertEquals(
            "/opt/lunixis-mesa/share/vulkan/icd.d/freedreno_icd.aarch64.json",
            cfg.envVars["VK_ICD_FILENAMES"],
        )
        assertEquals("zink", cfg.envVars["GALLIUM_DRIVER"])
        assertEquals("zink", cfg.envVars["MESA_LOADER_DRIVER_OVERRIDE"])
    }

    @Test
    fun autoFallsBackToSoftwareOnMaliWithWarning() {
        val cfg = GpuProbe.resolveConfig(
            requestedMode = GpuDriverMode.AUTO,
            hardware = maliHw,
            mesaInstalled = true,
            safeMode = false,
        )

        assertEquals(GpuDriverMode.SOFTWARE_LLVMPIPE, cfg.resolvedMode)
        assertFalse(cfg.isHardwareAccelerated)
        assertEquals("1", cfg.envVars["LIBGL_ALWAYS_SOFTWARE"])
        assertNotNull(cfg.warning)
    }

    @Test
    fun safeModeOverridesTurnipZinkToSoftware() {
        val cfg = GpuProbe.resolveConfig(
            requestedMode = GpuDriverMode.TURNIP_ZINK,
            hardware = adrenoHw,
            mesaInstalled = true,
            safeMode = true,
        )

        assertEquals(GpuDriverMode.SOFTWARE_LLVMPIPE, cfg.resolvedMode)
        assertFalse(cfg.isHardwareAccelerated)
        assertEquals("1", cfg.envVars["LIBGL_ALWAYS_SOFTWARE"])
    }

    @Test
    fun missingMesaBundleFallsBackCleanly() {
        val cfg = GpuProbe.resolveConfig(
            requestedMode = GpuDriverMode.TURNIP_ZINK,
            hardware = adrenoHw,
            mesaInstalled = false,
            safeMode = false,
        )

        assertEquals(GpuDriverMode.SOFTWARE_LLVMPIPE, cfg.resolvedMode)
        assertFalse(cfg.isHardwareAccelerated)
        assertNotNull(cfg.warning)
    }
}
