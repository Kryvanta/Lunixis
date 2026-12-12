// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.x11.LorieView
import dev.kryvanta.lunixis.display.ExternalDisplayDetector
import dev.kryvanta.lunixis.display.ExternalDisplayInfo
import dev.kryvanta.lunixis.display.LunixisExternalPresentation
import dev.kryvanta.lunixis.display.X11SessionController
import dev.kryvanta.lunixis.display.X11State
import dev.kryvanta.lunixis.input.DesktopKeyboardBar
import dev.kryvanta.lunixis.input.LorieInputSink
import dev.kryvanta.lunixis.input.PointerMode
import dev.kryvanta.lunixis.input.TouchpadInputHandler
import dev.kryvanta.lunixis.input.X11InputSink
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
    toastMessage: String? = null,
    isAudioMuted: Boolean = false,
    webStreamActive: Boolean = false,
    memoryPressureWarning: String? = null,
    onMemoryPressureSample: (MemoryPressure) -> Unit = {},
    onTrimBackgroundMemory: () -> Unit = {},
    onDismissMemoryPressureWarning: () -> Unit = {},
    onStopWebStream: () -> Unit = {},
    onTogglePointerMode: () -> Unit,
    onToggleMute: () -> Unit = {},
    onToggleStatsOverlay: () -> Unit = {},
    onToggleExternalDisplay: () -> Unit = {},
    onOpenTerminal: () -> Unit,
    onBackHome: () -> Unit = {},
    onStopSession: () -> Unit,
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    var internalLorieView by remember { mutableStateOf<LorieView?>(null) }
    var externalLorieView by remember { mutableStateOf<LorieView?>(null) }
    var presentationRef by remember { mutableStateOf<LunixisExternalPresentation?>(null) }
    var inputHandlerRef by remember { mutableStateOf<TouchpadInputHandler?>(null) }
    var attached by remember { mutableStateOf(false) }
    var cursorViewPos by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudThermalState by remember { mutableStateOf(ThermalState.NORMAL) }
    var hudMemoryPressure by remember { mutableStateOf(MemoryPressure.NORMAL) }

    val ext = if (settings.externalDisplayEnabled) externalDisplay else null
    val activeExternal = ext != null
    val targetLorieView = if (activeExternal) externalLorieView else internalLorieView
    val effectivePointerMode = if (activeExternal) PointerMode.TOUCHPAD else settings.pointerMode

    DisposableEffect(hostView) {
        val previous = hostView.keepScreenOn
        hostView.keepScreenOn = true
        onDispose { hostView.keepScreenOn = previous }
    }

    LaunchedEffect(settings.showStatsOverlay, x11State) {
        if (!settings.showStatsOverlay) {
            hudText = null
            hudThermalState = ThermalState.NORMAL
            hudMemoryPressure = MemoryPressure.NORMAL
            if (x11State !is X11State.Running) return@LaunchedEffect
            while (true) {
                val snap = withContext(Dispatchers.IO) { SystemStatsMonitor.sample(context) }
                onMemoryPressureSample(SystemStatsMonitor.memoryPressure(snap))
                delay(4000L)
            }
        }
        while (true) {
            val snap = withContext(Dispatchers.IO) { SystemStatsMonitor.sample(context) }
            hudText = SystemStatsMonitor.formatHudLine(snap)
            hudThermalState = SystemStatsMonitor.thermalState(snap.cpuTempC)
            val pressure = SystemStatsMonitor.memoryPressure(snap)
            hudMemoryPressure = pressure
            onMemoryPressureSample(pressure)
            delay(2000L)
        }
    }

    LaunchedEffect(ext?.displayId, x11State, webStreamActive) {
        if (webStreamActive || ext == null || x11State !is X11State.Running) {
            x11Controller.detachView(externalLorieView)
            presentationRef?.dismiss()
            presentationRef = null
            externalLorieView = null
            return@LaunchedEffect
        }
        val displayObj = externalDisplayDetector.findDisplay(ext.displayId)
        if (displayObj == null) {
            x11Controller.detachView(externalLorieView)
            presentationRef?.dismiss()
            presentationRef = null
            externalLorieView = null
            return@LaunchedEffect
        }
        x11Controller.detachView(externalLorieView)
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
            x11Controller.detachView(externalLorieView)
            presentationRef?.dismiss()
            presentationRef = null
        }
    }

    fun syncCursorPos(view: LorieView?) {
        view ?: return
        if (activeExternal) {
            presentationRef?.syncCursor()
            return
        }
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

    LaunchedEffect(activeExternal, internalLorieView, externalLorieView) {
        internalLorieView?.freezeDimensions(activeExternal)
        internalLorieView?.setKeyForwardTarget(if (activeExternal) externalLorieView else null)
    }

    LaunchedEffect(effectivePointerMode, settings.touchpadSensitivity, targetLorieView) {
        val view = targetLorieView ?: return@LaunchedEffect
        inputHandlerRef = TouchpadInputHandler(
            sink = LorieInputSink(view),
            mode = effectivePointerMode,
            sensitivity = settings.touchpadSensitivity,
        )
    }
    LaunchedEffect(settings, internalLorieView, activeExternal) {
        if (!activeExternal) {
            internalLorieView?.applyConfig(settings.toLorieViewConfig())
        }
    }
    LaunchedEffect(settings, presentationRef) {
        presentationRef?.applyBaseConfig(settings.toLorieViewConfig())
    }
    LaunchedEffect(x11State, targetLorieView, activeExternal, webStreamActive) {
        val view = targetLorieView
        if (webStreamActive || x11State !is X11State.Running || view == null) {
            if (view != null && !webStreamActive) {
                x11Controller.detachView(view)
            }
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
    val currentInputHandler by rememberUpdatedState(inputHandlerRef)
    val currentActiveExternal by rememberUpdatedState(activeExternal)
    val currentPresentation by rememberUpdatedState(presentationRef)
    DisposableEffect(x11Controller) {
        onDispose {
            internalLorieView?.setKeyForwardTarget(null)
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
                modifier = if (activeExternal && externalLorieView != null) {
                    Modifier.size(1.dp)
                } else {
                    Modifier.fillMaxSize()
                },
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
                            val handled = forwardTouchToLorie(activeHandler, inputView, v.width, v.height, event)
                            syncCursorPos(inputView)
                            post { syncCursorPos(inputView) }
                            handled
                        }
                        setOnGenericMotionListener { v, event ->
                            val inputView = currentTargetLorieView ?: this
                            val activeHandler = inputHandlerRef ?: handler
                            val handled = forwardMouseToLorie(activeHandler, inputView, v.width, v.height, event)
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
                    view.freezeDimensions(activeExternal)
                },
            )

            if (ext != null && x11State is X11State.Running) {
                ExternalTrackpadPanel(
                    ext = ext,
                    onToggleKeyboard = { internalLorieView?.toggleKeyboardVisible() },
                    onSwitchToPhoneScreen = onToggleExternalDisplay,
                    onTouchInput = { v, event ->
                        val inputView = currentTargetLorieView ?: return@ExternalTrackpadPanel false
                        val activeHandler = currentInputHandler ?: return@ExternalTrackpadPanel false
                        val handled = forwardTouchToLorie(activeHandler, inputView, v.width, v.height, event)
                        if (currentActiveExternal) {
                            currentPresentation?.syncCursor()
                        }
                        handled
                    },
                    onHardwareMouseInput = { v, event ->
                        val inputView = currentTargetLorieView ?: return@ExternalTrackpadPanel false
                        val activeHandler = currentInputHandler ?: return@ExternalTrackpadPanel false
                        val handled = forwardMouseToLorie(activeHandler, inputView, v.width, v.height, event)
                        if (handled && currentActiveExternal) {
                            currentPresentation?.syncCursor()
                        }
                        handled
                    },
                    onMouseButton = { button, down ->
                        val view = currentTargetLorieView ?: return@ExternalTrackpadPanel
                        view.sendMouseEvent(0f, 0f, button, down, true)
                        if (currentActiveExternal) {
                            currentPresentation?.syncCursor()
                        }
                    },
                )
            }

            // Draw crisp arrow cursor synced with the X11 server cursor position when displaying locally.
            if (!webStreamActive && !activeExternal && x11State is X11State.Running && cursorViewPos != null) {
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
                val hudColor = when {
                    hudThermalState == ThermalState.HOT || hudMemoryPressure == MemoryPressure.CRITICAL -> SuiteColors.Error
                    hudThermalState == ThermalState.WARM || hudMemoryPressure == MemoryPressure.MODERATE -> SuiteColors.Warn
                    else -> SuiteColors.Success
                }
                Text(
                    text = hudText ?: "",
                    color = hudColor,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (memoryPressureWarning != null && x11State is X11State.Running) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 36.dp, start = 12.dp, end = 12.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Error, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = memoryPressureWarning,
                        color = SuiteColors.Error,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = stringResource(R.string.btn_trim_ram),
                        color = SuiteColors.Accent,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(SuiteColors.Accent.copy(alpha = 0.16f))
                            .clickable { onTrimBackgroundMemory() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.btn_dismiss),
                        color = SuiteColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onDismissMemoryPressureWarning() }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }

            if (toastMessage != null && x11State is X11State.Running) {
                Text(
                    text = toastMessage,
                    color = SuiteColors.Success,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Success.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            if (webStreamActive && x11State is X11State.Running) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(SuiteRadius.Card))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Card))
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.web_stream_active_title),
                        color = SuiteColors.TextPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.web_stream_active_desc),
                        color = SuiteColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .clip(RoundedCornerShape(SuiteRadius.Control))
                            .background(SuiteColors.Accent)
                            .clickable(onClick = onStopWebStream)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.btn_use_phone_screen),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            if (x11State !is X11State.Running || statusMessage != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(SuiteRadius.Card))
                        .background(SuiteColors.Surface.copy(alpha = 0.94f))
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Card))
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (x11State is X11State.Starting) {
                        CircularProgressIndicator(color = SuiteColors.Accent)
                    }
                    Text(
                        text = statusMessage ?: when (x11State) {
                            is X11State.Error -> x11State.message
                            else -> stringResource(R.string.desktop_starting)
                        },
                        color = SuiteColors.TextPrimary,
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
                                    .clip(RoundedCornerShape(SuiteRadius.Control))
                                    .background(SuiteColors.Accent)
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
                                    .clip(RoundedCornerShape(SuiteRadius.Control))
                                    .background(SuiteColors.SurfaceElevated)
                                    .border(1.dp, SuiteColors.BorderMedium, RoundedCornerShape(SuiteRadius.Control))
                                    .clickable(onClick = onStopSession)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.back_home),
                                    color = SuiteColors.TextPrimary,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }

        DesktopKeyboardBar(
            pointerMode = effectivePointerMode,
            touchpadLabel = stringResource(R.string.bar_touchpad),
            directTouchLabel = stringResource(R.string.bar_direct_touch),
            keyboardLabel = stringResource(R.string.bar_keyboard),
            terminalLabel = stringResource(R.string.bar_terminal),
            stopLabel = stringResource(R.string.bar_stop),
            onTogglePointerMode = onTogglePointerMode,
            onToggleKeyboard = { internalLorieView?.toggleKeyboardVisible() },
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

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun ExternalTrackpadPanel(
    ext: ExternalDisplayInfo,
    onToggleKeyboard: () -> Unit,
    onSwitchToPhoneScreen: () -> Unit,
    onTouchInput: (View, MotionEvent) -> Boolean,
    onHardwareMouseInput: (View, MotionEvent) -> Boolean,
    onMouseButton: (button: Int, down: Boolean) -> Unit,
) {
    val currentOnTouchInput by rememberUpdatedState(onTouchInput)
    val currentOnHardwareMouseInput by rememberUpdatedState(onHardwareMouseInput)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SuiteColors.Bg)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SuiteRadius.Control))
                .background(SuiteColors.Surface)
                .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Control))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(SuiteColors.Success),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${ext.name} (${ext.width}x${ext.height})",
                    color = SuiteColors.Accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.trackpad_mode_badge),
                    color = SuiteColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(SuiteColors.SurfaceElevated)
                    .border(1.dp, SuiteColors.BorderMedium, RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleKeyboard)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.bar_keyboard),
                    color = SuiteColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(SuiteColors.SurfaceSelected)
                    .border(1.dp, SuiteColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .clickable(onClick = onSwitchToPhoneScreen)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.trackpad_use_phone_screen),
                    color = SuiteColors.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(SuiteColors.Surface)
                .border(1.dp, SuiteColors.BorderMedium, RoundedCornerShape(16.dp)),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ExternalTrackpadView(ctx).apply {
                        onTouch = { v, event -> currentOnTouchInput(v, event) }
                        onHardwareMouse = { v, event -> currentOnHardwareMouseInput(v, event) }
                    }
                },
                update = { view ->
                    view.onTouch = { v, event -> currentOnTouchInput(v, event) }
                    view.onHardwareMouse = { v, event -> currentOnHardwareMouseInput(v, event) }
                },
            )

            Text(
                text = stringResource(R.string.external_trackpad_gestures),
                color = SuiteColors.TextSubtle,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TrackpadMouseButton(
                label = stringResource(R.string.trackpad_btn_left),
                modifier = Modifier.weight(1f),
                onStateChange = { down -> onMouseButton(X11InputSink.BUTTON_LEFT, down) },
            )
            TrackpadMouseButton(
                label = stringResource(R.string.trackpad_btn_middle),
                modifier = Modifier.width(68.dp),
                onStateChange = { down -> onMouseButton(X11InputSink.BUTTON_MIDDLE, down) },
            )
            TrackpadMouseButton(
                label = stringResource(R.string.trackpad_btn_right),
                modifier = Modifier.weight(1f),
                onStateChange = { down -> onMouseButton(X11InputSink.BUTTON_RIGHT, down) },
            )
        }
    }
}

@Composable
private fun TrackpadMouseButton(
    label: String,
    modifier: Modifier = Modifier,
    onStateChange: (down: Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val currentOnStateChange by rememberUpdatedState(onStateChange)

    DisposableEffect(Unit) {
        onDispose {
            if (pressed) {
                pressed = false
                currentOnStateChange(false)
            }
        }
    }

    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(54.dp)
            .clip(shape)
            .background(if (pressed) SuiteColors.SurfaceSelected else SuiteColors.SurfaceElevated)
            .border(
                width = 1.dp,
                color = if (pressed) SuiteColors.Accent else SuiteColors.BorderMedium,
                shape = shape,
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    currentOnStateChange(true)
                    waitForUpOrCancellation()
                    if (pressed) {
                        pressed = false
                        currentOnStateChange(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (pressed) SuiteColors.Accent else SuiteColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private class ExternalTrackpadView(context: Context) : View(context) {

    var onTouch: ((View, MotionEvent) -> Boolean)? = null
    var onHardwareMouse: ((View, MotionEvent) -> Boolean)? = null

    private val density = resources.displayMetrics.density
    private val ringRadiusPx = 28f * density
    private val touchPoints = FloatArray(MAX_POINTS * 2)
    private var touchPointCount = 0

    private val gridPaint: Paint
    private val tileBitmap: Bitmap
    private val touchFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2E0A84FF
        style = Paint.Style.FILL
    }
    private val touchStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x880A84FF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    init {
        val stepPx = (28f * density).toInt().coerceAtLeast(8)
        val dotRadiusPx = 1.2f * density
        tileBitmap = Bitmap.createBitmap(stepPx, stepPx, Bitmap.Config.ARGB_8888)
        val tileCanvas = AndroidCanvas(tileBitmap)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x16FFFFFF
            style = Paint.Style.FILL
        }
        tileCanvas.drawCircle(stepPx * 0.5f, stepPx * 0.5f, dotRadiusPx, dotPaint)
        gridPaint = Paint().apply {
            shader = BitmapShader(tileBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val masked = event.actionMasked
        if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
            if (touchPointCount != 0) {
                touchPointCount = 0
                invalidate()
            }
        } else {
            val upIdx = if (masked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
            var out = 0
            val count = event.pointerCount
            for (i in 0 until count) {
                if (i == upIdx || out >= MAX_POINTS) continue
                touchPoints[out * 2] = event.getX(i)
                touchPoints[out * 2 + 1] = event.getY(i)
                out++
            }
            touchPointCount = out
            invalidate()
        }
        return onTouch?.invoke(this, event) ?: false
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        return onHardwareMouse?.invoke(this, event) ?: super.onGenericMotionEvent(event)
    }

    override fun onDraw(canvas: AndroidCanvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), gridPaint)
        for (i in 0 until touchPointCount) {
            val tx = touchPoints[i * 2]
            val ty = touchPoints[i * 2 + 1]
            canvas.drawCircle(tx, ty, ringRadiusPx, touchFillPaint)
            canvas.drawCircle(tx, ty, ringRadiusPx, touchStrokePaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        gridPaint.shader = null
        if (!tileBitmap.isRecycled) {
            tileBitmap.recycle()
        }
    }

    private companion object {
        const val MAX_POINTS = 10
    }
}

private fun forwardTouchToLorie(
    handler: TouchpadInputHandler,
    inputView: LorieView,
    viewWidth: Int,
    viewHeight: Int,
    event: MotionEvent,
): Boolean {
    val b = resolveInputBounds(inputView, viewWidth, viewHeight)
    return handler.onTouchEvent(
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
}

private fun forwardMouseToLorie(
    handler: TouchpadInputHandler,
    inputView: LorieView,
    viewWidth: Int,
    viewHeight: Int,
    event: MotionEvent,
): Boolean {
    val b = resolveInputBounds(inputView, viewWidth, viewHeight)
    return handler.handleHardwareMouseEvent(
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
}
