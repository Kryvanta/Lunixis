// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.input

import com.termux.x11.LorieView
import com.termux.x11.input.InputStub

/**
 * Abstraction for X11 pointer event delivery.
 */
interface X11InputSink {
    fun sendMouseEvent(x: Float, y: Float, button: Int, down: Boolean, relative: Boolean)
    fun sendMouseWheelEvent(deltaX: Float, deltaY: Float)

    companion object {
        const val BUTTON_UNDEFINED = InputStub.BUTTON_UNDEFINED
        const val BUTTON_LEFT = InputStub.BUTTON_LEFT
        const val BUTTON_MIDDLE = InputStub.BUTTON_MIDDLE
        const val BUTTON_RIGHT = InputStub.BUTTON_RIGHT
    }
}

class LorieInputSink(private val lorieView: LorieView) : X11InputSink {
    override fun sendMouseEvent(x: Float, y: Float, button: Int, down: Boolean, relative: Boolean) {
        lorieView.sendMouseEvent(x, y, button, down, relative)
    }

    override fun sendMouseWheelEvent(deltaX: Float, deltaY: Float) {
        lorieView.sendMouseWheelEvent(deltaX, deltaY)
    }
}
