// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.display

import android.app.Presentation
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.termux.x11.LorieView
import com.termux.x11.LorieViewConfig

/**
 * Fullscreen external display Presentation hosting an aspect-true sRGB [LorieView]
 * so USB-C DP / HDMI / wireless monitors receive native contrast and resolution.
 */
class LunixisExternalPresentation(
    context: Context,
    display: Display,
    private val info: ExternalDisplayInfo,
    private val baseConfig: LorieViewConfig,
    private val onViewReady: (LorieView) -> Unit,
    private val onDismissed: () -> Unit,
) : Presentation(context, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {

    private var lorieView: LorieView? = null
    private var cursorOverlay: ExternalCursorOverlayView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
        }
        val overlay = ExternalCursorOverlayView(context).apply {
            isClickable = false
            isFocusable = false
        }
        val view = LorieView(context).apply {
            val externalCfg = LorieViewConfig().apply {
                displayResolutionMode = "exact"
                displayResolutionExact = "${info.width}x${info.height}"
                displayScale = 100
                adjustResolution = false
                displayStretch = baseConfig.displayStretch
                nearestFiltering = baseConfig.nearestFiltering
                clipboardEnable = baseConfig.clipboardEnable
            }
            applyConfig(externalCfg)
            setCallback { _, _, _ -> overlay.syncFrom(this) }
        }
        lorieView = view
        cursorOverlay = overlay
        val matchParent = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        root.addView(view, matchParent)
        root.addView(overlay, matchParent)
        setContentView(root)
        view.post {
            overlay.syncFrom(view)
            onViewReady(view)
        }
    }

    fun syncCursor() {
        val v = lorieView ?: return
        val o = cursorOverlay ?: return
        v.post { o.syncFrom(v) }
    }

    override fun onStop() {
        super.onStop()
        lorieView = null
        cursorOverlay = null
        onDismissed()
    }
}

private class ExternalCursorOverlayView(context: Context) : View(context) {

    private var cursorX = 0f
    private var cursorY = 0f
    private var visible = false

    private val arrowPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * resources.displayMetrics.density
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
            if (visible) {
                visible = false
                invalidate()
            }
            return
        }
        val pt = view.realCursorPosition
        val normX = ((pt.x - src.left) / srcW).coerceIn(0f, 1f)
        val normY = ((pt.y - src.top) / srcH).coerceIn(0f, 1f)
        val nextX = vp.left + normX * vpW
        val nextY = vp.top + normY * vpH
        if (!visible || nextX != cursorX || nextY != cursorY) {
            cursorX = nextX
            cursorY = nextY
            visible = true
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!visible || width <= 0 || height <= 0) return
        val tipX = cursorX.coerceIn(0f, width.toFloat())
        val tipY = cursorY.coerceIn(0f, height.toFloat())
        val s = 20f * resources.displayMetrics.density
        arrowPath.reset()
        arrowPath.moveTo(tipX, tipY)
        arrowPath.lineTo(tipX, tipY + s * 0.92f)
        arrowPath.lineTo(tipX + s * 0.24f, tipY + s * 0.68f)
        arrowPath.lineTo(tipX + s * 0.44f, tipY + s * 1.05f)
        arrowPath.lineTo(tipX + s * 0.60f, tipY + s * 0.97f)
        arrowPath.lineTo(tipX + s * 0.40f, tipY + s * 0.60f)
        arrowPath.lineTo(tipX + s * 0.72f, tipY + s * 0.60f)
        arrowPath.close()
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
    }
}
