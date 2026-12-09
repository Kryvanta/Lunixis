// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.lunixis.display.X11State

@Composable
fun BootProgressScreen(
    state: BootProgressState,
    x11State: X11State,
    onCancelOrBack: () -> Unit,
    onRetry: () -> Unit,
) {
    val (displayLabel, dotColor) = when (x11State) {
        is X11State.Running -> "display: RUNNING (X11 :0)" to SuiteColors.Success
        is X11State.Starting -> "display: CONNECTING... (X11 :0)" to SuiteColors.Warn
        is X11State.Error -> "display: ERROR (${x11State.message})" to SuiteColors.Error
        is X11State.Stopped -> "display: STANDBY" to SuiteColors.TextMuted
    }

    val title = when (state.target) {
        BootTarget.DESKTOP_XFCE -> stringResource(R.string.starting_xfce)
        BootTarget.TERMINAL -> stringResource(R.string.starting_terminal)
    }

    SuiteBackdrop {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .systemBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = displayLabel,
                        color = dotColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SuiteColors.SurfaceElevated)
                        .clickable(onClick = onCancelOrBack)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_cancel),
                        color = SuiteColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                SuiteCard(cornerRadius = SuiteRadius.Card, padding = 20.dp) {
                    Text(
                        text = title,
                        color = SuiteColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    LinearProgressIndicator(
                        progress = { state.progressFraction.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (state.errorMessage != null) SuiteColors.Error else SuiteColors.Accent,
                        trackColor = SuiteColors.SurfaceInteractive,
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (step in state.steps) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StepIndicator(step.status)
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = step.label,
                                    color = when (step.status) {
                                        BootStepStatus.ACTIVE -> SuiteColors.TextPrimary
                                        BootStepStatus.DONE -> SuiteColors.TextMuted
                                        BootStepStatus.ERROR -> SuiteColors.Error
                                        BootStepStatus.PENDING -> SuiteColors.TextSubtle
                                    },
                                    fontSize = 14.sp,
                                    fontWeight = if (step.status == BootStepStatus.ACTIVE) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "${state.statusDetail} - ${state.elapsedSeconds} s",
                        color = if (state.errorMessage != null) SuiteColors.Error else SuiteColors.TextMuted,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        fontSize = 12.sp,
                    )

                    if (state.recentLogs.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        val logText = remember(state.recentLogs) { state.recentLogs.joinToString("\n") }
                        val logScrollState = rememberScrollState()
                        LaunchedEffect(state.recentLogs) {
                            logScrollState.scrollTo(logScrollState.maxValue)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(124.dp)
                                .clip(RoundedCornerShape(SuiteRadius.Control))
                                .background(SuiteColors.Bg)
                                .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Control))
                                .verticalScroll(logScrollState)
                                .padding(12.dp),
                        ) {
                            Text(
                                text = logText,
                                color = SuiteColors.TextMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                            )
                        }
                    }

                    if (state.errorMessage != null) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SuiteSecondaryButton(
                                text = stringResource(R.string.back_home),
                                onClick = onCancelOrBack,
                                modifier = Modifier.weight(1f),
                            )
                            SuitePrimaryButton(
                                text = stringResource(R.string.btn_retry),
                                trailingPlayIcon = true,
                                onClick = onRetry,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.keep_open_notice),
                            color = SuiteColors.TextSubtle,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepIndicator(status: BootStepStatus) {
    when (status) {
        BootStepStatus.DONE -> {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(SuiteColors.Success),
                contentAlignment = Alignment.Center,
            ) {
                CheckIcon(tint = Color.Black, size = 11.dp)
            }
        }
        BootStepStatus.ACTIVE -> {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = SuiteColors.Accent,
            )
        }
        BootStepStatus.ERROR -> {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(SuiteColors.Error),
                contentAlignment = Alignment.Center,
            ) {
                AlertIcon(tint = Color.White, size = 12.dp)
            }
        }
        BootStepStatus.PENDING -> {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, SuiteColors.Border, CircleShape),
            )
        }
    }
}
