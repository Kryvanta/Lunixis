// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.display

import android.view.Display
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalDisplayDetectorTest {

    @Test
    fun identifiesExternalAndWifiDisplaysAndRejectsBuiltInOrDexVirtual() {
        assertTrue(ExternalDisplayDetector.isExternalDisplayType(ExternalDisplayDetector.TYPE_EXTERNAL, 0, "HDMI"))
        assertTrue(ExternalDisplayDetector.isExternalDisplayType(ExternalDisplayDetector.TYPE_WIFI, 0, "Miracast"))
        assertFalse(ExternalDisplayDetector.isExternalDisplayType(1, Display.FLAG_PRESENTATION, "Built-in Secondary"))
        assertFalse(ExternalDisplayDetector.isExternalDisplayType(5, Display.FLAG_PRESENTATION, "Desktop"))
        assertTrue(ExternalDisplayDetector.isExternalDisplayType(null, Display.FLAG_PRESENTATION, "HDMI Screen"))
        assertFalse(ExternalDisplayDetector.isExternalDisplayType(null, Display.FLAG_PRESENTATION, "Desktop"))
        assertFalse(ExternalDisplayDetector.isExternalDisplayType(null, 0, "Unknown"))
    }
}
