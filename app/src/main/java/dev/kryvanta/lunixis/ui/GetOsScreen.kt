// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.lunixis.runtime.DistroCatalog
import dev.kryvanta.lunixis.session.ListeningPort

private enum class GetOsSegment {
    DISTROS,
    DESKTOP,
    APPS,
}

@Composable
fun GetOsScreen(
    settings: LunixisSettings,
    installState: InstallState,
    installedDistroIds: Set<String>,
    installedPackageIds: Set<String>,
    listeningPorts: List<ListeningPort>,
    toolTaskRunning: Boolean,
    toolTaskLog: String?,
    webHubUrl: String?,
    webHubPin: String?,
    onQuickSelectDistro: (String) -> Unit,
    onQuickSelectDesktopEnv: (DesktopEnvironment) -> Unit,
    onImportCustomRootfs: () -> Unit,
    onStartSshServer: (LunixisSettings) -> Unit,
    onStartCodeServer: (LunixisSettings) -> Unit,
    onInstallSoftwarePackage: (SoftwarePackage, LunixisSettings) -> Unit,
    onRefreshPorts: () -> Unit,
    onToggleWebHub: () -> Unit,
) {
    var activeSegment by remember { mutableStateOf(GetOsSegment.DISTROS) }
    var selectedKey by remember { mutableStateOf("") }
    var showLegacyDistros by remember(settings.selectedDistroId, installedDistroIds) {
        mutableStateOf(
            DistroCatalog.ALL.any { it.isLegacy && (it.id == settings.selectedDistroId || it.id in installedDistroIds) },
        )
    }
    val readyState = installState as? InstallState.Ready

    LaunchedEffect(activeSegment) {
        if (activeSegment == GetOsSegment.APPS) {
            onRefreshPorts()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.tab_get_os),
            color = SuiteColors.TextPrimary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
        )

        SuiteSegmentedBar(
            options = listOf(
                GetOsSegment.DISTROS to stringResource(R.string.seg_distros),
                GetOsSegment.DESKTOP to stringResource(R.string.seg_desktop),
                GetOsSegment.APPS to stringResource(R.string.seg_apps),
            ),
            selected = activeSegment,
            onSelected = { activeSegment = it },
        )

        when (activeSegment) {
            GetOsSegment.DISTROS -> {
                SuiteSectionLabel(stringResource(R.string.sec_distro_select))
                val distrosToShow = if (showLegacyDistros) DistroCatalog.ALL else DistroCatalog.PRIMARY
                SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (distro in distrosToShow) {
                            val installed = distro.id in installedDistroIds
                            val active = settings.selectedDistroId == distro.id
                            CatalogOptionRow(
                                title = distro.displayName,
                                subtitle = "${distro.version} - ${distro.arch}",
                                selected = active,
                                badgeText = if (installed) {
                                    stringResource(R.string.badge_ready)
                                } else {
                                    stringResource(R.string.status_not_installed)
                                },
                                badgeReady = installed,
                                titleFontSize = 14.sp,
                                titleFontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                onClick = { onQuickSelectDistro(distro.id) },
                            )
                        }
                        SuiteSecondaryButton(
                            text = stringResource(
                                if (showLegacyDistros) R.string.btn_hide_legacy_distros else R.string.btn_show_legacy_distros,
                            ),
                            onClick = { showLegacyDistros = !showLegacyDistros },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
                    SuiteSecondaryButton(
                        text = stringResource(R.string.btn_import_custom_rootfs),
                        onClick = onImportCustomRootfs,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            GetOsSegment.DESKTOP -> {
                SuiteSectionLabel(stringResource(R.string.sec_desktop_env))
                SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (de in DesktopEnvironment.entries) {
                            val active = settings.desktopEnvironment == de
                            val installed = readyState?.isDesktopReady(de) == true
                            CatalogOptionRow(
                                title = de.label,
                                subtitle = de.description,
                                selected = active,
                                badgeText = if (installed) {
                                    stringResource(R.string.badge_ready)
                                } else {
                                    "~120 MB"
                                },
                                badgeReady = installed,
                                titleFontSize = 15.sp,
                                titleFontWeight = FontWeight.SemiBold,
                                subtitleLineHeight = 16.sp,
                                onClick = { onQuickSelectDesktopEnv(de) },
                            )
                        }
                    }
                }
            }

            GetOsSegment.APPS -> AppsTabContent(
                toolTaskRunning = toolTaskRunning,
                toolTaskLog = toolTaskLog,
                installedPackageIds = installedPackageIds,
                listeningPorts = listeningPorts,
                webHubUrl = webHubUrl,
                webHubPin = webHubPin,
                selectedKey = selectedKey,
                onFocus = { selectedKey = it },
                onStartSshServer = { onStartSshServer(settings) },
                onStartCodeServer = { onStartCodeServer(settings) },
                onInstallSoftwarePackage = { pkg -> onInstallSoftwarePackage(pkg, settings) },
                onRefreshPorts = onRefreshPorts,
                onToggleWebHub = onToggleWebHub,
            )
        }
    }
}

@Composable
private fun CatalogOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    badgeText: String,
    badgeReady: Boolean,
    titleFontSize: TextUnit,
    titleFontWeight: FontWeight,
    subtitleLineHeight: TextUnit = TextUnit.Unspecified,
    onClick: () -> Unit,
) {
    SuiteSelectableItem(
        selected = selected,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
            ) {
                Text(
                    text = title,
                    color = SuiteColors.TextPrimary,
                    fontSize = titleFontSize,
                    fontWeight = titleFontWeight,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = subtitleLineHeight,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (badgeReady) SuiteColors.SuccessBg else SuiteColors.SurfaceInteractive)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = if (badgeReady) SuiteColors.Success else SuiteColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (selected) {
                    CheckIcon(tint = SuiteColors.AccentBright, size = 14.dp)
                }
            }
        }
    }
}

@Composable
private fun AppsTabContent(
    toolTaskRunning: Boolean,
    toolTaskLog: String?,
    installedPackageIds: Set<String>,
    listeningPorts: List<ListeningPort>,
    webHubUrl: String?,
    webHubPin: String?,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onStartSshServer: () -> Unit,
    onStartCodeServer: () -> Unit,
    onInstallSoftwarePackage: (SoftwarePackage) -> Unit,
    onRefreshPorts: () -> Unit,
    onToggleWebHub: () -> Unit,
) {
    val context = LocalContext.current

    SuiteSectionLabel(stringResource(R.string.sec_laptop_hub))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(if (webHubUrl != null) R.string.btn_stop_web_hub else R.string.btn_start_web_hub),
                subtitle = webHubUrl ?: stringResource(R.string.opt_web_hub_sub),
                selected = selectedKey == "web_hub",
                onSelect = {
                    onFocus("web_hub")
                    onToggleWebHub()
                },
                control = {
                    SuiteToggle(webHubUrl != null) {
                        onFocus("web_hub")
                        onToggleWebHub()
                    }
                },
            )
            if (webHubUrl != null) {
                val qr = remember(webHubUrl) { QrCode.encode(webHubUrl) }
                if (qr != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(152.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .padding(10.dp),
                        ) {
                            Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
                                val cell = size.width / qr.size
                                for (y in 0 until qr.size) {
                                    for (x in 0 until qr.size) {
                                        if (qr[x, y]) {
                                            drawRect(
                                                Color.Black,
                                                topLeft = Offset(x * cell, y * cell),
                                                size = Size(cell + 0.5f, cell + 0.5f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.hub_qr_hint),
                            color = SuiteColors.TextMuted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (!webHubPin.isNullOrBlank()) {
                    InfoLine(stringResource(R.string.label_pairing_pin), webHubPin)
                }
                SuiteSecondaryButton(
                    text = stringResource(R.string.btn_copy_hub_url, webHubUrl),
                    onClick = { copyToClipboard(context, webHubUrl) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SuiteSecondaryButton(
                    text = stringResource(R.string.btn_copy_adb_forward_hub),
                    onClick = {
                        val hubPort = webHubUrl.substringAfterLast(':').substringBefore('/').toIntOrNull() ?: 8768
                        copyToClipboard(context, "adb forward tcp:$hubPort tcp:$hubPort")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_dev_ports))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.btn_start_ssh),
                selected = selectedKey == "start_ssh",
                onSelect = {
                    onFocus("start_ssh")
                    onStartSshServer()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_start_code_server),
                selected = selectedKey == "code_server",
                onSelect = {
                    onFocus("code_server")
                    onStartCodeServer()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_open_code_server),
                selected = selectedKey == "open_code_server",
                onSelect = {
                    onFocus("open_code_server")
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8080")))
                    }
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_refresh_ports),
                selected = selectedKey == "refresh_ports",
                onSelect = {
                    onFocus("refresh_ports")
                    onRefreshPorts()
                },
                control = { RefreshIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            if (listeningPorts.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_active_ports),
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                for (item in listeningPorts) {
                    SuiteSettingRow(
                        title = "127.0.0.1:${item.port} (${item.protocol.uppercase()})",
                        subtitle = item.serviceLabel,
                        selected = selectedKey == "port_${item.port}",
                        onSelect = {
                            onFocus("port_${item.port}")
                            if (item.isHttpLike) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:${item.port}")),
                                    )
                                }
                            } else {
                                copyToClipboard(context, "127.0.0.1:${item.port}")
                            }
                        },
                        control = { ChevronRightIcon(tint = SuiteColors.Success, size = 14.dp) },
                    )
                }
            }
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_software_center))
    var storeQuery by remember { mutableStateOf("") }
    var storeCategory by remember { mutableStateOf(SoftwareCategory.ALL) }
    val filteredPackages = remember(storeQuery, storeCategory) {
        SoftwareCatalog.filter(storeQuery, storeCategory)
    }
    if (toolTaskLog != null) {
        SuiteCard(cornerRadius = SuiteRadius.Card, padding = 10.dp) {
            Text(
                text = toolTaskLog,
                color = SuiteColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SuiteRadius.Control))
                    .background(SuiteColors.SurfaceElevated)
                    .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Control))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (storeQuery.isEmpty()) {
                    Text(
                        text = stringResource(R.string.app_store_search_hint),
                        color = SuiteColors.TextMuted,
                        fontSize = 13.sp,
                    )
                }
                BasicTextField(
                    value = storeQuery,
                    onValueChange = { storeQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(color = SuiteColors.TextPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(SuiteColors.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (cat in SoftwareCategory.entries) {
                    val active = storeCategory == cat
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) SuiteColors.Accent else SuiteColors.SurfaceElevated)
                            .border(
                                1.dp,
                                if (active) SuiteColors.AccentBright else SuiteColors.Border,
                                RoundedCornerShape(999.dp),
                            )
                            .clickable { storeCategory = cat }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = cat.label,
                            color = if (active) SuiteColors.OnAccent else SuiteColors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
            if (filteredPackages.isEmpty()) {
                Text(
                    text = stringResource(R.string.app_store_empty),
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            } else {
                for (pkg in filteredPackages) {
                    val installed = pkg.id in installedPackageIds
                    SuiteSettingRow(
                        title = "${pkg.name}  [${pkg.category.label}]",
                        subtitle = "${pkg.description} (~${pkg.estimatedMb} MB)",
                        selected = selectedKey == "pkg_${pkg.id}",
                        onSelect = {
                            onFocus("pkg_${pkg.id}")
                            if (!toolTaskRunning) onInstallSoftwarePackage(pkg)
                        },
                        control = {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (installed) SuiteColors.SuccessBg else SuiteColors.AccentBg)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = stringResource(if (installed) R.string.badge_ready else R.string.app_store_install),
                                    color = if (installed) SuiteColors.Success else SuiteColors.AccentBright,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

