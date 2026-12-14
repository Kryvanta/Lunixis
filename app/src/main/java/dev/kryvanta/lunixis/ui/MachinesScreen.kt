// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import dev.kryvanta.lunixis.runtime.DistroCatalog
import dev.kryvanta.lunixis.session.shizuku.PrivilegeTier
import kotlinx.coroutines.delay

@Composable
fun MachinesScreen(
    selectedTarget: BootTarget,
    installState: InstallState,
    settings: LunixisSettings,
    hardwareInfo: DeviceHardwareInfo,
    installedDistroIds: Set<String> = emptySet(),
    privilegeTier: PrivilegeTier = PrivilegeTier.NONE,
    freeStorageBytes: Long = 0L,
    mesaInstalled: Boolean = false,
    webHubActive: Boolean = false,
    x11State: X11State,
    desktopRunning: Boolean,
    lastMessage: String?,
    onSelectTarget: (BootTarget) -> Unit,
    onBootTarget: (BootTarget) -> Unit,
    onQuickSelectDistro: (String) -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    onQuickSelectDesktopEnv: (DesktopEnvironment) -> Unit = {},
    onToggleWebHub: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    onOpenSetup: () -> Unit,
    onReturnDesktop: () -> Unit,
    onStopSession: () -> Unit,
    onDismissMessage: () -> Unit,
) {
    var autoBootRemaining by remember(settings.autoBootSeconds) {
        mutableIntStateOf(settings.autoBootSeconds)
    }
    var autoBootCancelled by remember { mutableStateOf(false) }

    LaunchedEffect(settings.autoBootSeconds, autoBootCancelled) {
        if (settings.autoBootSeconds > 0 && !autoBootCancelled) {
            autoBootRemaining = settings.autoBootSeconds
            while (autoBootRemaining > 0 && !autoBootCancelled) {
                delay(1000)
                autoBootRemaining--
            }
            if (!autoBootCancelled) {
                onBootTarget(selectedTarget)
            }
        }
    }

    val readyState = installState as? InstallState.Ready
    val activeDistro = DistroCatalog.byId(settings.selectedDistroId)
    val activeDe = settings.desktopEnvironment
    val deReady = readyState?.isDesktopReady(activeDe) == true
    val rootfsReady = readyState != null
    val sessionActive = desktopRunning || x11State is X11State.Running

    val selectedReady = when (selectedTarget) {
        BootTarget.DESKTOP_XFCE -> deReady
        BootTarget.TERMINAL -> rootfsReady
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Unified Page Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SuiteBrandIcon(size = 24.dp)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.app_name),
                color = SuiteColors.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                modifier = Modifier.weight(1f),
            )
        }

        LunixisUpdateBanner()

        if (!lastMessage.isNullOrBlank()) {
            Surface(
                color = SuiteColors.SurfaceSelected,
                border = BorderStroke(1.dp, SuiteColors.Accent),
                shape = RoundedCornerShape(SuiteRadius.Control),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDismissMessage() },
            ) {
                Text(
                    text = lastMessage,
                    color = SuiteColors.TextPrimary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        if (settings.autoBootSeconds > 0 && !autoBootCancelled) {
            Surface(
                color = SuiteColors.WarnBg,
                border = BorderStroke(1.dp, SuiteColors.Warn),
                shape = RoundedCornerShape(SuiteRadius.Control),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { autoBootCancelled = true },
            ) {
                Text(
                    text = stringResource(R.string.autoboot_countdown, autoBootRemaining),
                    color = SuiteColors.Warn,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        // Unified Primary Hero Card
        SuiteCard(cornerRadius = SuiteRadius.Card, padding = 14.dp) {
            // Preview Header Frame
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(142.dp)
                    .clip(RoundedCornerShape(SuiteRadius.Control))
                    .background(SuiteColors.Bg)
                    .border(1.dp, SuiteColors.Divider, RoundedCornerShape(SuiteRadius.Control))
                    .clickable {
                        autoBootCancelled = true
                        if (sessionActive) onReturnDesktop() else onBootTarget(selectedTarget)
                    },
            ) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MonitorIcon(
                        tint = if (sessionActive || selectedReady) SuiteColors.AccentBright else SuiteColors.TextSubtle,
                        size = 40.dp,
                    )
                    Text(
                        text = "${activeDistro.arch} - ${activeDistro.version}",
                        color = SuiteColors.TextSubtle,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }

                // Top-Start Status Pill
                val statusBg = when {
                    sessionActive -> SuiteColors.Accent
                    selectedReady -> SuiteColors.SuccessBg
                    else -> SuiteColors.SurfaceElevated
                }
                val statusFg = when {
                    sessionActive -> SuiteColors.OnAccent
                    selectedReady -> SuiteColors.Success
                    else -> SuiteColors.TextMuted
                }
                val statusLabel = when {
                    sessionActive -> "X11 :0"
                    selectedReady -> stringResource(R.string.badge_ready)
                    else -> stringResource(R.string.status_not_installed)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(statusBg)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = statusLabel,
                        color = statusFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // Top-End GPU Driver Badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (mesaInstalled) SuiteColors.SuccessBg else SuiteColors.SurfaceElevated)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(if (mesaInstalled) R.string.dash_gpu_turnip else R.string.dash_gpu_sw),
                        color = if (mesaInstalled) SuiteColors.Success else SuiteColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Bottom-End Display / Scale Pill
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(SuiteRadius.Small))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Small))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "${activeDe.label} - ${settings.displayScale}%",
                        color = SuiteColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = activeDistro.displayName,
                color = SuiteColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${activeDe.label} Desktop - ${privilegeTier.displayLabel(includeUid = false)}",
                color = SuiteColors.TextMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Split primary action and configuration row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sessionActive) {
                    SuitePrimaryButton(
                        text = stringResource(R.string.btn_open_desktop_view),
                        trailingPlayIcon = true,
                        onClick = onReturnDesktop,
                        modifier = Modifier.weight(1f),
                    )
                    SuiteSecondaryButton(
                        text = stringResource(R.string.bar_stop),
                        danger = true,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        onClick = onStopSession,
                    )
                } else {
                    SuitePrimaryButton(
                        text = if (selectedReady) {
                            stringResource(R.string.btn_boot_now)
                        } else {
                            stringResource(R.string.btn_download_and_boot)
                        },
                        trailingPlayIcon = true,
                        onClick = {
                            autoBootCancelled = true
                            onBootTarget(selectedTarget)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(SuiteRadius.Control))
                        .background(SuiteColors.SurfaceElevated)
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Control))
                        .clickable {
                            autoBootCancelled = true
                            onOpenSetup()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    SlidersIcon(tint = SuiteColors.TextPrimary, size = 19.dp)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            SuiteDivider()

            // 3-Column Hardware Telemetry Strip
            Row(modifier = Modifier.fillMaxWidth()) {
                TelemetryCol(
                    label = "RAM",
                    value = DeviceProbe.formatBytes(hardwareInfo.totalRamBytes),
                    modifier = Modifier.weight(1f),
                )
                TelemetryCol(
                    label = "CPUs",
                    value = "${hardwareInfo.cpuCores} cores",
                    modifier = Modifier.weight(1f),
                )
                TelemetryCol(
                    label = "Free",
                    value = if (freeStorageBytes > 0L) DeviceProbe.formatBytes(freeStorageBytes) else "-",
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SuiteSecondaryButton(
                    text = stringResource(if (webHubActive) R.string.dash_quick_hub_on else R.string.dash_quick_hub),
                    onClick = {
                        autoBootCancelled = true
                        onToggleWebHub()
                    },
                    modifier = Modifier.weight(1f),
                )
                SuiteSecondaryButton(
                    text = stringResource(R.string.dash_quick_store),
                    onClick = {
                        autoBootCancelled = true
                        onOpenApps()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 3-row Runtime Info card
        SuiteCard(cornerRadius = SuiteRadius.Card, padding = 0.dp) {
            InfoRowLine("Guest OS", activeDistro.displayName)
            SuiteDivider()
            InfoRowLine("Desktop", "${activeDe.label} (${settings.displayScale}%)")
            SuiteDivider()
            InfoRowLine("Privilege", privilegeTier.displayLabel(includeUid = false))
        }

        // Boot Target Selector Card
        SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BootTargetRow(
                    title = "${activeDe.label} Desktop",
                    subtitle = activeDe.description,
                    badge = if (deReady) stringResource(R.string.badge_ready) else "~120 MB",
                    badgeReady = deReady,
                    selected = selectedTarget == BootTarget.DESKTOP_XFCE,
                    icon = { tint -> MonitorIcon(tint = tint, size = 20.dp) },
                    onClick = {
                        autoBootCancelled = true
                        onSelectTarget(BootTarget.DESKTOP_XFCE)
                    },
                )

                BootTargetRow(
                    title = stringResource(R.string.target_terminal_title),
                    subtitle = stringResource(R.string.target_terminal_sub),
                    badge = if (rootfsReady) stringResource(R.string.badge_ready) else "~30 MB",
                    badgeReady = rootfsReady,
                    selected = selectedTarget == BootTarget.TERMINAL,
                    icon = { tint -> TerminalIcon(tint = tint, size = 20.dp) },
                    onClick = {
                        autoBootCancelled = true
                        onSelectTarget(BootTarget.TERMINAL)
                    },
                )
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = when (selectedTarget) {
                    BootTarget.DESKTOP_XFCE -> stringResource(R.string.desc_xfce)
                    BootTarget.TERMINAL -> stringResource(R.string.desc_terminal)
                },
                color = SuiteColors.TextMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Text(
                text = stringResource(R.string.security_notice),
                color = SuiteColors.TextSubtle,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun InfoRowLine(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = SuiteColors.TextMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            color = SuiteColors.TextPrimary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TelemetryCol(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = SuiteColors.TextMuted,
            fontSize = 11.sp,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            color = SuiteColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BootTargetRow(
    title: String,
    subtitle: String,
    badge: String,
    badgeReady: Boolean,
    selected: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit,
) {
    SuiteSelectableItem(selected = selected, onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(SuiteRadius.Control))
                    .background(if (selected) SuiteColors.Accent else SuiteColors.SurfaceInteractive),
                contentAlignment = Alignment.Center,
            ) {
                icon(if (selected) Color.White else SuiteColors.TextMuted)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
            ) {
                Text(
                    text = title,
                    color = SuiteColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (badgeReady) SuiteColors.SuccessBg else SuiteColors.SurfaceInteractive)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                if (badgeReady) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(SuiteColors.Success),
                    )
                } else {
                    DownloadArrowIcon(tint = SuiteColors.TextMuted, size = 11.dp)
                }
                Text(
                    text = badge,
                    color = if (badgeReady) SuiteColors.Success else SuiteColors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}
