// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class TerminalExtraKeysState(
    val ctrlActive: Boolean = false,
    val altActive: Boolean = false,
)

/**
 * Extra-key toolbar for terminal input (ESC, TAB, CTRL, ALT, punctuation, arrows, keyboard toggle).
 */
@Composable
fun ExtraKeysBar(
    state: TerminalExtraKeysState,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onSendSequence: (String) -> Unit,
    onToggleKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF14161A))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        KeyBtn("ESC") { onSendSequence("\u001b") }
        KeyBtn("TAB") { onSendSequence("\t") }
        KeyBtn("CTRL", highlighted = state.ctrlActive, onClick = onToggleCtrl)
        KeyBtn("ALT", highlighted = state.altActive, onClick = onToggleAlt)
        KeyBtn("-") { onSendSequence("-") }
        KeyBtn("/") { onSendSequence("/") }
        KeyBtn("|") { onSendSequence("|") }
        KeyBtn("HOME") { onSendSequence("\u001b[H") }
        KeyBtn("END") { onSendSequence("\u001b[F") }
        KeyBtn("UP") { onSendSequence("\u001b[A") }
        KeyBtn("DOWN") { onSendSequence("\u001b[B") }
        KeyBtn("LEFT") { onSendSequence("\u001b[D") }
        KeyBtn("RIGHT") { onSendSequence("\u001b[C") }
        KeyBtn("KBD", onClick = onToggleKeyboard)
    }
}

@Composable
private fun KeyBtn(
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (highlighted) MaterialTheme.colorScheme.primary else Color(0xFF23272F)
    val fg = if (highlighted) MaterialTheme.colorScheme.onPrimary else Color(0xFFE6EAF0)
    TextButton(
        onClick = onClick,
        modifier = Modifier.height(34.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        colors = ButtonDefaults.textButtonColors(containerColor = bg, contentColor = fg),
    ) {
        Text(text = label, fontSize = 12.sp)
    }
}
