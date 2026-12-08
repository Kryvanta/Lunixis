// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.display

import android.app.Presentation
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import com.termux.x11.LorieView
import com.termux.x11.LorieViewConfig
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fullscreen external display Presentation hosting an aspect-true sRGB [LorieView]
 * so USB-C DP / HDMI / wireless monitors receive native contrast, high refresh rate, and crisp GPU scaling.
 */
class LunixisExternalPresentation(
    context: Context,
    display: Display,
    private val info: ExternalDisplayInfo,
    private var baseConfig: LorieViewConfig,
    private val onViewReady: (LorieView) -> Unit,
    private val onDismissed: () -> Unit,
) : Presentation(context, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {

    private var lorieView: LorieView? = null
    private var cursorOverlay: ExternalCursorOverlayView? = null
    private var cursorSyncPending = false

    private val cursorSyncRunnable = Runnable {
        cursorSyncPending = false
        val v = lorieView ?: return@Runnable
        val o = cursorOverlay ?: return@Runnable
        o.syncFrom(v)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.let { win ->
            win.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
            applyOptimalDisplayMode(win, display)
        }
        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
        }
        val overlay = ExternalCursorOverlayView(context).apply {
            isClickable = false
            isFocusable = false
            visibility = View.GONE
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        val view = LorieView(context).apply {
            applyConfig(buildExternalConfig(baseConfig))
            setCallback { _, _, _ -> syncCursor() }
        }
        lorieView = view
        cursorOverlay = overlay
        val matchParent = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        val cursorPx = overlay.viewSizePx
        val cursorParams = FrameLayout.LayoutParams(
            cursorPx,
            cursorPx,
            Gravity.TOP or Gravity.START,
        )
        root.addView(view, matchParent)
        root.addView(overlay, cursorParams)
        setContentView(root)
        view.post {
            overlay.syncFrom(view)
            onViewReady(view)
        }
    }

    fun applyBaseConfig(newBaseConfig: LorieViewConfig) {
        baseConfig = newBaseConfig
        lorieView?.applyConfig(buildExternalConfig(newBaseConfig))
    }

    fun syncCursor() {
        val o = cursorOverlay ?: return
        if (cursorSyncPending) return
        cursorSyncPending = true
        o.postOnAnimation(cursorSyncRunnable)
    }

    private fun buildExternalConfig(srcConfig: LorieViewConfig): LorieViewConfig {
        val (targetW, targetH) = computeExternalResolution(info.width, info.height, srcConfig)
        return LorieViewConfig().apply {
            displayResolutionMode = "exact"
            displayResolutionExact = "${targetW}x${targetH}"
            displayScale = 100
            adjustResolution = false
            displayStretch = srcConfig.displayStretch
            nearestFiltering = srcConfig.nearestFiltering
            clipboardEnable = srcConfig.clipboardEnable
        }
    }

    override fun onStop() {
        super.onStop()
        cursorOverlay?.removeCallbacks(cursorSyncRunnable)
        cursorSyncPending = false
        lorieView = null
        cursorOverlay = null
        onDismissed()
    }

    companion object {
        private const val MAX_EXTERNAL_LONG_EDGE = 1920
        private const val MAX_EXTERNAL_SHORT_EDGE = 1080
        private const val MIN_HIGH_REFRESH_HZ = 58f

        internal fun applyOptimalDisplayMode(window: Window, display: Display?) {
            display ?: return
            val modes = runCatching { display.supportedModes }.getOrNull() ?: return
            val validModes = modes.filter { it.physicalWidth > 0 && it.physicalHeight > 0 }
            if (validModes.isEmpty()) return

            val highRefreshModes = validModes.filter { it.refreshRate >= MIN_HIGH_REFRESH_HZ }
            val candidates = highRefreshModes.ifEmpty { validModes }
            val best = candidates.maxWithOrNull { a, b ->
                val hzCmp = a.refreshRate.compareTo(b.refreshRate)
                if (hzCmp != 0) return@maxWithOrNull hzCmp
                compareResolutionPreference(a, b)
            } ?: return

            runCatching {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = best.modeId
                }
            }
        }

        private fun compareResolutionPreference(a: Display.Mode, b: Display.Mode): Int {
            val aPixels = a.physicalWidth.toLong() * a.physicalHeight.toLong()
            val bPixels = b.physicalWidth.toLong() * b.physicalHeight.toLong()
            val aFhdOrLess = a.physicalWidth <= 1920 && a.physicalHeight <= 1080
            val bFhdOrLess = b.physicalWidth <= 1920 && b.physicalHeight <= 1080
            if (aFhdOrLess != bFhdOrLess) {
                return if (aFhdOrLess) 1 else -1
            }
            return if (aFhdOrLess) {
                // Both <= 1080p: prefer larger (closest to 1080p)
                aPixels.compareTo(bPixels)
            } else {
                // Both > 1080p: prefer smaller to avoid excessive bandwidth (e.g., 1440p over 4K)
                bPixels.compareTo(aPixels)
            }
        }

        internal fun computeExternalResolution(
            physW: Int,
            physH: Int,
            baseConfig: LorieViewConfig,
        ): Pair<Int, Int> {
            val safePhysW = physW.coerceAtLeast(640)
            val safePhysH = physH.coerceAtLeast(480)
            var targetW = safePhysW
            var targetH = safePhysH

            if (baseConfig.displayResolutionMode == "exact") {
                val parsed = parseWxH(baseConfig.displayResolutionExact)
                if (parsed != null) {
                    val reqW = parsed.first.coerceAtMost(safePhysW)
                    val reqH = parsed.second.coerceAtMost(safePhysH)
                    val aspect = safePhysW.toFloat() / safePhysH.toFloat()
                    targetH = reqH
                    targetW = (targetH * aspect).roundToInt()
                    if (targetW > reqW) {
                        targetW = reqW
                        targetH = (targetW / aspect).roundToInt()
                    }
                }
            } else {
                val scaleFactor = 100f / baseConfig.displayScale.coerceIn(50, 250)
                targetW = (safePhysW * scaleFactor).roundToInt()
                targetH = (safePhysH * scaleFactor).roundToInt()

                val longEdge = max(targetW, targetH)
                val shortEdge = min(targetW, targetH)
                val downScale = min(
                    if (longEdge > MAX_EXTERNAL_LONG_EDGE) MAX_EXTERNAL_LONG_EDGE.toFloat() / longEdge else 1f,
                    if (shortEdge > MAX_EXTERNAL_SHORT_EDGE) MAX_EXTERNAL_SHORT_EDGE.toFloat() / shortEdge else 1f,
                )
                if (downScale < 1f) {
                    targetW = (targetW * downScale).roundToInt()
                    targetH = (targetH * downScale).roundToInt()
                }
            }

            targetW = targetW.coerceIn(640, safePhysW)
            targetH = targetH.coerceIn(480, safePhysH)

            val roundedH = max(480, targetH and 1.inv())
            val roundedW = if (targetW in 1360..1372 && roundedH == 768) {
                1366
            } else {
                max(640, targetW - (targetW % 8))
            }
            return roundedW to roundedH
        }

        private fun parseWxH(raw: String?): Pair<Int, Int>? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.trim().split('x', 'X')
            if (parts.size != 2) return null
            val w = parts[0].trim().toIntOrNull() ?: return null
            val h = parts[1].trim().toIntOrNull() ?: return null
            if (w <= 0 || h <= 0) return null
            return w to h
        }
    }
}

private class ExternalCursorOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val arrowScale = 20f * density
    private val strokePad = ceil(1.6f * density)
    val viewSizePx: Int = ceil(28f * density).toInt().coerceAtLeast(32)

    private var lastTranslationX = Float.NaN
    private var lastTranslationY = Float.NaN

    private val arrowPath = Path().apply {
        val x0 = strokePad
        val y0 = strokePad
        moveTo(x0, y0)
        lineTo(x0, y0 + arrowScale * 0.92f)
        lineTo(x0 + arrowScale * 0.24f, y0 + arrowScale * 0.68f)
        lineTo(x0 + arrowScale * 0.44f, y0 + arrowScale * 1.05f)
        lineTo(x0 + arrowScale * 0.60f, y0 + arrowScale * 0.97f)
        lineTo(x0 + arrowScale * 0.40f, y0 + arrowScale * 0.60f)
        lineTo(x0 + arrowScale * 0.72f, y0 + arrowScale * 0.60f)
        close()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeJoin = Paint.Join.ROUND
    }

    fun syncFrom(view: LorieView) {
        val src = view.inputSourceRect
        val vp = view.inputViewport
        val srcW = src.width()
        val srcH = src.height()
        val vpW = vp.width()
        val vpH = vp.height()
        if (srcW <= 0f || srcH <= 0f || vpW <= 0 || vpH <= 0) {
            if (visibility != GONE) {
                visibility = GONE
            }
            return
        }
        val pt = view.realCursorPosition
        val normX = ((pt.x - src.left) / srcW).coerceIn(0f, 1f)
        val normY = ((pt.y - src.top) / srcH).coerceIn(0f, 1f)
        val nextX = (vp.left + normX * vpW) - strokePad
        val nextY = (vp.top + normY * vpH) - strokePad

        if (visibility != VISIBLE) {
            visibility = VISIBLE
        }
        if (lastTranslationX.isNaN() || abs(nextX - lastTranslationX) >= 0.5f) {
            lastTranslationX = nextX
            translationX = nextX
        }
        if (lastTranslationY.isNaN() || abs(nextY - lastTranslationY) >= 0.5f) {
            lastTranslationY = nextY
            translationY = nextY
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
    }
}
