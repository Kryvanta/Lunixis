// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.display

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class ExternalDisplayInfo(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
)

/**
 * Monitors physical wired (USB-C DP / HDMI) and wireless (Miracast / Smart View) displays,
 * ignoring built-in screens and virtual OEM desktop overlays.
 */
class ExternalDisplayDetector(context: Context) {

    private val displayManager = context.getSystemService(DisplayManager::class.java)

    fun currentExternalDisplay(): ExternalDisplayInfo? {
        val display = findExternalDisplayObject() ?: return null
        @Suppress("DEPRECATION")
        val size = Point().also { display.getRealSize(it) }
        return ExternalDisplayInfo(
            displayId = display.displayId,
            name = display.name ?: "External Display",
            width = size.x.coerceAtLeast(640),
            height = size.y.coerceAtLeast(480),
            refreshRate = display.refreshRate,
        )
    }

    fun findDisplay(displayId: Int): Display? =
        displayManager.displays.firstOrNull { it.displayId == displayId }

    fun externalDisplays(): Flow<ExternalDisplayInfo?> = callbackFlow {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                trySend(currentExternalDisplay())
            }

            override fun onDisplayRemoved(displayId: Int) {
                trySend(currentExternalDisplay())
            }

            override fun onDisplayChanged(displayId: Int) {
                trySend(currentExternalDisplay())
            }
        }
        trySend(currentExternalDisplay())
        displayManager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        awaitClose { displayManager.unregisterDisplayListener(listener) }
    }

    private fun findExternalDisplayObject(): Display? {
        return displayManager.displays.firstOrNull { d ->
            d.displayId != Display.DEFAULT_DISPLAY &&
                isExternalDisplayType(typeOf(d), d.flags, d.name ?: "")
        }
    }

    private fun typeOf(display: Display): Int? =
        runCatching { getTypeMethod?.invoke(display) as? Int }.getOrNull()

    companion object {
        private val getTypeMethod = runCatching { Display::class.java.getMethod("getType") }.getOrNull()
        const val TYPE_EXTERNAL = 2
        const val TYPE_WIFI = 3

        fun isExternalDisplayType(type: Int?, flags: Int, name: String): Boolean {
            if (type != null) {
                return type == TYPE_EXTERNAL || type == TYPE_WIFI
            }
            val presentation = (flags and Display.FLAG_PRESENTATION) != 0
            return presentation && name != "Desktop"
        }
    }
}
