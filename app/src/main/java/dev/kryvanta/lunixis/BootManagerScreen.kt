// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.systemBarsPadding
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
import dev.kryvanta.koreon.display.X11State
import dev.kryvanta.koreon.input.PointerMode
import dev.kryvanta.koreon.runtime.DistroCatalog
import dev.kryvanta.koreon.session.shizuku.PrivilegeTier
import kotlinx.coroutines.delay

@Composable
fun BootManagerScreen(
    selectedTarget: BootTarget,
    installState: InstallState,
    settings: LunixisSettings,
    hardwareInfo: DeviceHardwareInfo,
    installedDistroIds: Set<String> = emptySet(),
    privilegeTier: PrivilegeTier = PrivilegeTier.NONE,
    freeStorageBytes: Long = 0L,
    x11State: X11State,
    desktopRunning: Boolean,
    lastMessage: String?,
    onSelectTarget: (BootTarget) -> Unit,
    onBootTarget: (BootTarget) -> Unit,
    onQuickSelectDistro: (String) -> Unit = {},
    onQuickSelectDesktopEnv: (DesktopEnvironment) -> Unit = {},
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
    val activeDe = settings.desktopEnvironment
    val deReady = readyState?.isDesktopReady(activeDe) == true
    val rootfsReady = readyState != null

    val selectedReady = when (selectedTarget) {
        BootTarget.DESKTOP_XFCE -> deReady
        BootTarget.TERMINAL -> rootfsReady
    }

    UefiBackdrop {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .systemBarsPadding(),
        ) {
            UefiTopBar(
                title = stringResource(R.string.app_name),
                badge = "v${BuildConfig.VERSION_NAME}",
                trailingAction = {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(UefiColors.SurfaceElevated)
                            .clickable {
                                autoBootCancelled = true
                                onOpenSetup()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        SettingsGearIcon(tint = UefiColors.TextPrimary, size = 18.dp)
                    }
                },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!lastMessage.isNullOrBlank()) {
                    Surface(
                        color = UefiColors.SurfaceSelected,
                        border = BorderStroke(1.dp, UefiColors.Accent),
                        shape = RoundedCornerShape(DeskRadius.Control),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onDismissMessage() },
                    ) {
                        Text(
                            text = lastMessage,
                            color = UefiColors.TextPrimary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }

                if (desktopRunning || x11State is X11State.Running) {
                    UefiCard(cornerRadius = DeskRadius.Card, padding = 16.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(UefiColors.Success),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = stringResource(R.string.session_running),
                                        color = UefiColors.Success,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                    )
                                    Text(
                                        text = "Xlorie :0",
                                        color = UefiColors.TextMuted,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                UefiSecondaryButton(
                                    text = stringResource(R.string.bar_stop),
                                    danger = true,
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    onClick = onStopSession,
                                )
                                UefiPrimaryButton(
                                    text = stringResource(R.string.btn_open_desktop_view),
                                    trailingPlayIcon = true,
                                    onClick = onReturnDesktop,
                                )
                            }
                        }
                    }
                }

                UefiSectionLabel("${stringResource(R.string.select_os_header)} - ${DistroCatalog.byId(settings.selectedDistroId).displayName}")

                UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val privLabel = privilegeTier.displayLabel(includeUid = true)
                        val freeLabel = if (freeStorageBytes > 0L) DeviceProbe.formatBytes(freeStorageBytes) else "-"
                        Text(
                            text = "$privLabel | Free Storage $freeLabel | RAM ${DeviceProbe.formatBytes(hardwareInfo.totalRamBytes)}",
                            color = UefiColors.TextMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (distro in DistroCatalog.ALL) {
                                val selected = settings.selectedDistroId == distro.id
                                val isReadyDistro = distro.id in installedDistroIds
                                val label = "${distro.displayName.substringBefore(" LTS").substringBefore(" (")} ${if (isReadyDistro) "*" else ""}".trim()
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(DeskRadius.Small))
                                        .background(if (selected) UefiColors.Accent else UefiColors.SurfaceInteractive)
                                        .clickable {
                                            autoBootCancelled = true
                                            onQuickSelectDistro(distro.id)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) Color.White else UefiColors.TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (de in DesktopEnvironment.entries) {
                                val selected = settings.desktopEnvironment == de
                                val installed = readyState?.isDesktopReady(de) == true
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(DeskRadius.Small))
                                        .background(if (selected) UefiColors.SurfaceSelected else UefiColors.SurfaceInteractive)
                                        .border(
                                            1.dp,
                                            if (selected) UefiColors.Accent else UefiColors.Border,
                                            RoundedCornerShape(DeskRadius.Small),
                                        )
                                        .clickable {
                                            autoBootCancelled = true
                                            onQuickSelectDesktopEnv(de)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = if (installed) "${de.label} *" else de.label,
                                        color = if (selected) UefiColors.Accent else UefiColors.TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }

                UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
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
                                if (selectedTarget == BootTarget.DESKTOP_XFCE) {
                                    onBootTarget(BootTarget.DESKTOP_XFCE)
                                } else {
                                    onSelectTarget(BootTarget.DESKTOP_XFCE)
                                }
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
                                if (selectedTarget == BootTarget.TERMINAL) {
                                    onBootTarget(BootTarget.TERMINAL)
                                } else {
                                    onSelectTarget(BootTarget.TERMINAL)
                                }
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DeskRadius.Section))
                        .background(UefiColors.Surface)
                        .border(1.dp, UefiColors.Border, RoundedCornerShape(DeskRadius.Section))
                        .clickable {
                            autoBootCancelled = true
                            onOpenSetup()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ptrLabel = if (settings.pointerMode == PointerMode.TOUCHPAD) {
                        stringResource(R.string.bar_touchpad)
                    } else {
                        stringResource(R.string.bar_direct_touch)
                    }
                    Text(
                        text = "${hardwareInfo.cpuCores} nhân - ${DeviceProbe.formatBytes(hardwareInfo.totalRamBytes)} - ${settings.displayScale}% - $ptrLabel",
                        color = UefiColors.TextMuted,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                    )
                    Text(
                        text = stringResource(R.string.btn_uefi_setup),
                        color = UefiColors.Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (settings.autoBootSeconds > 0 && !autoBootCancelled) {
                    Surface(
                        color = Color(0x22FF9F0A),
                        border = BorderStroke(1.dp, UefiColors.Warn.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(DeskRadius.Control),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { autoBootCancelled = true },
                    ) {
                        Text(
                            text = stringResource(R.string.autoboot_countdown, autoBootRemaining),
                            color = UefiColors.Warn,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.padding(horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = when (selectedTarget) {
                            BootTarget.DESKTOP_XFCE -> stringResource(R.string.desc_xfce)
                            BootTarget.TERMINAL -> stringResource(R.string.desc_terminal)
                        },
                        color = UefiColors.TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    Text(
                        text = stringResource(R.string.security_notice),
                        color = UefiColors.TextSubtle,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            UefiFooterBar {
                UefiPrimaryButton(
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
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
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
    UefiSelectableItem(selected = selected, onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) UefiColors.Accent else UefiColors.SurfaceInteractive),
                contentAlignment = Alignment.Center,
            ) {
                icon(if (selected) Color.White else UefiColors.TextMuted)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
            ) {
                Text(
                    text = title,
                    color = UefiColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = UefiColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (badgeReady) UefiColors.SuccessBg else UefiColors.SurfaceInteractive)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                if (badgeReady) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(UefiColors.Success),
                    )
                } else {
                    DownloadArrowIcon(tint = UefiColors.TextMuted, size = 11.dp)
                }
                Text(
                    text = badge,
                    color = if (badgeReady) UefiColors.Success else UefiColors.TextMuted,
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
