// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.lunixis.gpu.GpuDriverMode
import dev.kryvanta.lunixis.gpu.GpuProbe
import dev.kryvanta.lunixis.input.PointerMode
import dev.kryvanta.lunixis.runtime.DistroCatalog
import dev.kryvanta.lunixis.session.ListeningPort
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessHelper
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessStatus
import dev.kryvanta.lunixis.session.shizuku.PrivilegeTier
import dev.kryvanta.lunixis.session.shizuku.ShizukuState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class SetupTab {
    MAIN,
    ADVANCED,
    BOOT,
    STORAGE,
    TOOLS,
    APPS,
    SAVE_EXIT,
}

@Composable
fun UefiSetupScreen(
    initialSettings: LunixisSettings,
    installState: InstallState,
    hardwareInfo: DeviceHardwareInfo,
    storageStats: StorageStats,
    storageScanning: Boolean,
    mesaInstalled: Boolean = false,
    shizukuState: ShizukuState = ShizukuState.NotRunning,
    privilegeTier: PrivilegeTier = PrivilegeTier.NONE,
    phantomStatus: PhantomProcessStatus? = null,
    gpuDiagRunning: Boolean = false,
    gpuDiagOutput: String? = null,
    toolTaskRunning: Boolean = false,
    toolTaskLog: String? = null,
    headlessRunning: Boolean = false,
    installedDistroIds: Set<String> = emptySet(),
    installedPackageIds: Set<String> = emptySet(),
    latestBackupPath: String? = null,
    backupsList: List<RootfsBackupInfo> = emptyList(),
    listeningPorts: List<ListeningPort> = emptyList(),
    homeFiles: List<LinuxFileEntry> = emptyList(),
    homeRelDir: String = "",
    webHubUrl: String? = null,
    webHubPin: String? = null,
    onSaveAndExit: (LunixisSettings) -> Unit,
    onSaveAndBoot: (LunixisSettings, BootTarget) -> Unit,
    onDiscard: () -> Unit,
    onCleanCaches: () -> Unit,
    onDeleteRootfs: () -> Unit,
    onRefreshStorage: () -> Unit,
    onBackupRootfs: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    onRestoreBackupFile: (RootfsBackupInfo) -> Unit = {},
    onDeleteBackupFile: (RootfsBackupInfo) -> Unit = {},
    onImportCustomRootfs: () -> Unit = {},
    onVerifyRootfsIntegrity: (DesktopEnvironment) -> Unit = {},
    onRefreshHomeFiles: () -> Unit = {},
    onOpenHomeDir: (String) -> Unit = {},
    onNavigateHomeUp: () -> Unit = {},
    onImportFileToHome: () -> Unit = {},
    onExportHomeFile: (LinuxFileEntry) -> Unit = {},
    onDeleteHomeFile: (LinuxFileEntry) -> Unit = {},
    onRefreshShizuku: () -> Unit = {},
    onRequestShizukuPermission: () -> Unit = {},
    onDisablePhantomKiller: () -> Unit = {},
    onInstallGpuTools: (LunixisSettings) -> Unit = {},
    onRunGpuDiagnostics: (LunixisSettings) -> Unit = {},
    onInstallAudioTools: (LunixisSettings) -> Unit = {},
    onInstallVietnameseFonts: (LunixisSettings) -> Unit = {},
    onStartSshServer: (LunixisSettings) -> Unit = {},
    onToggleHeadless: (LunixisSettings) -> Unit = {},
    onStartCodeServer: (LunixisSettings) -> Unit = {},
    onInstallSoftwarePackage: (SoftwarePackage, LunixisSettings) -> Unit = { _, _ -> },
    onRefreshPorts: () -> Unit = {},
    onToggleWebHub: () -> Unit = {},
    onBuildDiagnosticReport: () -> String = { "" },
    onBuildSessionLogs: () -> String = { "" },
    onRequestStoragePermission: () -> Unit = {},
) {
    var draft by remember(initialSettings) { mutableStateOf(initialSettings) }
    var activeTab by remember { mutableStateOf(SetupTab.MAIN) }
    var selectedKey by remember { mutableStateOf("recommended") }
    var showConfirmDelete by remember { mutableStateOf(false) }
    var pendingDeleteFile by remember { mutableStateOf<LinuxFileEntry?>(null) }
    var pendingRestoreBackup by remember { mutableStateOf<RootfsBackupInfo?>(null) }
    var pendingDeleteBackup by remember { mutableStateOf<RootfsBackupInfo?>(null) }
    var sessionLogsDialogText by remember { mutableStateOf<String?>(null) }
    val rootContext = LocalContext.current

    LaunchedEffect(activeTab) {
        if (activeTab == SetupTab.STORAGE) {
            if (!storageStats.isCalculated && !storageScanning) {
                onRefreshStorage()
            }
            onRefreshHomeFiles()
        } else if (activeTab == SetupTab.APPS) {
            onRefreshPorts()
        }
    }

    val dateStr = remember {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date())
    }

    UefiBackdrop {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .systemBarsPadding(),
        ) {
            UefiTopBar(
                title = stringResource(R.string.btn_uefi_setup),
                rightText = dateStr,
            )

            SetupTabRow(
                activeTab = activeTab,
                onSelect = { activeTab = it },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    SetupTab.MAIN -> MainTabContent(
                        draft = draft,
                        hardwareInfo = hardwareInfo,
                        installedDistroIds = installedDistroIds,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onUpdate = { draft = it },
                        onApplyRecommended = {
                            selectedKey = "recommended"
                            draft = LunixisSettings.recommended().copy(lastBootTarget = draft.lastBootTarget)
                        },
                    )
                    SetupTab.ADVANCED -> AdvancedTabContent(
                        draft = draft,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onUpdate = { draft = it },
                    )
                    SetupTab.BOOT -> BootTabContent(
                        draft = draft,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onUpdate = { draft = it },
                    )
                    SetupTab.STORAGE -> StorageTabContent(
                        activeDistroName = DistroCatalog.byId(initialSettings.selectedDistroId).displayName,
                        activeDesktopEnv = draft.desktopEnvironment,
                        installState = installState,
                        storageStats = storageStats,
                        storageScanning = storageScanning,
                        latestBackupPath = latestBackupPath,
                        backupsList = backupsList,
                        toolTaskRunning = toolTaskRunning,
                        homeFiles = homeFiles,
                        homeRelDir = homeRelDir,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onRefresh = {
                            selectedKey = "storage_refresh"
                            onRefreshStorage()
                            onRefreshHomeFiles()
                        },
                        onVerifyIntegrity = {
                            selectedKey = "storage_verify"
                            onVerifyRootfsIntegrity(draft.desktopEnvironment)
                        },
                        onCleanCaches = {
                            selectedKey = "storage_clean"
                            onCleanCaches()
                        },
                        onBackupRootfs = {
                            selectedKey = "storage_backup"
                            onBackupRootfs()
                        },
                        onRestoreBackup = {
                            selectedKey = "storage_restore"
                            onRestoreBackup()
                        },
                        onRestoreBackupFile = { pendingRestoreBackup = it },
                        onDeleteBackupFile = { pendingDeleteBackup = it },
                        onImportCustomRootfs = {
                            selectedKey = "storage_import"
                            onImportCustomRootfs()
                        },
                        onImportFileToHome = onImportFileToHome,
                        onOpenHomeDir = onOpenHomeDir,
                        onNavigateHomeUp = onNavigateHomeUp,
                        onExportHomeFile = onExportHomeFile,
                        onDeleteHomeFile = { entry -> pendingDeleteFile = entry },
                        onRequestDelete = {
                            selectedKey = "storage_delete"
                            showConfirmDelete = true
                        },
                    )
                    SetupTab.TOOLS -> ToolsTabContent(
                        draft = draft,
                        hardwareInfo = hardwareInfo,
                        mesaInstalled = mesaInstalled,
                        shizukuState = shizukuState,
                        privilegeTier = privilegeTier,
                        phantomStatus = phantomStatus,
                        gpuDiagRunning = gpuDiagRunning,
                        gpuDiagOutput = gpuDiagOutput,
                        toolTaskRunning = toolTaskRunning,
                        toolTaskLog = toolTaskLog,
                        headlessRunning = headlessRunning,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onUpdate = { draft = it },
                        onRefreshShizuku = onRefreshShizuku,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        onDisablePhantomKiller = onDisablePhantomKiller,
                        onInstallGpuTools = { onInstallGpuTools(draft) },
                        onRunGpuDiagnostics = { onRunGpuDiagnostics(draft) },
                        onInstallAudioTools = { onInstallAudioTools(draft) },
                        onInstallVietnameseFonts = { onInstallVietnameseFonts(draft) },
                        onToggleHeadless = { onToggleHeadless(draft) },
                        onBuildDiagnosticReport = onBuildDiagnosticReport,
                        onShowSessionLogs = { sessionLogsDialogText = onBuildSessionLogs().ifBlank { "(No logs captured yet)" } },
                        onRequestStoragePermission = onRequestStoragePermission,
                    )
                    SetupTab.APPS -> AppsTabContent(
                        toolTaskRunning = toolTaskRunning,
                        toolTaskLog = toolTaskLog,
                        installedPackageIds = installedPackageIds,
                        listeningPorts = listeningPorts,
                        webHubUrl = webHubUrl,
                        webHubPin = webHubPin,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onStartSshServer = { onStartSshServer(draft) },
                        onStartCodeServer = { onStartCodeServer(draft) },
                        onInstallSoftwarePackage = { pkg -> onInstallSoftwarePackage(pkg, draft) },
                        onRefreshPorts = onRefreshPorts,
                        onToggleWebHub = onToggleWebHub,
                    )
                    SetupTab.SAVE_EXIT -> SaveExitTabContent(
                        desktopEnv = draft.desktopEnvironment,
                        selectedKey = selectedKey,
                        onFocus = { selectedKey = it },
                        onSaveAndExit = { onSaveAndExit(draft) },
                        onDiscard = onDiscard,
                        onLoadRecommended = {
                            selectedKey = "recommended"
                            draft = LunixisSettings.recommended().copy(lastBootTarget = draft.lastBootTarget)
                        },
                        onBootOverride = { target ->
                            onSaveAndBoot(draft.copy(lastBootTarget = target), target)
                        },
                    )
                }
            }

            UefiFooterBar {
                UefiSecondaryButton(
                    text = stringResource(R.string.btn_discard),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = onDiscard,
                )
                UefiSecondaryButton(
                    text = stringResource(R.string.btn_save_exit),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = { onSaveAndExit(draft) },
                )
                UefiPrimaryButton(
                    text = stringResource(R.string.btn_save_boot),
                    trailingPlayIcon = true,
                    onClick = {
                        val target = draft.effectiveBootTarget()
                        onSaveAndBoot(draft, target)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showConfirmDelete) {
        AlertDialog(
            containerColor = UefiColors.SurfaceElevated,
            titleContentColor = UefiColors.TextPrimary,
            textContentColor = UefiColors.TextMuted,
            onDismissRequest = { showConfirmDelete = false },
            title = { Text(stringResource(R.string.confirm_reinstall_title), fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.confirm_reinstall_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmDelete = false
                        onDeleteRootfs()
                    },
                ) {
                    Text(stringResource(R.string.btn_confirm), color = UefiColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDelete = false }) {
                    Text(stringResource(R.string.btn_cancel), color = UefiColors.TextPrimary)
                }
            },
        )
    }

    val deleteEntry = pendingDeleteFile
    if (deleteEntry != null) {
        AlertDialog(
            containerColor = UefiColors.SurfaceElevated,
            titleContentColor = UefiColors.TextPrimary,
            textContentColor = UefiColors.TextMuted,
            onDismissRequest = { pendingDeleteFile = null },
            title = { Text(stringResource(R.string.confirm_delete_file_title), fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.confirm_delete_file_msg, deleteEntry.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteFile = null
                        onDeleteHomeFile(deleteEntry)
                    },
                ) {
                    Text(stringResource(R.string.btn_confirm), color = UefiColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFile = null }) {
                    Text(stringResource(R.string.btn_cancel), color = UefiColors.TextPrimary)
                }
            },
        )
    }

    val restoreBk = pendingRestoreBackup
    if (restoreBk != null) {
        AlertDialog(
            containerColor = UefiColors.SurfaceElevated,
            titleContentColor = UefiColors.TextPrimary,
            textContentColor = UefiColors.TextMuted,
            onDismissRequest = { pendingRestoreBackup = null },
            title = { Text(stringResource(R.string.btn_restore_rootfs), fontWeight = FontWeight.SemiBold) },
            text = { Text(restoreBk.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRestoreBackup = null
                        onRestoreBackupFile(restoreBk)
                    },
                ) {
                    Text(stringResource(R.string.btn_confirm), color = UefiColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreBackup = null }) {
                    Text(stringResource(R.string.btn_cancel), color = UefiColors.TextPrimary)
                }
            },
        )
    }

    val deleteBk = pendingDeleteBackup
    if (deleteBk != null) {
        AlertDialog(
            containerColor = UefiColors.SurfaceElevated,
            titleContentColor = UefiColors.TextPrimary,
            textContentColor = UefiColors.TextMuted,
            onDismissRequest = { pendingDeleteBackup = null },
            title = { Text(stringResource(R.string.confirm_delete_file_title), fontWeight = FontWeight.SemiBold) },
            text = { Text(deleteBk.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteBackup = null
                        onDeleteBackupFile(deleteBk)
                    },
                ) {
                    Text(stringResource(R.string.btn_confirm), color = UefiColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBackup = null }) {
                    Text(stringResource(R.string.btn_cancel), color = UefiColors.TextPrimary)
                }
            },
        )
    }

    val logsText = sessionLogsDialogText
    if (logsText != null) {
        AlertDialog(
            containerColor = UefiColors.SurfaceElevated,
            titleContentColor = UefiColors.TextPrimary,
            textContentColor = UefiColors.TextMuted,
            onDismissRequest = { sessionLogsDialogText = null },
            title = { Text(stringResource(R.string.btn_view_session_logs), fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = logsText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        copyToClipboard(rootContext, logsText)
                        sessionLogsDialogText = null
                    },
                ) {
                    Text(stringResource(R.string.btn_copy_output), color = UefiColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionLogsDialogText = null }) {
                    Text(stringResource(R.string.btn_cancel), color = UefiColors.TextPrimary)
                }
            },
        )
    }
}

@Composable
private fun SetupTabRow(
    activeTab: SetupTab,
    onSelect: (SetupTab) -> Unit,
) {
    val tabs = listOf(
        SetupTab.MAIN to stringResource(R.string.tab_main),
        SetupTab.ADVANCED to stringResource(R.string.tab_advanced),
        SetupTab.BOOT to stringResource(R.string.tab_boot),
        SetupTab.STORAGE to stringResource(R.string.tab_storage),
        SetupTab.TOOLS to stringResource(R.string.tab_tools),
        SetupTab.APPS to stringResource(R.string.tab_apps),
        SetupTab.SAVE_EXIT to stringResource(R.string.tab_save_exit),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((tab, label) in tabs) {
            val active = tab == activeTab
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(DeskRadius.Control))
                    .background(if (active) UefiColors.Accent else UefiColors.SurfaceElevated)
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) Color.White else UefiColors.TextMuted,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MainTabContent(
    draft: LunixisSettings,
    hardwareInfo: DeviceHardwareInfo,
    installedDistroIds: Set<String>,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onUpdate: (LunixisSettings) -> Unit,
    onApplyRecommended: () -> Unit,
) {
    UefiSectionLabel(stringResource(R.string.sec_quick_setup))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.opt_recommended),
                subtitle = "100% scale - Touchpad - PRoot tiêu chuẩn",
                selected = selectedKey == "recommended",
                onSelect = onApplyRecommended,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_display_scale),
                subtitle = stringResource(R.string.opt_display_scale_sub),
                selected = selectedKey == "scale",
                onSelect = { onFocus("scale") },
                control = {
                    UefiStepper(
                        valueText = "${draft.displayScale}%",
                        canDecrement = draft.displayScale > 75,
                        canIncrement = draft.displayScale < 200,
                        onDecrement = {
                            onFocus("scale")
                            onUpdate(draft.copy(displayScale = (draft.displayScale - 25).coerceAtLeast(75)))
                        },
                        onIncrement = {
                            onFocus("scale")
                            onUpdate(draft.copy(displayScale = (draft.displayScale + 25).coerceAtMost(200)))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_resolution),
                subtitle = stringResource(R.string.help_resolution),
                selected = selectedKey == "resolution",
                onSelect = { onFocus("resolution") },
                control = {
                    UefiSegmentedControl(
                        options = listOf(
                            ResolutionMode.SCALED to "Auto",
                            ResolutionMode.EXACT_720P to "720p",
                            ResolutionMode.EXACT_1080P to "1080p",
                        ),
                        selected = draft.resolutionMode,
                        onSelected = {
                            onFocus("resolution")
                            onUpdate(draft.copy(resolutionMode = it))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_pointer_mode),
                selected = selectedKey == "pointer",
                onSelect = { onFocus("pointer") },
                control = {
                    UefiSegmentedControl(
                        options = listOf(
                            PointerMode.TOUCHPAD to stringResource(R.string.bar_touchpad),
                            PointerMode.DIRECT_TOUCH to stringResource(R.string.bar_direct_touch),
                        ),
                        selected = draft.pointerMode,
                        onSelected = {
                            onFocus("pointer")
                            onUpdate(draft.copy(pointerMode = it))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_perf_profile),
                selected = selectedKey == "perf_profile",
                onSelect = { onFocus("perf_profile") },
                control = {
                    UefiSegmentedControl(
                        options = listOf(
                            PerformanceProfile.POWER_SAVER to stringResource(R.string.perf_power_saver),
                            PerformanceProfile.BALANCED to stringResource(R.string.perf_balanced),
                            PerformanceProfile.MAX_PERFORMANCE to stringResource(R.string.perf_max),
                        ),
                        selected = draft.performanceProfile,
                        onSelected = {
                            onFocus("perf_profile")
                            onUpdate(draft.copy(performanceProfile = it))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_stats_hud),
                selected = selectedKey == "stats_hud",
                onSelect = { onFocus("stats_hud") },
                control = {
                    UefiToggle(draft.showStatsOverlay) {
                        onFocus("stats_hud")
                        onUpdate(draft.copy(showStatsOverlay = it))
                    }
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_external_display),
                selected = selectedKey == "external_display",
                onSelect = { onFocus("external_display") },
                control = {
                    UefiToggle(draft.externalDisplayEnabled) {
                        onFocus("external_display")
                        onUpdate(draft.copy(externalDisplayEnabled = it))
                    }
                },
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_distro_select))
    var showLegacyDistros by remember(draft.selectedDistroId, installedDistroIds) {
        mutableStateOf(
            DistroCatalog.ALL.any { it.isLegacy && (it.id == draft.selectedDistroId || it.id in installedDistroIds) },
        )
    }
    val distrosToShow = if (showLegacyDistros) DistroCatalog.ALL else DistroCatalog.PRIMARY
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (distro in distrosToShow) {
                val installed = distro.id in installedDistroIds
                UefiSelectableItem(
                    selected = draft.selectedDistroId == distro.id,
                    onClick = {
                        onFocus("distro_${distro.id}")
                        onUpdate(draft.copy(selectedDistroId = distro.id))
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = distro.displayName,
                                color = UefiColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (draft.selectedDistroId == distro.id) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text(
                                text = "${distro.version} - ${if (installed) stringResource(R.string.badge_ready) else stringResource(R.string.status_not_installed)}",
                                color = if (installed) UefiColors.Success else UefiColors.TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                        if (draft.selectedDistroId == distro.id) {
                            CheckIcon(tint = UefiColors.Accent, size = 14.dp)
                        }
                    }
                }
            }
            UefiSecondaryButton(
                text = stringResource(if (showLegacyDistros) R.string.btn_hide_legacy_distros else R.string.btn_show_legacy_distros),
                onClick = { showLegacyDistros = !showLegacyDistros },
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_this_device))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 16.dp) {
        InfoLine("Model", "${hardwareInfo.manufacturer} ${hardwareInfo.model}".trim())
        UefiDivider()
        InfoLine("CPU", "${hardwareInfo.cpuCores} cores (${hardwareInfo.primaryAbi})")
        UefiDivider()
        InfoLine(
            "Memory",
            "${DeviceProbe.formatBytes(hardwareInfo.totalRamBytes)} (free ${DeviceProbe.formatBytes(hardwareInfo.availRamBytes)})",
        )
        UefiDivider()
        InfoLine("Android", "${hardwareInfo.androidVersion} (API ${hardwareInfo.sdkInt})")
        UefiDivider()
        InfoLine("Kernel", hardwareInfo.kernelVersion.ifBlank { "Linux ARM64" })
        UefiDivider()
        InfoLine("GPU", hardwareInfo.gpuInfo.deviceLabel)
    }
}

@Composable
private fun AdvancedTabContent(
    draft: LunixisSettings,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onUpdate: (LunixisSettings) -> Unit,
) {
    UefiSectionLabel(stringResource(R.string.sec_display_input))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.opt_sensitivity),
                subtitle = stringResource(R.string.help_sensitivity),
                selected = selectedKey == "sensitivity",
                onSelect = { onFocus("sensitivity") },
                control = {
                    UefiStepper(
                        valueText = String.format(Locale.US, "%.1fx", draft.touchpadSensitivity),
                        canDecrement = draft.touchpadSensitivity > 0.65f,
                        canIncrement = draft.touchpadSensitivity < 2.95f,
                        onDecrement = {
                            onFocus("sensitivity")
                            val next = ((draft.touchpadSensitivity - 0.2f) * 10f).roundToInt() / 10f
                            onUpdate(draft.copy(touchpadSensitivity = next.coerceAtLeast(0.6f)))
                        },
                        onIncrement = {
                            onFocus("sensitivity")
                            val next = ((draft.touchpadSensitivity + 0.2f) * 10f).roundToInt() / 10f
                            onUpdate(draft.copy(touchpadSensitivity = next.coerceAtMost(3.0f)))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_filtering),
                selected = selectedKey == "filtering",
                onSelect = { onFocus("filtering") },
                control = {
                    UefiSegmentedControl(
                        options = listOf(false to "Linear", true to "Nearest"),
                        selected = draft.nearestFiltering,
                        onSelected = {
                            onFocus("filtering")
                            onUpdate(draft.copy(nearestFiltering = it))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_stretch),
                selected = selectedKey == "stretch",
                onSelect = { onFocus("stretch") },
                control = {
                    UefiToggle(draft.displayStretch) {
                        onFocus("stretch")
                        onUpdate(draft.copy(displayStretch = it))
                    }
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_adjust_res),
                selected = selectedKey == "adjust_res",
                onSelect = { onFocus("adjust_res") },
                control = {
                    UefiToggle(draft.adjustResolution) {
                        onFocus("adjust_res")
                        onUpdate(draft.copy(adjustResolution = it))
                    }
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_clipboard),
                selected = selectedKey == "clipboard",
                onSelect = { onFocus("clipboard") },
                control = {
                    UefiToggle(draft.clipboardSync) {
                        onFocus("clipboard")
                        onUpdate(draft.copy(clipboardSync = it))
                    }
                },
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_proot_runtime))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.opt_execution_backend),
                subtitle = stringResource(R.string.opt_execution_backend_sub),
                selected = selectedKey == "exec_backend",
                onSelect = { onFocus("exec_backend") },
                control = {
                    UefiSegmentedControl(
                        options = listOf(
                            ExecutionBackend.PROOT to "PRoot",
                            ExecutionBackend.CHROOT_ROOT to "Chroot",
                        ),
                        selected = draft.executionBackend,
                        onSelected = {
                            onFocus("exec_backend")
                            onUpdate(draft.copy(executionBackend = it))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = "PROOT_NO_SECCOMP",
                subtitle = stringResource(R.string.opt_no_seccomp_sub),
                selected = selectedKey == "seccomp",
                onSelect = { onFocus("seccomp") },
                control = {
                    UefiToggle(draft.prootNoSeccomp) {
                        onFocus("seccomp")
                        onUpdate(draft.copy(prootNoSeccomp = it))
                    }
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_safe_mode),
                subtitle = stringResource(R.string.opt_safe_mode_sub),
                selected = selectedKey == "safe_mode",
                onSelect = { onFocus("safe_mode") },
                control = {
                    UefiToggle(draft.safeMode) {
                        onFocus("safe_mode")
                        onUpdate(draft.copy(safeMode = it))
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DeskRadius.Control))
                    .background(UefiColors.SurfaceElevated)
                    .padding(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.opt_extra_env),
                    color = UefiColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = draft.extraEnvVars,
                    onValueChange = {
                        onFocus("extra_env")
                        onUpdate(draft.copy(extraEnvVars = it))
                    },
                    placeholder = { Text("LANG=vi_VN.UTF-8", color = UefiColors.TextSubtle, fontSize = 12.sp) },
                    colors = uefiTextFieldColors(),
                    shape = RoundedCornerShape(DeskRadius.Small),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.opt_extra_proot),
                    color = UefiColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = draft.extraProotArgs,
                    onValueChange = {
                        onFocus("extra_proot")
                        onUpdate(draft.copy(extraProotArgs = it))
                    },
                    placeholder = { Text("-v 1", color = UefiColors.TextSubtle, fontSize = 12.sp) },
                    colors = uefiTextFieldColors(),
                    shape = RoundedCornerShape(DeskRadius.Small),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.opt_autostart_script),
                    color = UefiColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = draft.autostartScript,
                    onValueChange = {
                        onFocus("autostart_script")
                        onUpdate(draft.copy(autostartScript = it))
                    },
                    placeholder = { Text("# /usr/sbin/sshd -p 2222", color = UefiColors.TextSubtle, fontSize = 12.sp) },
                    colors = uefiTextFieldColors(),
                    shape = RoundedCornerShape(DeskRadius.Small),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun BootTabContent(
    draft: LunixisSettings,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onUpdate: (LunixisSettings) -> Unit,
) {
    UefiSectionLabel(stringResource(R.string.sec_startup))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        UefiSettingRow(
            title = stringResource(R.string.opt_autoboot),
            subtitle = stringResource(R.string.opt_autoboot_sub),
            selected = selectedKey == "autoboot",
            onSelect = { onFocus("autoboot") },
            control = {
                UefiSegmentedControl(
                    options = listOf(0 to "Off", 3 to "3 s", 5 to "5 s"),
                    selected = draft.autoBootSeconds,
                    onSelected = {
                        onFocus("autoboot")
                        onUpdate(draft.copy(autoBootSeconds = it))
                    },
                )
            },
        )
    }

    UefiSectionLabel(stringResource(R.string.opt_default_system))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        val policies = listOf(
            DefaultBootPolicy.LAST_USED to stringResource(R.string.policy_last_used),
            DefaultBootPolicy.DESKTOP_XFCE to stringResource(R.string.target_xfce_title),
            DefaultBootPolicy.TERMINAL to stringResource(R.string.target_terminal_title),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((policy, label) in policies) {
                UefiSelectableItem(
                    selected = draft.defaultBootPolicy == policy,
                    onClick = {
                        onFocus("default_system")
                        onUpdate(draft.copy(defaultBootPolicy = policy))
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            color = UefiColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (draft.defaultBootPolicy == policy) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (draft.defaultBootPolicy == policy) {
                            CheckIcon(tint = UefiColors.Accent, size = 14.dp)
                        }
                    }
                }
            }
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_desktop_env))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        UefiSegmentedControl(
            options = DesktopEnvironment.entries.map { it to it.label },
            selected = draft.desktopEnvironment,
            onSelected = {
                onFocus("desktop_env")
                onUpdate(draft.copy(desktopEnvironment = it))
            },
        )
    }
}

@Composable
private fun StorageTabContent(
    activeDistroName: String,
    activeDesktopEnv: DesktopEnvironment,
    installState: InstallState,
    storageStats: StorageStats,
    storageScanning: Boolean,
    latestBackupPath: String?,
    backupsList: List<RootfsBackupInfo>,
    toolTaskRunning: Boolean,
    homeFiles: List<LinuxFileEntry>,
    homeRelDir: String,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onRefresh: () -> Unit,
    onVerifyIntegrity: () -> Unit,
    onCleanCaches: () -> Unit,
    onBackupRootfs: () -> Unit,
    onRestoreBackup: () -> Unit,
    onRestoreBackupFile: (RootfsBackupInfo) -> Unit,
    onDeleteBackupFile: (RootfsBackupInfo) -> Unit,
    onImportCustomRootfs: () -> Unit,
    onImportFileToHome: () -> Unit,
    onOpenHomeDir: (String) -> Unit,
    onNavigateHomeUp: () -> Unit,
    onExportHomeFile: (LinuxFileEntry) -> Unit,
    onDeleteHomeFile: (LinuxFileEntry) -> Unit,
    onRequestDelete: () -> Unit,
) {
    val isPending = !storageStats.isCalculated || storageScanning
    val appUsedLabel = if (isPending) "Đang quét..." else DeviceProbe.formatBytes(storageStats.appUsedBytes)
    val rootfsUsedLabel = if (isPending) "..." else DeviceProbe.formatBytes(storageStats.rootfsUsedBytes)
    val cacheLabel = if (isPending) "..." else DeviceProbe.formatBytes(storageStats.aptCacheBytes)

    UefiSectionLabel(stringResource(R.string.sec_storage))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 16.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Lunixis $appUsedLabel",
                color = UefiColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${DeviceProbe.formatBytes(storageStats.freeBytes)} free / ${DeviceProbe.formatBytes(storageStats.totalBytes)}",
                color = UefiColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                fontSize = 12.sp,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        val usedRatio = if (storageStats.totalBytes > 0L) {
            ((storageStats.totalBytes - storageStats.freeBytes).toFloat() / storageStats.totalBytes.toFloat())
                .coerceIn(0f, 1f)
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { usedRatio },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = UefiColors.Accent,
            trackColor = UefiColors.SurfaceInteractive,
        )
        Spacer(modifier = Modifier.height(12.dp))
        InfoLine(activeDistroName, rootfsUsedLabel)
        UefiDivider()
        InfoLine("APT & Downloads Cache", cacheLabel)
        UefiDivider()
        val ready = installState as? InstallState.Ready
        InfoLine(
            "${activeDesktopEnv.label} Desktop",
            if (ready?.isDesktopReady(activeDesktopEnv) == true) stringResource(R.string.badge_ready) else stringResource(R.string.status_not_installed),
        )
    }

    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.btn_refresh_storage),
                selected = selectedKey == "storage_refresh",
                onSelect = onRefresh,
                control = { RefreshIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_verify_integrity),
                selected = selectedKey == "storage_verify",
                onSelect = onVerifyIntegrity,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_clean_cache),
                subtitle = cacheLabel,
                selected = selectedKey == "storage_clean",
                onSelect = onCleanCaches,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_backup_rootfs),
                subtitle = if (toolTaskRunning) stringResource(R.string.step_preparing) else null,
                selected = selectedKey == "storage_backup",
                onSelect = onBackupRootfs,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_restore_rootfs),
                subtitle = latestBackupPath?.let { java.io.File(it).name } ?: stringResource(R.string.no_backup_found),
                selected = selectedKey == "storage_restore",
                onSelect = onRestoreBackup,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_import_custom_rootfs),
                subtitle = stringResource(R.string.opt_import_custom_sub),
                selected = selectedKey == "storage_import",
                onSelect = onImportCustomRootfs,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_reinstall),
                selected = selectedKey == "storage_delete",
                onSelect = onRequestDelete,
                control = { TrashIcon(tint = UefiColors.Error, size = 16.dp) },
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_snapshots_backups))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        if (backupsList.isEmpty()) {
            Text(
                text = stringResource(R.string.no_backup_found),
                color = UefiColors.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else {
            val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (bk in backupsList) {
                    UefiSettingRow(
                        title = bk.name,
                        subtitle = "${DeviceProbe.formatBytes(bk.sizeBytes)} - ${fmt.format(Date(bk.modifiedMs))}",
                        selected = selectedKey == "bk_${bk.name}",
                        onSelect = {
                            onFocus("bk_${bk.name}")
                            onRestoreBackupFile(bk)
                        },
                        control = {
                            Text(
                                text = "Del",
                                color = UefiColors.Error,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clickable { onDeleteBackupFile(bk) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        },
                    )
                }
            }
        }
    }

    val dirTitle = if (homeRelDir.isEmpty()) stringResource(R.string.sec_home_bridge) else "/root/$homeRelDir"
    UefiSectionLabel(dirTitle)
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.btn_import_home_file),
                selected = selectedKey == "home_import",
                onSelect = {
                    onFocus("home_import")
                    onImportFileToHome()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            if (homeRelDir.isNotEmpty()) {
                UefiSettingRow(
                    title = "../",
                    subtitle = stringResource(R.string.home_up_dir),
                    selected = selectedKey == "home_up",
                    onSelect = {
                        onFocus("home_up")
                        onNavigateHomeUp()
                    },
                    control = { ChevronRightIcon(tint = UefiColors.TextMuted, size = 16.dp) },
                )
            }
            if (homeFiles.isEmpty()) {
                Text(
                    text = stringResource(R.string.home_files_empty),
                    color = UefiColors.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                for (entry in homeFiles.take(30)) {
                    UefiSettingRow(
                        title = entry.name + if (entry.isDirectory) "/" else "",
                        subtitle = if (entry.isDirectory) "DIR" else DeviceProbe.formatBytes(entry.sizeBytes),
                        selected = selectedKey == "home_${entry.name}",
                        onSelect = {
                            onFocus("home_${entry.name}")
                            if (entry.isDirectory) {
                                onOpenHomeDir(entry.name)
                            } else {
                                onExportHomeFile(entry)
                            }
                        },
                        control = {
                            Text(
                                text = "Del",
                                color = UefiColors.Error,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clickable { onDeleteHomeFile(entry) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolsTabContent(
    draft: LunixisSettings,
    hardwareInfo: DeviceHardwareInfo,
    mesaInstalled: Boolean,
    shizukuState: ShizukuState,
    privilegeTier: PrivilegeTier,
    phantomStatus: PhantomProcessStatus?,
    gpuDiagRunning: Boolean,
    gpuDiagOutput: String?,
    toolTaskRunning: Boolean,
    toolTaskLog: String?,
    headlessRunning: Boolean,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onUpdate: (LunixisSettings) -> Unit,
    onRefreshShizuku: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onDisablePhantomKiller: () -> Unit,
    onInstallGpuTools: () -> Unit,
    onRunGpuDiagnostics: () -> Unit,
    onInstallAudioTools: () -> Unit,
    onInstallVietnameseFonts: () -> Unit,
    onToggleHeadless: () -> Unit,
    onBuildDiagnosticReport: () -> String,
    onShowSessionLogs: () -> Unit,
    onRequestStoragePermission: () -> Unit,
) {
    val context = LocalContext.current
    val resolvedGpu = GpuProbe.resolveConfig(
        requestedMode = draft.gpuDriverMode,
        hardware = hardwareInfo.gpuInfo,
        mesaInstalled = mesaInstalled,
        safeMode = draft.safeMode,
    )

    UefiSectionLabel(stringResource(R.string.sec_gpu_accel))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 14.dp) {
        InfoLine("GPU", hardwareInfo.gpuInfo.deviceLabel)
        UefiDivider()
        InfoLine("Driver", "${resolvedGpu.summary} (${if (mesaInstalled) "Mesa ready" else "Auto unpack"})")
        if (resolvedGpu.warning != null) {
            Text(
                text = resolvedGpu.warning ?: "",
                color = UefiColors.Warn,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.opt_gpu_driver),
                selected = selectedKey == "gpu_driver",
                onSelect = { onFocus("gpu_driver") },
                control = {
                    UefiSegmentedControl(
                        options = listOf(
                            GpuDriverMode.AUTO to "Auto",
                            GpuDriverMode.TURNIP_ZINK to "Turnip",
                            GpuDriverMode.VIRGL to "VirGL",
                            GpuDriverMode.SOFTWARE_LLVMPIPE to "CPU",
                        ),
                        selected = draft.gpuDriverMode,
                        onSelected = {
                            onFocus("gpu_driver")
                            onUpdate(draft.copy(gpuDriverMode = it))
                        },
                    )
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_install_gpu_tools),
                subtitle = if (toolTaskRunning) "Đang cài đặt..." else null,
                selected = selectedKey == "gpu_tools",
                onSelect = {
                    onFocus("gpu_tools")
                    onInstallGpuTools()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_run_gpu_diag),
                subtitle = if (gpuDiagRunning) "Đang chạy vulkaninfo + glxinfo..." else null,
                selected = selectedKey == "gpu_diag",
                onSelect = {
                    onFocus("gpu_diag")
                    onRunGpuDiagnostics()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
        }
        if (toolTaskLog != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = toolTaskLog,
                color = UefiColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DeskRadius.Small))
                    .background(UefiColors.Bg)
                    .padding(10.dp),
            )
        }
        if (gpuDiagOutput != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = gpuDiagOutput,
                color = UefiColors.Success,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DeskRadius.Small))
                    .background(UefiColors.Bg)
                    .padding(10.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            UefiSecondaryButton(
                text = stringResource(R.string.btn_copy_output),
                onClick = { copyToClipboard(context, gpuDiagOutput) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_shizuku_phantom))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 14.dp) {
        InfoLine(stringResource(R.string.label_privilege_tier), privilegeTier.displayLabel(includeUid = true))
        UefiDivider()
        val shizukuLabel = when (shizukuState) {
            ShizukuState.Ready -> "Sẵn sàng"
            ShizukuState.NoPermission -> "Chưa cấp quyền"
            ShizukuState.PermissionDenied -> "Đã từ chối"
            ShizukuState.Outdated -> "Phiên bản cũ"
            ShizukuState.NotRunning -> "Chưa chạy"
        }
        InfoLine("Shizuku", shizukuLabel)
        UefiDivider()
        InfoLine(
            "Phantom Killer",
            phantomStatus?.let { if (it.isProtected) "Đã tắt / An toàn" else "Đang bật (max=${it.maxProcesses})" }
                ?: "Chưa kiểm tra",
        )
        if (phantomStatus != null) {
            Text(
                text = phantomStatus.detail,
                color = if (phantomStatus.isProtected) UefiColors.Success else UefiColors.Warn,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shizukuState == ShizukuState.NoPermission) {
                UefiSettingRow(
                    title = stringResource(R.string.btn_shizuku_grant),
                    selected = selectedKey == "shizuku_grant",
                    onSelect = {
                        onFocus("shizuku_grant")
                        onRequestShizukuPermission()
                    },
                    control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
                )
            }
            if (privilegeTier == PrivilegeTier.ROOT || privilegeTier == PrivilegeTier.SHIZUKU) {
                UefiSettingRow(
                    title = stringResource(R.string.btn_disable_phantom),
                    selected = selectedKey == "phantom_disable",
                    onSelect = {
                        onFocus("phantom_disable")
                        onDisablePhantomKiller()
                    },
                    control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
                )
            }
            UefiSettingRow(
                title = stringResource(R.string.btn_shizuku_refresh),
                selected = selectedKey == "shizuku_refresh",
                onSelect = {
                    onFocus("shizuku_refresh")
                    onRefreshShizuku()
                },
                control = { RefreshIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            val adbCmd = PhantomProcessHelper.adbDisableCommand()
            Text(
                text = adbCmd,
                color = UefiColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DeskRadius.Small))
                    .background(UefiColors.Bg)
                    .padding(10.dp),
            )
            UefiSecondaryButton(
                text = stringResource(R.string.btn_copy_adb),
                onClick = { copyToClipboard(context, adbCmd) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_audio_storage))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.opt_audio_tcp),
                subtitle = stringResource(R.string.opt_audio_tcp_sub),
                selected = selectedKey == "audio_tcp",
                onSelect = { onFocus("audio_tcp") },
                control = {
                    UefiToggle(draft.audioEnabled) {
                        onFocus("audio_tcp")
                        onUpdate(draft.copy(audioEnabled = it))
                    }
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_install_audio),
                selected = selectedKey == "install_audio",
                onSelect = {
                    onFocus("install_audio")
                    onInstallAudioTools()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_share_storage),
                subtitle = stringResource(R.string.opt_share_storage_sub),
                selected = selectedKey == "share_storage",
                onSelect = { onFocus("share_storage") },
                control = {
                    UefiToggle(draft.shareAndroidStorage) { enabled ->
                        onFocus("share_storage")
                        if (enabled) onRequestStoragePermission()
                        onUpdate(draft.copy(shareAndroidStorage = enabled))
                    }
                },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_install_vi_fonts),
                selected = selectedKey == "vi_fonts",
                onSelect = {
                    onFocus("vi_fonts")
                    onInstallVietnameseFonts()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(if (headlessRunning) R.string.btn_stop_headless else R.string.btn_start_headless),
                subtitle = stringResource(R.string.opt_headless_sub),
                selected = selectedKey == "headless",
                onSelect = {
                    onFocus("headless")
                    onToggleHeadless()
                },
                control = { ChevronRightIcon(tint = if (headlessRunning) UefiColors.Error else UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_view_session_logs),
                selected = selectedKey == "session_logs",
                onSelect = {
                    onFocus("session_logs")
                    onShowSessionLogs()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
        }
    }

    UefiSecondaryButton(
        text = stringResource(R.string.btn_copy_diagnostics),
        onClick = {
            onFocus("copy_diag")
            val report = onBuildDiagnosticReport()
            if (report.isNotBlank()) {
                copyToClipboard(context, report)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )

    UefiSecondaryButton(
        text = stringResource(R.string.btn_report_bug),
        onClick = {
            onFocus("report_bug")
            LunixisUpdateChecker.openUrl(context, LunixisCrashReporter.bugReportUrl())
        },
        modifier = Modifier.fillMaxWidth(),
    )

    LunixisUpdateCard(
        selectedKey = selectedKey,
        onFocus = onFocus,
    )

    Text(
        text = "Lunixis ${LunixisUpdateChecker.current} - Kryvanta",
        color = UefiColors.TextSubtle,
        fontSize = 12.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp),
    )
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

    UefiSectionLabel(stringResource(R.string.sec_laptop_hub))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(if (webHubUrl != null) R.string.btn_stop_web_hub else R.string.btn_start_web_hub),
                subtitle = webHubUrl ?: stringResource(R.string.opt_web_hub_sub),
                selected = selectedKey == "web_hub",
                onSelect = {
                    onFocus("web_hub")
                    onToggleWebHub()
                },
                control = {
                    UefiToggle(webHubUrl != null) {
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
                            color = UefiColors.TextMuted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (!webHubPin.isNullOrBlank()) {
                    InfoLine(stringResource(R.string.label_pairing_pin), webHubPin)
                }
                UefiSecondaryButton(
                    text = stringResource(R.string.btn_copy_hub_url, webHubUrl),
                    onClick = { copyToClipboard(context, webHubUrl) },
                    modifier = Modifier.fillMaxWidth(),
                )
                UefiSecondaryButton(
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

    UefiSectionLabel(stringResource(R.string.sec_dev_ports))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.btn_start_ssh),
                selected = selectedKey == "start_ssh",
                onSelect = {
                    onFocus("start_ssh")
                    onStartSshServer()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_start_code_server),
                selected = selectedKey == "code_server",
                onSelect = {
                    onFocus("code_server")
                    onStartCodeServer()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_open_code_server),
                selected = selectedKey == "open_code_server",
                onSelect = {
                    onFocus("open_code_server")
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8080")))
                    }
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_refresh_ports),
                selected = selectedKey == "refresh_ports",
                onSelect = {
                    onFocus("refresh_ports")
                    onRefreshPorts()
                },
                control = { RefreshIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            if (listeningPorts.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_active_ports),
                    color = UefiColors.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                for (item in listeningPorts) {
                    UefiSettingRow(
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
                        control = { ChevronRightIcon(tint = UefiColors.Success, size = 14.dp) },
                    )
                }
            }
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_software_center))
    if (toolTaskLog != null) {
        UefiCard(cornerRadius = DeskRadius.Card, padding = 10.dp) {
            Text(
                text = toolTaskLog,
                color = UefiColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (pkg in SoftwareCatalog.ALL) {
                val installed = pkg.id in installedPackageIds
                UefiSettingRow(
                    title = pkg.name,
                    subtitle = pkg.description,
                    selected = selectedKey == "pkg_${pkg.id}",
                    onSelect = {
                        onFocus("pkg_${pkg.id}")
                        onInstallSoftwarePackage(pkg)
                    },
                    control = {
                        if (installed) {
                            Text(
                                text = stringResource(R.string.badge_ready),
                                color = UefiColors.Success,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SaveExitTabContent(
    desktopEnv: DesktopEnvironment,
    selectedKey: String,
    onFocus: (String) -> Unit,
    onSaveAndExit: () -> Unit,
    onDiscard: () -> Unit,
    onLoadRecommended: () -> Unit,
    onBootOverride: (BootTarget) -> Unit,
) {
    UefiSectionLabel(stringResource(R.string.tab_save_exit))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = stringResource(R.string.btn_save_exit),
                selected = selectedKey == "save_exit",
                onSelect = {
                    onFocus("save_exit")
                    onSaveAndExit()
                },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.btn_discard),
                selected = selectedKey == "discard",
                onSelect = {
                    onFocus("discard")
                    onDiscard()
                },
                control = { ChevronRightIcon(tint = UefiColors.TextMuted, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.opt_recommended),
                selected = selectedKey == "recommended",
                onSelect = onLoadRecommended,
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
        }
    }

    UefiSectionLabel(stringResource(R.string.sec_boot_override))
    UefiCard(cornerRadius = DeskRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UefiSettingRow(
                title = "${desktopEnv.label} Desktop",
                subtitle = stringResource(R.string.save_boot_now),
                selected = selectedKey == "override_xfce",
                onSelect = { onBootOverride(BootTarget.DESKTOP_XFCE) },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
            UefiSettingRow(
                title = stringResource(R.string.target_terminal_title),
                subtitle = stringResource(R.string.save_boot_now),
                selected = selectedKey == "override_term",
                onSelect = { onBootOverride(BootTarget.TERMINAL) },
                control = { ChevronRightIcon(tint = UefiColors.Accent, size = 16.dp) },
            )
        }
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = UefiColors.TextMuted, fontSize = 13.sp)
        Text(
            text = value,
            color = UefiColors.TextPrimary,
            fontFamily = FontFamily.Monospace,
            style = TextStyle(fontFeatureSettings = "tnum"),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun uefiTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = UefiColors.TextPrimary,
    unfocusedTextColor = UefiColors.TextPrimary,
    focusedContainerColor = UefiColors.Bg,
    unfocusedContainerColor = UefiColors.Bg,
    focusedBorderColor = UefiColors.Accent,
    unfocusedBorderColor = UefiColors.Border,
)

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("lunixis", text))
}
