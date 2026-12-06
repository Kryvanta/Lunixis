// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.graphics.Color
import android.graphics.Typeface
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import dev.kryvanta.koreon.terminal.ExtraKeysBar
import dev.kryvanta.koreon.terminal.KoreonTerminalClient
import dev.kryvanta.koreon.terminal.TerminalExtraKeysState

@Composable
fun TerminalScreen(
    distroName: String,
    tabs: List<TerminalTab>,
    activeTabId: Int?,
    session: TerminalSession?,
    terminalClient: KoreonTerminalClient,
    onTerminalViewChanged: (TerminalView?) -> Unit,
    extraKeysState: TerminalExtraKeysState,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onAddTab: () -> Unit,
    onCloseTab: (Int) -> Unit,
    onBackHome: () -> Unit,
) {
    val context = LocalContext.current
    var terminalViewRef by remember { mutableStateOf<TerminalView?>(null) }
    var fontSizePx by remember { mutableIntStateOf(28) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(UefiColors.Surface),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    TerminalIcon(tint = UefiColors.Accent, size = 18.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "$distroName - Terminal",
                        color = UefiColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DeskRadius.Small))
                            .background(UefiColors.SurfaceElevated)
                            .clickable {
                                fontSizePx = (fontSizePx - 3).coerceAtLeast(16)
                                terminalViewRef?.setTextSize(fontSizePx)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(text = "A-", color = UefiColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DeskRadius.Small))
                            .background(UefiColors.SurfaceElevated)
                            .clickable {
                                fontSizePx = (fontSizePx + 3).coerceAtMost(46)
                                terminalViewRef?.setTextSize(fontSizePx)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(text = "A+", color = UefiColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DeskRadius.Small))
                            .background(UefiColors.SurfaceElevated)
                            .clickable(onClick = onBackHome)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.back_home),
                            color = UefiColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            if (tabs.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (tab in tabs) {
                        val isActive = tab.id == activeTabId
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(DeskRadius.Small))
                                .background(if (isActive) UefiColors.Accent else UefiColors.SurfaceElevated)
                                .clickable { onSelectTab(tab.id) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = tab.title,
                                color = if (isActive) androidx.compose.ui.graphics.Color.White else UefiColors.TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (tabs.size > 1) {
                                Text(
                                    text = "x",
                                    color = if (isActive) androidx.compose.ui.graphics.Color.White else UefiColors.TextMuted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable { onCloseTab(tab.id) },
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DeskRadius.Small))
                            .background(UefiColors.SurfaceElevated)
                            .border(1.dp, UefiColors.Border, RoundedCornerShape(DeskRadius.Small))
                            .clickable(onClick = onAddTab)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "+",
                            color = UefiColors.Accent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            UefiDivider()
        }

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { ctx ->
                TerminalView(ctx, null).apply {
                    setBackgroundColor(Color.BLACK)
                    setTextSize(fontSizePx)
                    setTypeface(Typeface.MONOSPACE)
                    setTerminalViewClient(terminalClient)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    terminalViewRef = this
                    onTerminalViewChanged(this)
                    session?.let { attachSession(it) }
                    post { requestFocus() }
                }
            },
            update = { view ->
                if (terminalViewRef !== view) {
                    terminalViewRef = view
                    onTerminalViewChanged(view)
                }
                if (session != null && view.currentSession !== session) {
                    view.attachSession(session)
                    view.onScreenUpdated()
                }
            },
        )

        ExtraKeysBar(
            state = extraKeysState,
            onToggleCtrl = onToggleCtrl,
            onToggleAlt = onToggleAlt,
            onSendSequence = { seq ->
                session?.write(seq)
            },
            onToggleKeyboard = {
                val view = terminalViewRef ?: return@ExtraKeysBar
                view.requestFocus()
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm?.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
            },
        )
    }
}
