package dev.kryvanta.lunixis.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GpuProbeTest {
    @Test
    fun autoPicksTurnipWhenKgslRwAndMesaInstalled() {
        val hw = GpuHardwareInfo(GpuVendor.ADRENO, "Adreno", kgslPresent = true, kgslReadWrite = true, recommendedMode = GpuDriverMode.TURNIP_ZINK)
        val cfg = GpuProbe.resolveConfig(GpuDriverMode.AUTO, hw, mesaInstalled = true)
        assertEquals(GpuDriverMode.TURNIP_ZINK, cfg.resolvedMode)
        assertEquals("zink", cfg.envVars["GALLIUM_DRIVER"])
        assertNull(cfg.warning)
    }

    @Test
    fun autoFallsBackToSoftwareWithoutKgslRw() {
        val hw = GpuHardwareInfo(GpuVendor.MALI, "Mali", kgslPresent = false, kgslReadWrite = false, recommendedMode = GpuDriverMode.SOFTWARE_LLVMPIPE)
        val cfg = GpuProbe.resolveConfig(GpuDriverMode.AUTO, hw, mesaInstalled = true)
        assertEquals(GpuDriverMode.SOFTWARE_LLVMPIPE, cfg.resolvedMode)
        assertEquals("1", cfg.envVars["LIBGL_ALWAYS_SOFTWARE"])
        assertNotNull(cfg.warning)
    }

    @Test
    fun safeModeForcesSoftware() {
        val hw = GpuHardwareInfo(GpuVendor.ADRENO, "Adreno", kgslPresent = true, kgslReadWrite = true, recommendedMode = GpuDriverMode.TURNIP_ZINK)
        val cfg = GpuProbe.resolveConfig(GpuDriverMode.TURNIP_ZINK, hw, mesaInstalled = true, safeMode = true)
        assertEquals(GpuDriverMode.SOFTWARE_LLVMPIPE, cfg.resolvedMode)
    }
}
