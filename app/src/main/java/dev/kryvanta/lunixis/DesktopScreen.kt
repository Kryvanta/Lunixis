// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.annotation.SuppressLint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.x11.LorieView
import dev.kryvanta.koreon.display.ExternalDisplayDetector
import dev.kryvanta.koreon.display.ExternalDisplayInfo
import dev.kryvanta.koreon.display.LunixisExternalPresentation
import dev.kryvanta.koreon.display.X11SessionController
import dev.kryvanta.koreon.display.X11State
import dev.kryvanta.koreon.input.DesktopKeyboardBar
import dev.kryvanta.koreon.input.LorieInputSink
import dev.kryvanta.koreon.input.TouchpadInputHandler
import dev.kryvanta.koreon.input.X11InputSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@SuppressLint("ClickableViewAccessibility")
@Composable
fun DesktopScreen(
    x11Controller: X11SessionController,
    externalDisplayDetector: ExternalDisplayDetector,
    externalDisplay: ExternalDisplayInfo?,
    x11State: X11State,
    settings: LunixisSettings,
    statusMessage: String?,
    isAudioMuted: Boolean = false,
    onTogglePointerMode: () -> Unit,
    onToggleMute: () -> Unit = {},
    onToggleStatsOverlay: () -> Unit = {},
    onToggleExternalDisplay: () -> Unit = {},
    onOpenTerminal: () -> Unit,
    onBackHome: () -> Unit = {},
    onStopSession: () -> Unit,
) {
    val context = LocalContext.current
    var internalLorieView by remember { mutableStateOf<LorieView?>(null) }
    var externalLorieView by remember { mutableStateOf<LorieView?>(null) }
    var presentationRef by remember { mutableStateOf<LunixisExternalPresentation?>(null) }
    var inputHandlerRef by remember { mutableStateOf<TouchpadInputHandler?>(null) }
    var attached by remember { mutableStateOf(false) }
    var cursorViewPos by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudThermalState by remember { mutableStateOf(ThermalState.NORMAL) }

    val ext = if (settings.externalDisplayEnabled) externalDisplay else null
    val activeExternal = ext != null
    val targetLorieView = if (activeExternal) externalLorieView else internalLorieView

    LaunchedEffect(settings.showStatsOverlay) {
        if (!settings.showStatsOverlay) {
            hudText = null
            hudThermalState = ThermalState.NORMAL
            return@LaunchedEffect
        }
        while (true) {
            val snap = withContext(Dispatchers.IO) { SystemStatsMonitor.sample(context) }
            hudText = SystemStatsMonitor.formatHudLine(snap)
            hudThermalState = SystemStatsMonitor.thermalState(snap.cpuTempC)
            delay(2000L)
        }
    }

    LaunchedEffect(ext?.displayId, x11State) {
        if (ext == null || x11State !is X11State.Running) {
            presentationRef?.dismiss()
            presentationRef = null
            externalLorieView = null
            return@LaunchedEffect
        }
        val displayObj = externalDisplayDetector.findDisplay(ext.displayId)
        if (displayObj == null) {
            presentationRef?.dismiss()
            presentationRef = null
            externalLorieView = null
            return@LaunchedEffect
        }
        presentationRef?.dismiss()
        val pres = LunixisExternalPresentation(
            context = context,
            display = displayObj,
            info = ext,
            baseConfig = settings.toLorieViewConfig(),
            onViewReady = { view ->
                x11Controller.detachView(internalLorieView)
                externalLorieView = view
                attached = false
            },
            onDismissed = {
                externalLorieView = null
                attached = false
            },
        )
        presentationRef = pres
        runCatching { pres.show() }
    }

    DisposableEffect(Unit) {
        onDispose {
            presentationRef?.dismiss()
            presentationRef = null
        }
    }

    fun syncCursorPos(view: LorieView?) {
        view ?: return
        val src = view.inputSourceRect
        val vp = view.inputViewport
        val pt = view.realCursorPosition
        val mapped = mapCursorToView(
            cursorX = pt.x,
            cursorY = pt.y,
            srcLeft = src.left,
            srcTop = src.top,
            srcWidth = src.width(),
            srcHeight = src.height(),
            vpLeft = vp.left,
            vpTop = vp.top,
            vpWidth = vp.width(),
            vpHeight = vp.height(),
        )
        if (mapped != null) {
            cursorViewPos = mapped
        }
    }

    LaunchedEffect(settings.pointerMode, settings.touchpadSensitivity, targetLorieView) {
        val view = targetLorieView ?: return@LaunchedEffect
        inputHandlerRef = TouchpadInputHandler(
            sink = LorieInputSink(view),
            mode = settings.pointerMode,
            sensitivity = settings.touchpadSensitivity,
        )
    }
    LaunchedEffect(settings, internalLorieView) {
        internalLorieView?.applyConfig(settings.toLorieViewConfig())
    }
    LaunchedEffect(x11State, targetLorieView, activeExternal) {
        val view = targetLorieView
        if (x11State !is X11State.Running || view == null) {
            attached = false
            cursorViewPos = null
        } else {
            attached = x11Controller.attachView(view)
            if (attached) {
                view.postDelayed({
                    val src = view.inputSourceRect
                    if (src.width() > 0f && src.height() > 0f) {
                        view.sendMouseEvent(
                            src.centerX(),
                            src.centerY(),
                            X11InputSink.BUTTON_UNDEFINED,
                            false,
                            false,
                        )
                    }
                    syncCursorPos(view)
                }, 120L)
            }
        }
    }
    val currentTargetLorieView by rememberUpdatedState(targetLorieView)
    DisposableEffect(x11Controller) {
        onDispose {
            x11Controller.detachView(currentTargetLorieView)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    LorieView(ctx).apply {
                        applyConfig(settings.toLorieViewConfig())
                        val handler = TouchpadInputHandler(
                            sink = LorieInputSink(this),
                            mode = settings.pointerMode,
                            sensitivity = settings.touchpadSensitivity,
                        )
                        internalLorieView = this
                        inputHandlerRef = handler
                        setCallback { _, _, _ -> syncCursorPos(this) }
                        setOnTouchListener { v, event ->
                            val inputView = currentTargetLorieView ?: this
                            val activeHandler = inputHandlerRef ?: handler
                            val b = resolveInputBounds(inputView, v.width, v.height)
                            val handled = activeHandler.onTouchEvent(
                                event = event,
                                viewWidth = b.viewW,
                                viewHeight = b.viewH,
                                fbWidth = b.fbW,
                                fbHeight = b.fbH,
                                viewLeft = b.viewLeft,
                                viewTop = b.viewTop,
                                fbLeft = b.fbLeft,
                                fbTop = b.fbTop,
                            )
                            syncCursorPos(inputView)
                            post { syncCursorPos(inputView) }
                            handled
                        }
                        setOnGenericMotionListener { v, event ->
                            val inputView = currentTargetLorieView ?: this
                            val activeHandler = inputHandlerRef ?: handler
                            val b = resolveInputBounds(inputView, v.width, v.height)
                            val handled = activeHandler.handleHardwareMouseEvent(
                                event = event,
                                viewWidth = b.viewW,
                                viewHeight = b.viewH,
                                fbWidth = b.fbW,
                                fbHeight = b.fbH,
                                viewLeft = b.viewLeft,
                                viewTop = b.viewTop,
                                fbLeft = b.fbLeft,
                                fbTop = b.fbTop,
                            )
                            if (handled) {
                                syncCursorPos(inputView)
                                post { syncCursorPos(inputView) }
                            }
                            handled
                        }
                    }
                },
                update = { view ->
                    if (internalLorieView !== view) {
                        internalLorieView = view
                    }
                },
            )

            if (ext != null && x11State is X11State.Running) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0A0A0D)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DeskRadius.Card))
                            .background(UefiColors.Surface)
                            .border(1.dp, UefiColors.Border, RoundedCornerShape(DeskRadius.Card))
                            .padding(horizontal = 24.dp, vertical = 18.dp),
                    ) {
                        Text(
                            text = "${ext.name} (${ext.width}x${ext.height})",
                            color = UefiColors.Accent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = stringResource(R.string.external_touchpad_hint),
                            color = UefiColors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }

            // Draw crisp arrow cursor synced with Xlorie's real cursor position when displaying locally.
            if (!activeExternal && x11State is X11State.Running && cursorViewPos != null) {
                val (cx, cy) = cursorViewPos!!
                val arrowPath = remember { Path() }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val tipX = cx.coerceIn(0f, size.width)
                    val tipY = cy.coerceIn(0f, size.height)
                    val s = 20.dp.toPx()
                    arrowPath.reset()
                    arrowPath.apply {
                        moveTo(tipX, tipY)
                        lineTo(tipX, tipY + s * 0.92f)
                        lineTo(tipX + s * 0.24f, tipY + s * 0.68f)
                        lineTo(tipX + s * 0.44f, tipY + s * 1.05f)
                        lineTo(tipX + s * 0.60f, tipY + s * 0.97f)
                        lineTo(tipX + s * 0.40f, tipY + s * 0.60f)
                        lineTo(tipX + s * 0.72f, tipY + s * 0.60f)
                        close()
                    }
                    drawPath(arrowPath, color = Color.White)
                    drawPath(arrowPath, color = Color.Black, style = Stroke(width = 1.6.dp.toPx()))
                }
            }

            if (hudText != null && x11State is X11State.Running) {
                val hudColor = when (hudThermalState) {
                    ThermalState.HOT -> UefiColors.Error
                    ThermalState.WARM -> UefiColors.Warn
                    ThermalState.NORMAL -> UefiColors.Success
                }
                Text(
                    text = hudText ?: "",
                    color = hudColor,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xBB000000))
                        .border(1.dp, UefiColors.Border, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (x11State !is X11State.Running || statusMessage != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(DeskRadius.Card))
                        .background(UefiColors.Surface.copy(alpha = 0.94f))
                        .border(1.dp, UefiColors.Border, RoundedCornerShape(DeskRadius.Card))
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (x11State is X11State.Starting) {
                        CircularProgressIndicator(color = UefiColors.Accent)
                    }
                    Text(
                        text = statusMessage ?: when (x11State) {
                            is X11State.Error -> x11State.message
                            else -> stringResource(R.string.desktop_starting)
                        },
                        color = UefiColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (x11State !is X11State.Starting) {
                        Row(
                            modifier = Modifier.padding(top = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(DeskRadius.Control))
                                    .background(UefiColors.Accent)
                                    .clickable(onClick = onOpenTerminal)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.bar_terminal),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(DeskRadius.Control))
                                    .background(UefiColors.SurfaceElevated)
                                    .border(1.dp, UefiColors.BorderMedium, RoundedCornerShape(DeskRadius.Control))
                                    .clickable(onClick = onStopSession)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.back_home),
                                    color = UefiColors.TextPrimary,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }

        DesktopKeyboardBar(
            pointerMode = settings.pointerMode,
            touchpadLabel = stringResource(R.string.bar_touchpad),
            directTouchLabel = stringResource(R.string.bar_direct_touch),
            keyboardLabel = stringResource(R.string.bar_keyboard),
            terminalLabel = stringResource(R.string.bar_terminal),
            stopLabel = stringResource(R.string.bar_stop),
            onTogglePointerMode = onTogglePointerMode,
            onToggleKeyboard = { targetLorieView?.toggleKeyboardVisible() },
            onOpenTerminal = onOpenTerminal,
            onStopSession = onStopSession,
            onSendKey = { keyCode, down ->
                targetLorieView?.sendKeyEvent(0, keyCode, down)
            },
            onLeftClick = {
                targetLorieView?.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_LEFT, true, true)
                targetLorieView?.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_LEFT, false, true)
                syncCursorPos(targetLorieView)
            },
            onRightClick = {
                targetLorieView?.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_RIGHT, true, true)
                targetLorieView?.sendMouseEvent(0f, 0f, X11InputSink.BUTTON_RIGHT, false, true)
                syncCursorPos(targetLorieView)
            },
            onZoomOut = {
                targetLorieView?.adjustRendererZoom(-25)
                targetLorieView?.post { syncCursorPos(targetLorieView) }
            },
            onZoomReset = {
                targetLorieView?.resetRendererZoom()
                targetLorieView?.post { syncCursorPos(targetLorieView) }
            },
            onZoomIn = {
                targetLorieView?.adjustRendererZoom(25)
                targetLorieView?.post { syncCursorPos(targetLorieView) }
            },
            isAudioMuted = isAudioMuted,
            onToggleMute = onToggleMute,
            muteLabel = stringResource(R.string.desktop_sound_on),
            unmuteLabel = stringResource(R.string.desktop_sound_off),
            showStatsOverlay = settings.showStatsOverlay,
            onToggleStatsOverlay = onToggleStatsOverlay,
            externalDisplayConnected = externalDisplay != null,
            externalDisplayActive = activeExternal,
            onToggleExternalDisplay = onToggleExternalDisplay,
            onBackHome = onBackHome,
            backHomeLabel = stringResource(R.string.back_home),
        )
    }
}

private data class InputBounds(
    val viewLeft: Float,
    val viewTop: Float,
    val viewW: Float,
    val viewH: Float,
    val fbLeft: Float,
    val fbTop: Float,
    val fbW: Float,
    val fbH: Float,
)

private fun resolveInputBounds(inputView: LorieView, fallbackWidth: Int, fallbackHeight: Int): InputBounds {
    val rect = inputView.inputSourceRect
    val vp = inputView.inputViewport
    val hasViewport = vp.width() > 0 && vp.height() > 0 && rect.width() > 0f && rect.height() > 0f
    return if (hasViewport) {
        InputBounds(
            viewLeft = vp.left.toFloat(),
            viewTop = vp.top.toFloat(),
            viewW = vp.width().toFloat(),
            viewH = vp.height().toFloat(),
            fbLeft = rect.left,
            fbTop = rect.top,
            fbW = rect.width(),
            fbH = rect.height(),
        )
    } else {
        InputBounds(
            viewLeft = 0f,
            viewTop = 0f,
            viewW = fallbackWidth.toFloat(),
            viewH = fallbackHeight.toFloat(),
            fbLeft = 0f,
            fbTop = 0f,
            fbW = fallbackWidth.toFloat(),
            fbH = fallbackHeight.toFloat(),
        )
    }
}

private fun mapCursorToView(
    cursorX: Float,
    cursorY: Float,
    srcLeft: Float,
    srcTop: Float,
    srcWidth: Float,
    srcHeight: Float,
    vpLeft: Int,
    vpTop: Int,
    vpWidth: Int,
    vpHeight: Int,
): Pair<Float, Float>? {
    if (srcWidth <= 0f || srcHeight <= 0f || vpWidth <= 0 || vpHeight <= 0) {
        return null
    }
    val normX = ((cursorX - srcLeft) / srcWidth).coerceIn(0f, 1f)
    val normY = ((cursorY - srcTop) / srcHeight).coerceIn(0f, 1f)
    return (vpLeft + normX * vpWidth) to (vpTop + normY * vpHeight)
}
