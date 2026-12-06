// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopCursorMathTest {

    @Test
    fun mapsX11CursorAcrossLetterboxedViewport() {
        val pos = mapCursorToView(
            cursorX = 640f,
            cursorY = 360f,
            srcLeft = 0f,
            srcTop = 0f,
            srcWidth = 1280f,
            srcHeight = 720f,
            vpLeft = 40,
            vpTop = 100,
            vpWidth = 1000,
            vpHeight = 560,
        )!!
        assertEquals(540f, pos.first, 0.01f)
        assertEquals(380f, pos.second, 0.01f)
    }

    @Test
    fun returnsNullForZeroDimensions() {
        assertNull(mapCursorToView(10f, 10f, 0f, 0f, 0f, 720f, 0, 0, 100, 100))
        assertNull(mapCursorToView(10f, 10f, 0f, 0f, 1280f, 720f, 0, 0, 0, 100))
    }
}
