// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.input

import com.termux.x11.LorieView
import com.termux.x11.input.InputStub

/**
 * Abstraction for X11 pointer and keyboard event delivery, testable without native JNI.
 */
interface X11InputSink {
    fun sendMouseEvent(x: Float, y: Float, button: Int, down: Boolean, relative: Boolean)
    fun sendMouseWheelEvent(deltaX: Float, deltaY: Float)
    fun sendKeyEvent(scanCode: Int, keyCode: Int, down: Boolean): Boolean
    fun sendTextEvent(utf8Bytes: ByteArray)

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

    override fun sendKeyEvent(scanCode: Int, keyCode: Int, down: Boolean): Boolean {
        return lorieView.sendKeyEvent(scanCode, keyCode, down)
    }

    override fun sendTextEvent(utf8Bytes: ByteArray) {
        lorieView.sendTextEvent(utf8Bytes)
    }
}
