// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun updateStepText(step: LunixisUpdateChecker.Step?): String? = when (step) {
    is LunixisUpdateChecker.Step.Downloading -> stringResource(R.string.update_downloading, (step.fraction * 100).toInt())
    LunixisUpdateChecker.Step.Installing -> stringResource(R.string.update_installing)
    null -> null
}

@Composable
fun LunixisUpdateBanner() {
    val context = LocalContext.current
    val available by LunixisUpdateChecker.available.collectAsState()
    val dismissed by LunixisUpdateChecker.dismissed.collectAsState()
    val step by LunixisUpdateChecker.step.collectAsState()
    val release = available ?: return
    if (dismissed == release.version) return

    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.update_available, release.version),
                    color = SuiteColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = updateStepText(step)
                        ?: stringResource(R.string.update_banner_detail, LunixisUpdateChecker.current),
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (step == null) SuiteColors.Accent else SuiteColors.SurfaceInteractive)
                    .clickable(enabled = step == null) { LunixisUpdateChecker.download(context) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.update_action),
                    color = if (step == null) SuiteColors.OnAccent else SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "x",
                color = SuiteColors.TextMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { LunixisUpdateChecker.dismiss(context, release.version) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun LunixisUpdateCard(
    selectedKey: String,
    onFocus: (String) -> Unit,
) {
    val context = LocalContext.current
    val checking by LunixisUpdateChecker.checking.collectAsState()
    val result by LunixisUpdateChecker.lastResult.collectAsState()
    val auto by LunixisUpdateChecker.automatic.collectAsState()
    val available by LunixisUpdateChecker.available.collectAsState()
    val step by LunixisUpdateChecker.step.collectAsState()

    SuiteSectionLabel(stringResource(R.string.sec_updates))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InfoLine("Lunixis", "v${LunixisUpdateChecker.current}")
            SuiteDivider()
            available?.let { r ->
                SuitePrimaryButton(
                    text = updateStepText(step) ?: stringResource(R.string.update_install, r.version),
                    onClick = {
                        onFocus("update_download")
                        if (step == null) LunixisUpdateChecker.download(context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SuiteSettingRow(
                title = stringResource(R.string.setting_check_updates),
                subtitle = if (checking) stringResource(R.string.update_checking) else result,
                selected = selectedKey == "check_updates",
                onSelect = {
                    onFocus("check_updates")
                    if (!checking) LunixisUpdateChecker.check(context, userAsked = true)
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.setting_auto_updates),
                subtitle = stringResource(R.string.opt_auto_updates_sub),
                selected = selectedKey == "auto_updates",
                onSelect = {
                    onFocus("auto_updates")
                    LunixisUpdateChecker.setAutomatic(context, !auto)
                },
                control = {
                    SuiteToggle(auto) {
                        onFocus("auto_updates")
                        LunixisUpdateChecker.setAutomatic(context, it)
                    }
                },
            )
        }
    }
}
