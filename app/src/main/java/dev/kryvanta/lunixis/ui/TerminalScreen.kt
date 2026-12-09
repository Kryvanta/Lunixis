// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import dev.kryvanta.lunixis.terminal.ExtraKeysBar
import dev.kryvanta.lunixis.terminal.LunixisTerminalClient
import dev.kryvanta.lunixis.terminal.TerminalExtraKeysState

private val TERMINAL_SNIPPETS = listOf(
    "apt update" to "apt-get update && apt-get upgrade -y\n",
    "htop" to "htop\n",
    "free -h" to "free -h && df -h /\n",
    "ip -br a" to "ip -br a\n",
    "code-server" to "code-server --bind-addr 127.0.0.1:8080 --auth none &\n",
    "clear" to "clear\n",
)

@Composable
fun TerminalScreen(
    distroName: String,
    tabs: List<TerminalTab>,
    activeTabId: Int?,
    session: TerminalSession?,
    terminalClient: LunixisTerminalClient,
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
    var showSnippets by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            terminalViewRef = null
            onTerminalViewChanged(null)
        }
    }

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
                .background(SuiteColors.Surface),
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
                    TerminalIcon(tint = SuiteColors.Accent, size = 18.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "$distroName - Terminal",
                        color = SuiteColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(SuiteRadius.Small))
                            .background(SuiteColors.SurfaceElevated)
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!clipText.isNullOrEmpty()) {
                                    session?.write(clipText)
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Text(text = stringResource(R.string.term_paste), color = SuiteColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(SuiteRadius.Small))
                            .background(SuiteColors.SurfaceElevated)
                            .clickable { showSnippets = true }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Text(text = stringResource(R.string.term_snippets), color = SuiteColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(SuiteRadius.Small))
                            .background(SuiteColors.SurfaceElevated)
                            .clickable {
                                fontSizePx = (fontSizePx - 3).coerceAtLeast(16)
                                terminalViewRef?.setTextSize(fontSizePx)
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Text(text = "A-", color = SuiteColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(SuiteRadius.Small))
                            .background(SuiteColors.SurfaceElevated)
                            .clickable {
                                fontSizePx = (fontSizePx + 3).coerceAtMost(46)
                                terminalViewRef?.setTextSize(fontSizePx)
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Text(text = "A+", color = SuiteColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(SuiteRadius.Small))
                            .background(SuiteColors.SurfaceElevated)
                            .clickable(onClick = onBackHome)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.back_home),
                            color = SuiteColors.TextPrimary,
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
                                .clip(RoundedCornerShape(SuiteRadius.Small))
                                .background(if (isActive) SuiteColors.Accent else SuiteColors.SurfaceElevated)
                                .clickable { onSelectTab(tab.id) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = tab.title,
                                color = if (isActive) androidx.compose.ui.graphics.Color.White else SuiteColors.TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (tabs.size > 1) {
                                Text(
                                    text = "x",
                                    color = if (isActive) androidx.compose.ui.graphics.Color.White else SuiteColors.TextMuted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable { onCloseTab(tab.id) },
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(SuiteRadius.Small))
                            .background(SuiteColors.SurfaceElevated)
                            .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Small))
                            .clickable(onClick = onAddTab)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "+",
                            color = SuiteColors.Accent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            SuiteDivider()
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
                imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            },
        )
    }

    if (showSnippets) {
        AlertDialog(
            containerColor = SuiteColors.SurfaceElevated,
            titleContentColor = SuiteColors.TextPrimary,
            textContentColor = SuiteColors.TextMuted,
            onDismissRequest = { showSnippets = false },
            title = { Text(stringResource(R.string.term_snippets), fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, cmd) in TERMINAL_SNIPPETS) {
                        SuiteSelectableItem(
                            selected = false,
                            onClick = {
                                showSnippets = false
                                session?.write(cmd)
                            },
                        ) {
                            Column {
                                Text(text = label, color = SuiteColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(text = cmd.trim(), color = SuiteColors.TextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showSnippets = false }) {
                    Text(stringResource(R.string.btn_cancel), color = SuiteColors.TextPrimary)
                }
            },
        )
    }
}
