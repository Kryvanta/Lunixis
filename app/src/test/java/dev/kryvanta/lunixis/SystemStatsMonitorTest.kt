// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemStatsMonitorTest {

    @Test
    fun parsesKhzAndDeciCelsiusSafely() {
        assertEquals(2419, SystemStatsMonitor.parseKhzToMhz("2419200\n"))
        assertEquals(0, SystemStatsMonitor.parseKhzToMhz("invalid"))
        assertEquals(0, SystemStatsMonitor.parseKhzToMhz(null))

        assertEquals(36.5f, SystemStatsMonitor.parseDeciCelsius(365)!!, 0.01f)
        assertNull(SystemStatsMonitor.parseDeciCelsius(-999))
        assertNull(SystemStatsMonitor.parseDeciCelsius(5000))
    }

    @Test
    fun formatsCompactHudLine() {
        val line = SystemStatsMonitor.formatHudLine(
            SystemStatsSnapshot(
                ramUsedMb = 3200,
                ramTotalMb = 7800,
                cpuFreqMhz = 2100,
                cpuTempC = 38.4f,
                batteryPct = 82,
            ),
        )
        assertEquals("RAM 3200/7800MB | CPU 2100MHz | 38.4C | 82%", line)
    }
}
