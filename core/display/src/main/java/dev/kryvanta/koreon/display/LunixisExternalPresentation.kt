// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.display

import android.app.Presentation
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.Display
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

    var lorieView: LorieView? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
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
        }
        lorieView = view
        root.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
        view.post { onViewReady(view) }
    }

    override fun onStop() {
        super.onStop()
        onDismissed()
    }
}
