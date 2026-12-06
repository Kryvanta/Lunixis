// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.input

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pure-Dark desktop control dock providing mouse clicks, Enter/Backspace,
 * modifiers, arrow keys, F-keys, zoom/mute/menu actions, terminal switch, and stop.
 */
@Composable
fun DesktopKeyboardBar(
    pointerMode: PointerMode,
    touchpadLabel: String,
    directTouchLabel: String,
    keyboardLabel: String,
    terminalLabel: String,
    stopLabel: String,
    onTogglePointerMode: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStopSession: () -> Unit,
    onSendKey: (keyCode: Int, down: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onLeftClick: () -> Unit = {},
    onRightClick: () -> Unit = {},
    onAppsClick: (() -> Unit)? = null,
    onZoomOut: (() -> Unit)? = null,
    onZoomReset: (() -> Unit)? = null,
    onZoomIn: (() -> Unit)? = null,
    isAudioMuted: Boolean = false,
    onToggleMute: (() -> Unit)? = null,
    muteLabel: String = "Tắt tiếng",
    unmuteLabel: String = "Bật tiếng",
    showStatsOverlay: Boolean = false,
    onToggleStatsOverlay: (() -> Unit)? = null,
    externalDisplayConnected: Boolean = false,
    externalDisplayActive: Boolean = false,
    onToggleExternalDisplay: (() -> Unit)? = null,
    onBackHome: (() -> Unit)? = null,
    backHomeLabel: String = "Boot Menu",
) {
    var ctrlHeld by remember { mutableStateOf(false) }
    var altHeld by remember { mutableStateOf(false) }
    var superHeld by remember { mutableStateOf(false) }
    val currentOnSendKey by rememberUpdatedState(onSendKey)

    DisposableEffect(Unit) {
        onDispose {
            if (ctrlHeld) currentOnSendKey(KeyEvent.KEYCODE_CTRL_LEFT, false)
            if (altHeld) currentOnSendKey(KeyEvent.KEYCODE_ALT_LEFT, false)
            if (superHeld) currentOnSendKey(KeyEvent.KEYCODE_META_LEFT, false)
        }
    }

    fun tapKey(keyCode: Int) {
        onSendKey(keyCode, true)
        onSendKey(keyCode, false)
        if (ctrlHeld) {
            onSendKey(KeyEvent.KEYCODE_CTRL_LEFT, false)
            ctrlHeld = false
        }
        if (altHeld) {
            onSendKey(KeyEvent.KEYCODE_ALT_LEFT, false)
            altHeld = false
        }
        if (superHeld) {
            onSendKey(KeyEvent.KEYCODE_META_LEFT, false)
            superHeld = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF000000)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xFF1A1A1C)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onAppsClick != null) {
                BarButton("Apps", highlighted = true, onClick = onAppsClick)
            }
            BarButton(keyboardLabel, onClick = onToggleKeyboard)
            BarButton(
                if (pointerMode == PointerMode.TOUCHPAD) touchpadLabel else directTouchLabel,
                highlighted = pointerMode == PointerMode.DIRECT_TOUCH,
                onClick = onTogglePointerMode,
            )
            BarButton("LMB", onClick = onLeftClick)
            BarButton("RMB", onClick = onRightClick)
            BarButton("Enter") { tapKey(KeyEvent.KEYCODE_ENTER) }
            BarButton("Bksp") { tapKey(KeyEvent.KEYCODE_DEL) }
            BarButton("Ctrl", highlighted = ctrlHeld) {
                ctrlHeld = !ctrlHeld
                onSendKey(KeyEvent.KEYCODE_CTRL_LEFT, ctrlHeld)
            }
            BarButton("Alt", highlighted = altHeld) {
                altHeld = !altHeld
                onSendKey(KeyEvent.KEYCODE_ALT_LEFT, altHeld)
            }
            BarButton("Super", highlighted = superHeld) {
                superHeld = !superHeld
                onSendKey(KeyEvent.KEYCODE_META_LEFT, superHeld)
            }
            BarButton("Esc") { tapKey(KeyEvent.KEYCODE_ESCAPE) }
            BarButton("Tab") { tapKey(KeyEvent.KEYCODE_TAB) }
            BarButton("Left") { tapKey(KeyEvent.KEYCODE_DPAD_LEFT) }
            BarButton("Up") { tapKey(KeyEvent.KEYCODE_DPAD_UP) }
            BarButton("Down") { tapKey(KeyEvent.KEYCODE_DPAD_DOWN) }
            BarButton("Right") { tapKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
            BarButton("F1") { tapKey(KeyEvent.KEYCODE_F1) }
            BarButton("F2") { tapKey(KeyEvent.KEYCODE_F2) }
            BarButton("F3") { tapKey(KeyEvent.KEYCODE_F3) }
            BarButton("F4") { tapKey(KeyEvent.KEYCODE_F4) }
            BarButton("F5") { tapKey(KeyEvent.KEYCODE_F5) }
            BarButton("F6") { tapKey(KeyEvent.KEYCODE_F6) }
            BarButton("F7") { tapKey(KeyEvent.KEYCODE_F7) }
            BarButton("F8") { tapKey(KeyEvent.KEYCODE_F8) }
            BarButton("F9") { tapKey(KeyEvent.KEYCODE_F9) }
            BarButton("F10") { tapKey(KeyEvent.KEYCODE_F10) }
            BarButton("F11") { tapKey(KeyEvent.KEYCODE_F11) }
            BarButton("F12") { tapKey(KeyEvent.KEYCODE_F12) }
            BarButton(terminalLabel, onClick = onOpenTerminal)
            if (onZoomOut != null) {
                BarButton("Z-", onClick = onZoomOut)
            }
            if (onZoomReset != null) {
                BarButton("100%", onClick = onZoomReset)
            }
            if (onZoomIn != null) {
                BarButton("Z+", onClick = onZoomIn)
            }
            if (onToggleMute != null) {
                BarButton(
                    if (isAudioMuted) unmuteLabel else muteLabel,
                    highlighted = isAudioMuted,
                    onClick = onToggleMute,
                )
            }
            if (onToggleStatsOverlay != null) {
                BarButton("HUD", highlighted = showStatsOverlay, onClick = onToggleStatsOverlay)
            }
            if (externalDisplayConnected && onToggleExternalDisplay != null) {
                BarButton("HDMI", highlighted = externalDisplayActive, onClick = onToggleExternalDisplay)
            }
            if (onBackHome != null) {
                BarButton(backHomeLabel, onClick = onBackHome)
            }
            BarButton(stopLabel, danger = true, onClick = onStopSession)
        }
    }
}

@Composable
private fun BarButton(
    label: String,
    highlighted: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        danger -> Color(0x2EFF453A)
        highlighted -> Color(0xFF0A84FF)
        else -> Color(0xFF1C1C1F)
    }
    val fg = when {
        danger -> Color(0xFFFF453A)
        highlighted -> Color.White
        else -> Color(0xFFF2F2F7)
    }
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
