// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.input

import org.junit.Assert.assertEquals
import org.junit.Test

class TouchpadInputHandlerTest {

    private class FakeSink : X11InputSink {
        data class MouseCall(val x: Float, val y: Float, val button: Int, val down: Boolean, val relative: Boolean)
        val mouseCalls = mutableListOf<MouseCall>()
        val wheelCalls = mutableListOf<Pair<Float, Float>>()

        override fun sendMouseEvent(x: Float, y: Float, button: Int, down: Boolean, relative: Boolean) {
            mouseCalls += MouseCall(x, y, button, down, relative)
        }

        override fun sendMouseWheelEvent(deltaX: Float, deltaY: Float) {
            wheelCalls += deltaX to deltaY
        }

        override fun sendKeyEvent(scanCode: Int, keyCode: Int, down: Boolean): Boolean = true
        override fun sendTextEvent(utf8Bytes: ByteArray) {}
    }

    @Test
    fun singleFingerDragEmitsRelativeMouseMove() {
        val sink = FakeSink()
        val handler = TouchpadInputHandler(sink, sensitivity = 2.0f)

        handler.onGestureDown(1, 100f, 100f, 10L)
        handler.onGestureMove(1, 125f, 95f)
        handler.onGestureUp(100L)

        assertEquals(1, sink.mouseCalls.size)
        val call = sink.mouseCalls.first()
        assertEquals(50f, call.x, 0.01f)
        assertEquals(-10f, call.y, 0.01f)
        assertEquals(X11InputSink.BUTTON_UNDEFINED, call.button)
        assertEquals(true, call.relative)
    }

    @Test
    fun quickSingleFingerTapEmitsLeftClick() {
        val sink = FakeSink()
        val handler = TouchpadInputHandler(sink)

        handler.onGestureDown(1, 50f, 50f, 100L)
        handler.onGestureUp(180L)

        assertEquals(2, sink.mouseCalls.size)
        assertEquals(X11InputSink.BUTTON_LEFT, sink.mouseCalls[0].button)
        assertEquals(true, sink.mouseCalls[0].down)
        assertEquals(X11InputSink.BUTTON_LEFT, sink.mouseCalls[1].button)
        assertEquals(false, sink.mouseCalls[1].down)
    }

    @Test
    fun twoFingerTapEmitsRightClick() {
        val sink = FakeSink()
        val handler = TouchpadInputHandler(sink)

        handler.onGestureDown(1, 50f, 50f, 100L)
        handler.onGesturePointerDown(2, 60f, 50f)
        handler.onGesturePointerUp(1)
        handler.onGestureUp(180L)

        assertEquals(2, sink.mouseCalls.size)
        assertEquals(X11InputSink.BUTTON_RIGHT, sink.mouseCalls[0].button)
        assertEquals(true, sink.mouseCalls[0].down)
        assertEquals(X11InputSink.BUTTON_RIGHT, sink.mouseCalls[1].button)
        assertEquals(false, sink.mouseCalls[1].down)
    }

    @Test
    fun twoFingerVerticalDragEmitsScrollWheel() {
        val sink = FakeSink()
        val handler = TouchpadInputHandler(sink)

        handler.onGestureDown(1, 50f, 50f, 100L)
        handler.onGesturePointerDown(2, 50f, 50f)
        handler.onGestureMove(2, 50f, 100f)
        handler.onGestureUp(400L)

        assertEquals(1, sink.wheelCalls.size)
        assertEquals(0f, sink.wheelCalls[0].first, 0.01f)
        assertEquals(-64f, sink.wheelCalls[0].second, 0.01f)
    }

    @Test
    fun directTouchMapsViewCoordinatesToFramebuffer() {
        val (fx, fy) = TouchpadInputHandler.mapToFramebuffer(
            x = 540f,
            y = 360f,
            viewWidth = 1080f,
            viewHeight = 720f,
            fbWidth = 1920f,
            fbHeight = 1080f,
        )
        assertEquals(960f, fx, 0.01f)
        assertEquals(540f, fy, 0.01f)
    }

    @Test
    fun directTouchWarpsPointerBeforeLeftClick() {
        val sink = FakeSink()
        val handler = TouchpadInputHandler(sink, mode = PointerMode.DIRECT_TOUCH)

        handler.onDirectTouch(
            actionMasked = android.view.MotionEvent.ACTION_DOWN,
            x = 100f,
            y = 500f,
            viewWidth = 800f,
            viewHeight = 600f,
            fbWidth = 800f,
            fbHeight = 600f,
        )
        handler.onDirectTouch(
            actionMasked = android.view.MotionEvent.ACTION_UP,
            x = 100f,
            y = 500f,
            viewWidth = 800f,
            viewHeight = 600f,
            fbWidth = 800f,
            fbHeight = 600f,
        )

        assertEquals(3, sink.mouseCalls.size)
        assertEquals(X11InputSink.BUTTON_UNDEFINED, sink.mouseCalls[0].button)
        assertEquals(false, sink.mouseCalls[0].relative)
        assertEquals(100f, sink.mouseCalls[0].x, 0.01f)
        assertEquals(500f, sink.mouseCalls[0].y, 0.01f)
        assertEquals(X11InputSink.BUTTON_LEFT, sink.mouseCalls[1].button)
        assertEquals(true, sink.mouseCalls[1].down)
        assertEquals(X11InputSink.BUTTON_LEFT, sink.mouseCalls[2].button)
        assertEquals(false, sink.mouseCalls[2].down)
    }

    @Test
    fun doubleTapAndHoldEmitsLeftDragAndRelease() {
        val sink = FakeSink()
        val handler = TouchpadInputHandler(sink)

        // First quick tap
        handler.onGestureDown(1, 50f, 50f, 100L)
        handler.onGestureUp(180L)

        // Second tap within 300ms and 42px triggers drag hold
        handler.onGestureDown(1, 54f, 52f, 280L)
        handler.onGestureMove(1, 90f, 70f)
        handler.onGestureUp(500L)

        // Expect: [tap down, tap up, drag-hold down, relative move, drag-hold up]
        assertEquals(5, sink.mouseCalls.size)
        assertEquals(X11InputSink.BUTTON_LEFT, sink.mouseCalls[2].button)
        assertEquals(true, sink.mouseCalls[2].down)
        assertEquals(X11InputSink.BUTTON_UNDEFINED, sink.mouseCalls[3].button)
        assertEquals(true, sink.mouseCalls[3].relative)
        assertEquals(X11InputSink.BUTTON_LEFT, sink.mouseCalls[4].button)
        assertEquals(false, sink.mouseCalls[4].down)
    }
}
