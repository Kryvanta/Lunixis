// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.input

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
    private var scrollAccumY = 0f
    private var directDownActive = false
    private var lastTapUpTimeMs = -1L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var dragHoldActive = false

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
            MotionEvent.ACTION_POINTER_UP -> {
                onGesturePointerUp(count - 1)
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onGestureUp(event.eventTime, cancelled = action == MotionEvent.ACTION_CANCEL)
                true
            }
            else -> false
        }
    }

    internal fun onDirectTouch(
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
                // Warp pointer before pressing LMB so Xlorie updates cursor coordinates first.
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

    internal fun onGestureDown(pointerCount: Int, x: Float, y: Float, timeMs: Long) {
        downX = x
        downY = y
        lastX = x
        lastY = y
        downTimeMs = timeMs
        maxPointers = pointerCount
        movedBeyondSlop = false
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

    internal fun onGesturePointerDown(pointerCount: Int, x: Float, y: Float) {
        if (pointerCount > maxPointers) maxPointers = pointerCount
        lastX = x
        lastY = y
    }

    internal fun onGestureMove(pointerCount: Int, x: Float, y: Float) {
        if (pointerCount > maxPointers) maxPointers = pointerCount
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y

        if (hypot(x - downX, y - downY) > tapSlopPx) {
            movedBeyondSlop = true
        }

        if (pointerCount >= 2) {
            scrollAccumY += dy
            val stepPx = 24f
            if (kotlin.math.abs(scrollAccumY) >= stepPx) {
                val ticks = (scrollAccumY / stepPx).toInt()
                scrollAccumY -= ticks * stepPx
                // Positive vertical finger drag scrolls content down (negative X11 wheel delta).
                sink.sendMouseWheelEvent(0f, -ticks.toFloat() * 32f)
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

    internal fun onGesturePointerUp(remainingPointers: Int) {
        if (remainingPointers <= 0) return
    }

    internal fun onGestureUp(timeMs: Long, cancelled: Boolean = false) {
        if (dragHoldActive) {
            sink.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_LEFT, down = false, relative = true)
            dragHoldActive = false
            lastTapUpTimeMs = -1L
        } else if (!cancelled && !movedBeyondSlop && (timeMs - downTimeMs) <= tapTimeoutMs) {
            val button = when {
                maxPointers >= 2 -> X11InputSink.BUTTON_RIGHT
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
        scrollAccumY = 0f
    }

    companion object {
        private const val DOUBLE_TAP_TIMEOUT_MS = 300L
        private const val DOUBLE_TAP_SLOP_PX = 42f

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
