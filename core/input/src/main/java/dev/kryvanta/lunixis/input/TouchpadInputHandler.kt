// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.input

import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.hypot

enum class PointerMode {
    TOUCHPAD,
    DIRECT_TOUCH,
}

/**
 * Translates touch gestures into X11 mouse events via [X11InputSink].
 *
 * Touchpad mode:
 * - 1-finger drag: relative pointer motion
 * - 1-finger tap: left click
 * - 2-finger tap: right click
 * - 3-finger tap: middle click (X11 primary-selection paste)
 * - 2-finger drag: mouse wheel scroll
 *
 * Direct touch mode:
 * - Maps view coordinates directly to framebuffer coordinates and clicks at touch location.
 */
class TouchpadInputHandler(
    private val sink: X11InputSink,
    var mode: PointerMode = PointerMode.TOUCHPAD,
    var sensitivity: Float = 1.4f,
    private val tapSlopPx: Float = 18f,
    private val tapTimeoutMs: Long = 280L,
) {
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var maxPointers = 0
    private var movedBeyondSlop = false
    private var scrollAccumX = 0f
    private var scrollAccumY = 0f
    private var directDownActive = false
    private var lastTapUpTimeMs = -1L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var dragHoldActive = false
    private var prevMouseButtonState = 0

    fun onTouchEvent(
        event: MotionEvent,
        viewWidth: Float,
        viewHeight: Float,
        fbWidth: Float,
        fbHeight: Float,
        viewLeft: Float = 0f,
        viewTop: Float = 0f,
        fbLeft: Float = 0f,
        fbTop: Float = 0f,
    ): Boolean {
        if (event.pointerCount <= 0) return false
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
            return handleHardwareMouseEvent(event, viewWidth, viewHeight, fbWidth, fbHeight, viewLeft, viewTop, fbLeft, fbTop)
        }
        return when (mode) {
            PointerMode.TOUCHPAD -> handleTouchpad(event)
            PointerMode.DIRECT_TOUCH -> onDirectTouch(
                actionMasked = event.actionMasked,
                x = event.getX(0) - viewLeft,
                y = event.getY(0) - viewTop,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                fbWidth = fbWidth,
                fbHeight = fbHeight,
                fbLeft = fbLeft,
                fbTop = fbTop,
            )
        }
    }

    /**
     * Forwards physical USB/Bluetooth mouse hover, multi-button clicks, and wheel scroll events.
     */
    fun handleHardwareMouseEvent(
        event: MotionEvent,
        viewWidth: Float,
        viewHeight: Float,
        fbWidth: Float,
        fbHeight: Float,
        viewLeft: Float = 0f,
        viewTop: Float = 0f,
        fbLeft: Float = 0f,
        fbTop: Float = 0f,
    ): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE) && event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) {
            return false
        }
        val (relFx, relFy) = mapToFramebuffer(
            x = event.getX(0) - viewLeft,
            y = event.getY(0) - viewTop,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            fbWidth = fbWidth,
            fbHeight = fbHeight,
        )
        val fx = fbLeft + relFx
        val fy = fbTop + relFy
        return when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (vScroll != 0f || hScroll != 0f) {
                    sink.sendMouseWheelEvent(-hScroll * 64f, -vScroll * 64f)
                }
                true
            }
            MotionEvent.ACTION_HOVER_MOVE,
            MotionEvent.ACTION_MOVE -> {
                sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_UNDEFINED, down = false, relative = false)
                true
            }
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE,
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_UP -> {
                sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_UNDEFINED, down = false, relative = false)
                val newState = event.buttonState
                val changed = newState xor prevMouseButtonState
                for (i in MOUSE_BUTTON_MAPPINGS.indices) {
                    val androidBtn = MOUSE_BUTTON_MAPPINGS[i][0]
                    if ((changed and androidBtn) != 0) {
                        val x11Btn = MOUSE_BUTTON_MAPPINGS[i][1]
                        sink.sendMouseEvent(fx, fy, x11Btn, down = (newState and androidBtn) != 0, relative = false)
                    }
                }
                if (changed == 0 && event.actionMasked == MotionEvent.ACTION_DOWN) {
                    sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_LEFT, down = true, relative = false)
                } else if (changed == 0 && event.actionMasked == MotionEvent.ACTION_UP) {
                    sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_LEFT, down = false, relative = false)
                }
                prevMouseButtonState = newState
                true
            }
            else -> false
        }
    }

    private fun handleTouchpad(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val count = event.pointerCount
        val x = event.getX(0)
        val y = event.getY(0)
        return when (action) {
            MotionEvent.ACTION_DOWN -> {
                onGestureDown(1, x, y, event.eventTime)
                true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                onGesturePointerDown(count, x, y)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                onGestureMove(count, x, y)
                true
            }
            MotionEvent.ACTION_POINTER_UP -> true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onGestureUp(event.eventTime, cancelled = action == MotionEvent.ACTION_CANCEL)
                true
            }
            else -> false
        }
    }

    private fun onDirectTouch(
        actionMasked: Int,
        x: Float,
        y: Float,
        viewWidth: Float,
        viewHeight: Float,
        fbWidth: Float,
        fbHeight: Float,
        fbLeft: Float = 0f,
        fbTop: Float = 0f,
    ): Boolean {
        val (relFx, relFy) = mapToFramebuffer(x, y, viewWidth, viewHeight, fbWidth, fbHeight)
        val fx = fbLeft + relFx
        val fy = fbTop + relFy
        return when (actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                directDownActive = true
                // Warp pointer before pressing LMB so X11 updates cursor coordinates first.
                sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_UNDEFINED, down = false, relative = false)
                sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_LEFT, down = true, relative = false)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (directDownActive) {
                    sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_UNDEFINED, down = false, relative = false)
                }
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (directDownActive) {
                    sink.sendMouseEvent(fx, fy, X11InputSink.BUTTON_LEFT, down = false, relative = false)
                    directDownActive = false
                }
                true
            }
            else -> false
        }
    }

    private fun onGestureDown(pointerCount: Int, x: Float, y: Float, timeMs: Long) {
        downX = x
        downY = y
        lastX = x
        lastY = y
        downTimeMs = timeMs
        maxPointers = pointerCount
        movedBeyondSlop = false
        scrollAccumX = 0f
        scrollAccumY = 0f

        if (pointerCount == 1 &&
            lastTapUpTimeMs >= 0L &&
            (timeMs - lastTapUpTimeMs) in 0L..DOUBLE_TAP_TIMEOUT_MS &&
            hypot(x - lastTapX, y - lastTapY) <= DOUBLE_TAP_SLOP_PX
        ) {
            dragHoldActive = true
            lastTapUpTimeMs = -1L
            sink.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_LEFT, down = true, relative = true)
        } else {
            dragHoldActive = false
        }
    }

    private fun onGesturePointerDown(pointerCount: Int, x: Float, y: Float) {
        if (pointerCount > maxPointers) maxPointers = pointerCount
        lastX = x
        lastY = y
    }

    private fun onGestureMove(pointerCount: Int, x: Float, y: Float) {
        if (pointerCount > maxPointers) maxPointers = pointerCount
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y

        if (hypot(x - downX, y - downY) > tapSlopPx) {
            movedBeyondSlop = true
        }

        if (pointerCount >= 2) {
            scrollAccumX += dx
            scrollAccumY += dy
            val stepPx = 24f
            if (kotlin.math.abs(scrollAccumX) >= stepPx || kotlin.math.abs(scrollAccumY) >= stepPx) {
                val ticksX = (scrollAccumX / stepPx).toInt()
                val ticksY = (scrollAccumY / stepPx).toInt()
                scrollAccumX -= ticksX * stepPx
                scrollAccumY -= ticksY * stepPx
                if (ticksX != 0 || ticksY != 0) {
                    // Positive vertical finger drag scrolls content down (negative X11 wheel delta).
                    sink.sendMouseWheelEvent(-ticksX.toFloat() * 32f, -ticksY.toFloat() * 32f)
                }
            }
        } else if (pointerCount == 1 && maxPointers == 1) {
            if (dx != 0f || dy != 0f) {
                sink.sendMouseEvent(
                    dx * sensitivity,
                    dy * sensitivity,
                    X11InputSink.BUTTON_UNDEFINED,
                    down = false,
                    relative = true,
                )
            }
        }
    }

    private fun onGestureUp(timeMs: Long, cancelled: Boolean = false) {
        if (dragHoldActive) {
            sink.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_LEFT, down = false, relative = true)
            dragHoldActive = false
            lastTapUpTimeMs = -1L
        } else if (!cancelled && !movedBeyondSlop && (timeMs - downTimeMs) <= tapTimeoutMs) {
            val button = when {
                maxPointers >= 3 -> X11InputSink.BUTTON_MIDDLE
                maxPointers == 2 -> X11InputSink.BUTTON_RIGHT
                else -> X11InputSink.BUTTON_LEFT
            }
            sink.sendMouseEvent(0f, 0f, button, down = true, relative = true)
            sink.sendMouseEvent(0f, 0f, button, down = false, relative = true)
            if (button == X11InputSink.BUTTON_LEFT) {
                lastTapUpTimeMs = timeMs
                lastTapX = downX
                lastTapY = downY
            } else {
                lastTapUpTimeMs = -1L
            }
        } else {
            lastTapUpTimeMs = -1L
        }
        maxPointers = 0
        movedBeyondSlop = false
        scrollAccumX = 0f
        scrollAccumY = 0f
    }

    companion object {
        private const val DOUBLE_TAP_TIMEOUT_MS = 300L
        private const val DOUBLE_TAP_SLOP_PX = 42f
        private val MOUSE_BUTTON_MAPPINGS = arrayOf(
            intArrayOf(MotionEvent.BUTTON_PRIMARY, X11InputSink.BUTTON_LEFT),
            intArrayOf(MotionEvent.BUTTON_TERTIARY, X11InputSink.BUTTON_MIDDLE),
            intArrayOf(MotionEvent.BUTTON_SECONDARY, X11InputSink.BUTTON_RIGHT),
        )

        fun mapToFramebuffer(
            x: Float,
            y: Float,
            viewWidth: Float,
            viewHeight: Float,
            fbWidth: Float,
            fbHeight: Float,
        ): Pair<Float, Float> {
            if (viewWidth <= 0f || viewHeight <= 0f || fbWidth <= 0f || fbHeight <= 0f) {
                return 0f to 0f
            }
            val fx = ((x / viewWidth) * fbWidth).coerceIn(0f, fbWidth)
            val fy = ((y / viewHeight) * fbHeight).coerceIn(0f, fbHeight)
            return fx to fy
        }
    }
}
