// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import dev.kryvanta.lunixis.gpu.MesaDriverStatus
import dev.kryvanta.lunixis.input.PointerMode
import dev.kryvanta.lunixis.runtime.DistroCatalog
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessHelper
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessStatus
import dev.kryvanta.lunixis.session.shizuku.PrivilegeTier
import dev.kryvanta.lunixis.session.shizuku.ShizukuState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class ConfigSegment {
    SYSTEM,
    STORAGE,
    TOOLS,
}

@Composable
fun ConfigScreen(
    settings: LunixisSettings,
    installState: InstallState,
    hardwareInfo: DeviceHardwareInfo,
    storageStats: StorageStats,
    storageScanning: Boolean,
    mesaInstalled: Boolean = false,
    mesaDriverStatus: MesaDriverStatus = MesaDriverStatus(installed = mesaInstalled, custom = false, label = "Auto unpack"),
    shizukuState: ShizukuState = ShizukuState.NotRunning,
    privilegeTier: PrivilegeTier = PrivilegeTier.NONE,
    phantomStatus: PhantomProcessStatus? = null,
    gpuDiagRunning: Boolean = false,
    gpuDiagOutput: String? = null,
    toolTaskRunning: Boolean = false,
    toolTaskLog: String? = null,
    headlessRunning: Boolean = false,
    installedDistroIds: Set<String> = emptySet(),
    latestBackupPath: String? = null,
    backupsList: List<RootfsBackupInfo> = emptyList(),
    homeFiles: List<LinuxFileEntry> = emptyList(),
    homeRelDir: String = "",
    onSaveSettings: (LunixisSettings) -> Unit,
    onCleanCaches: () -> Unit,
    onDeleteRootfs: () -> Unit,
    onRefreshStorage: () -> Unit,
    onBackupRootfs: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    onRestoreBackupFile: (RootfsBackupInfo) -> Unit = {},
    onDeleteBackupFile: (RootfsBackupInfo) -> Unit = {},
    onExportBackupFile: (RootfsBackupInfo) -> Unit = {},
    onImportBackupFile: () -> Unit = {},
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
    onImportCustomMesaDriver: () -> Unit = {},
    onResetMesaDriver: () -> Unit = {},
    onInstallAudioTools: (LunixisSettings) -> Unit = {},
    onInstallVietnameseFonts: (LunixisSettings) -> Unit = {},
    onToggleHeadless: (LunixisSettings) -> Unit = {},
    onBuildDiagnosticReport: () -> String = { "" },
    onBuildSessionLogs: () -> String = { "" },
    onRequestStoragePermission: () -> Unit = {},
) {
    var activeSegment by remember { mutableStateOf(ConfigSegment.SYSTEM) }
    var selectedKey by remember { mutableStateOf("recommended") }
    var showConfirmDelete by remember { mutableStateOf(false) }
    var pendingDeleteFile by remember { mutableStateOf<LinuxFileEntry?>(null) }
    var pendingRestoreBackup by remember { mutableStateOf<RootfsBackupInfo?>(null) }
    var pendingDeleteBackup by remember { mutableStateOf<RootfsBackupInfo?>(null) }
    var sessionLogsDialogText by remember { mutableStateOf<String?>(null) }
    val rootContext = LocalContext.current

    LaunchedEffect(activeSegment) {
        if (activeSegment == ConfigSegment.STORAGE) {
            if (!storageStats.isCalculated && !storageScanning) {
                onRefreshStorage()
            }
            onRefreshHomeFiles()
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
            text = stringResource(R.string.tab_config),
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
                ConfigSegment.SYSTEM to stringResource(R.string.seg_system),
                ConfigSegment.STORAGE to stringResource(R.string.seg_storage),
                ConfigSegment.TOOLS to stringResource(R.string.seg_tools),
            ),
            selected = activeSegment,
            onSelected = { activeSegment = it },
        )

        when (activeSegment) {
            ConfigSegment.SYSTEM -> {
                MainTabContent(
                    draft = settings,
                    hardwareInfo = hardwareInfo,
                    installedDistroIds = installedDistroIds,
                    selectedKey = selectedKey,
                    includeDistroSelector = false,
                    onFocus = { selectedKey = it },
                    onUpdate = onSaveSettings,
                    onApplyRecommended = {
                        selectedKey = "recommended"
                        onSaveSettings(LunixisSettings.recommended().copy(lastBootTarget = settings.lastBootTarget))
                    },
                )
                AdvancedTabContent(
                    draft = settings,
                    selectedKey = selectedKey,
                    onFocus = { selectedKey = it },
                    onUpdate = onSaveSettings,
                )
                BootTabContent(
                    draft = settings,
                    selectedKey = selectedKey,
                    onFocus = { selectedKey = it },
                    onUpdate = onSaveSettings,
                )
            }

            ConfigSegment.STORAGE -> StorageTabContent(
                activeDistroName = DistroCatalog.byId(settings.selectedDistroId).displayName,
                activeDesktopEnv = settings.desktopEnvironment,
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
                    onVerifyRootfsIntegrity(settings.desktopEnvironment)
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
                onExportBackupFile = onExportBackupFile,
                onImportBackupFile = onImportBackupFile,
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

            ConfigSegment.TOOLS -> ToolsTabContent(
                draft = settings,
                hardwareInfo = hardwareInfo,
                mesaInstalled = mesaInstalled,
                mesaDriverStatus = mesaDriverStatus,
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
                onUpdate = onSaveSettings,
                onRefreshShizuku = onRefreshShizuku,
                onRequestShizukuPermission = onRequestShizukuPermission,
                onDisablePhantomKiller = onDisablePhantomKiller,
                onInstallGpuTools = { onInstallGpuTools(settings) },
                onRunGpuDiagnostics = { onRunGpuDiagnostics(settings) },
                onImportCustomMesaDriver = onImportCustomMesaDriver,
                onResetMesaDriver = onResetMesaDriver,
                onInstallAudioTools = { onInstallAudioTools(settings) },
                onInstallVietnameseFonts = { onInstallVietnameseFonts(settings) },
                onToggleHeadless = { onToggleHeadless(settings) },
                onBuildDiagnosticReport = onBuildDiagnosticReport,
                onShowSessionLogs = { sessionLogsDialogText = onBuildSessionLogs().ifBlank { "(No logs captured yet)" } },
                onRequestStoragePermission = onRequestStoragePermission,
            )
        }
    }

    if (showConfirmDelete) {
        AlertDialog(
            containerColor = SuiteColors.SurfaceElevated,
            titleContentColor = SuiteColors.TextPrimary,
            textContentColor = SuiteColors.TextMuted,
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
                    Text(stringResource(R.string.btn_confirm), color = SuiteColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDelete = false }) {
                    Text(stringResource(R.string.btn_cancel), color = SuiteColors.TextPrimary)
                }
            },
        )
    }

    val deleteEntry = pendingDeleteFile
    if (deleteEntry != null) {
        AlertDialog(
            containerColor = SuiteColors.SurfaceElevated,
            titleContentColor = SuiteColors.TextPrimary,
            textContentColor = SuiteColors.TextMuted,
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
                    Text(stringResource(R.string.btn_confirm), color = SuiteColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFile = null }) {
                    Text(stringResource(R.string.btn_cancel), color = SuiteColors.TextPrimary)
                }
            },
        )
    }

    val restoreBk = pendingRestoreBackup
    if (restoreBk != null) {
        AlertDialog(
            containerColor = SuiteColors.SurfaceElevated,
            titleContentColor = SuiteColors.TextPrimary,
            textContentColor = SuiteColors.TextMuted,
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
                    Text(stringResource(R.string.btn_confirm), color = SuiteColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreBackup = null }) {
                    Text(stringResource(R.string.btn_cancel), color = SuiteColors.TextPrimary)
                }
            },
        )
    }

    val deleteBk = pendingDeleteBackup
    if (deleteBk != null) {
        AlertDialog(
            containerColor = SuiteColors.SurfaceElevated,
            titleContentColor = SuiteColors.TextPrimary,
            textContentColor = SuiteColors.TextMuted,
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
                    Text(stringResource(R.string.btn_confirm), color = SuiteColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBackup = null }) {
                    Text(stringResource(R.string.btn_cancel), color = SuiteColors.TextPrimary)
                }
            },
        )
    }

    val logsText = sessionLogsDialogText
    if (logsText != null) {
        AlertDialog(
            containerColor = SuiteColors.SurfaceElevated,
            titleContentColor = SuiteColors.TextPrimary,
            textContentColor = SuiteColors.TextMuted,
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
                    Text(stringResource(R.string.btn_copy_output), color = SuiteColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionLogsDialogText = null }) {
                    Text(stringResource(R.string.btn_cancel), color = SuiteColors.TextPrimary)
                }
            },
        )
    }
}

@Composable
private fun MainTabContent(
    draft: LunixisSettings,
    hardwareInfo: DeviceHardwareInfo,
    installedDistroIds: Set<String>,
    selectedKey: String,
    includeDistroSelector: Boolean = false,
    onFocus: (String) -> Unit,
    onUpdate: (LunixisSettings) -> Unit,
    onApplyRecommended: () -> Unit,
) {
    SuiteSectionLabel(stringResource(R.string.sec_quick_setup))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.opt_recommended),
                subtitle = "100% scale - Touchpad - PRoot tiêu chuẩn",
                selected = selectedKey == "recommended",
                onSelect = onApplyRecommended,
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_display_scale),
                subtitle = stringResource(R.string.opt_display_scale_sub),
                selected = selectedKey == "scale",
                onSelect = { onFocus("scale") },
                control = {
                    SuiteStepper(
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
            SuiteSettingRow(
                title = stringResource(R.string.opt_resolution),
                subtitle = stringResource(R.string.help_resolution),
                selected = selectedKey == "resolution",
                onSelect = { onFocus("resolution") },
                control = {
                    SuiteSegmentedControl(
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
            SuiteSettingRow(
                title = stringResource(R.string.opt_pointer_mode),
                selected = selectedKey == "pointer",
                onSelect = { onFocus("pointer") },
                control = {
                    SuiteSegmentedControl(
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
            SuiteSettingRow(
                title = stringResource(R.string.opt_perf_profile),
                selected = selectedKey == "perf_profile",
                onSelect = { onFocus("perf_profile") },
                control = {
                    SuiteSegmentedControl(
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
            SuiteSettingRow(
                title = stringResource(R.string.opt_stats_hud),
                selected = selectedKey == "stats_hud",
                onSelect = { onFocus("stats_hud") },
                control = {
                    SuiteToggle(draft.showStatsOverlay) {
                        onFocus("stats_hud")
                        onUpdate(draft.copy(showStatsOverlay = it))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_external_display),
                selected = selectedKey == "external_display",
                onSelect = { onFocus("external_display") },
                control = {
                    SuiteToggle(draft.externalDisplayEnabled) {
                        onFocus("external_display")
                        onUpdate(draft.copy(externalDisplayEnabled = it))
                    }
                },
            )
        }
    }

    if (includeDistroSelector) {
        SuiteSectionLabel(stringResource(R.string.sec_distro_select))
        var showLegacyDistros by remember(draft.selectedDistroId, installedDistroIds) {
            mutableStateOf(
                DistroCatalog.ALL.any { it.isLegacy && (it.id == draft.selectedDistroId || it.id in installedDistroIds) },
            )
        }
        val distrosToShow = if (showLegacyDistros) DistroCatalog.ALL else DistroCatalog.PRIMARY
        SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (distro in distrosToShow) {
                    val installed = distro.id in installedDistroIds
                    SuiteSelectableItem(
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
                                    color = SuiteColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (draft.selectedDistroId == distro.id) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Text(
                                    text = "${distro.version} - ${if (installed) stringResource(R.string.badge_ready) else stringResource(R.string.status_not_installed)}",
                                    color = if (installed) SuiteColors.Success else SuiteColors.TextMuted,
                                    fontSize = 11.sp,
                                )
                            }
                            if (draft.selectedDistroId == distro.id) {
                                CheckIcon(tint = SuiteColors.Accent, size = 14.dp)
                            }
                        }
                    }
                }
                SuiteSecondaryButton(
                    text = stringResource(if (showLegacyDistros) R.string.btn_hide_legacy_distros else R.string.btn_show_legacy_distros),
                    onClick = { showLegacyDistros = !showLegacyDistros },
                )
            }
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_this_device))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 16.dp) {
        InfoLine("Model", "${hardwareInfo.manufacturer} ${hardwareInfo.model}".trim())
        SuiteDivider()
        InfoLine("CPU", "${hardwareInfo.cpuCores} cores (${hardwareInfo.primaryAbi})")
        SuiteDivider()
        InfoLine(
            "Memory",
            "${DeviceProbe.formatBytes(hardwareInfo.totalRamBytes)} (free ${DeviceProbe.formatBytes(hardwareInfo.availRamBytes)})",
        )
        SuiteDivider()
        InfoLine("Android", "${hardwareInfo.androidVersion} (API ${hardwareInfo.sdkInt})")
        SuiteDivider()
        InfoLine("Kernel", hardwareInfo.kernelVersion.ifBlank { "Linux ARM64" })
        SuiteDivider()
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
    SuiteSectionLabel(stringResource(R.string.sec_display_input))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.opt_sensitivity),
                subtitle = stringResource(R.string.help_sensitivity),
                selected = selectedKey == "sensitivity",
                onSelect = { onFocus("sensitivity") },
                control = {
                    SuiteStepper(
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
            SuiteSettingRow(
                title = stringResource(R.string.opt_filtering),
                selected = selectedKey == "filtering",
                onSelect = { onFocus("filtering") },
                control = {
                    SuiteSegmentedControl(
                        options = listOf(false to "Linear", true to "Nearest"),
                        selected = draft.nearestFiltering,
                        onSelected = {
                            onFocus("filtering")
                            onUpdate(draft.copy(nearestFiltering = it))
                        },
                    )
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_stretch),
                selected = selectedKey == "stretch",
                onSelect = { onFocus("stretch") },
                control = {
                    SuiteToggle(draft.displayStretch) {
                        onFocus("stretch")
                        onUpdate(draft.copy(displayStretch = it))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_adjust_res),
                selected = selectedKey == "adjust_res",
                onSelect = { onFocus("adjust_res") },
                control = {
                    SuiteToggle(draft.adjustResolution) {
                        onFocus("adjust_res")
                        onUpdate(draft.copy(adjustResolution = it))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_clipboard),
                selected = selectedKey == "clipboard",
                onSelect = { onFocus("clipboard") },
                control = {
                    SuiteToggle(draft.clipboardSync) {
                        onFocus("clipboard")
                        onUpdate(draft.copy(clipboardSync = it))
                    }
                },
            )
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_proot_runtime))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.opt_execution_backend),
                subtitle = stringResource(R.string.opt_execution_backend_sub),
                selected = selectedKey == "exec_backend",
                onSelect = { onFocus("exec_backend") },
                control = {
                    SuiteSegmentedControl(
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
            SuiteSettingRow(
                title = "PROOT_NO_SECCOMP",
                subtitle = stringResource(R.string.opt_no_seccomp_sub),
                selected = selectedKey == "seccomp",
                onSelect = { onFocus("seccomp") },
                control = {
                    SuiteToggle(draft.prootNoSeccomp) {
                        onFocus("seccomp")
                        onUpdate(draft.copy(prootNoSeccomp = it))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_safe_mode),
                subtitle = stringResource(R.string.opt_safe_mode_sub),
                selected = selectedKey == "safe_mode",
                onSelect = { onFocus("safe_mode") },
                control = {
                    SuiteToggle(draft.safeMode) {
                        onFocus("safe_mode")
                        onUpdate(draft.copy(safeMode = it))
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SuiteRadius.Control))
                    .background(SuiteColors.SurfaceElevated)
                    .padding(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.opt_extra_env),
                    color = SuiteColors.TextPrimary,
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
                    placeholder = { Text("LANG=vi_VN.UTF-8", color = SuiteColors.TextSubtle, fontSize = 12.sp) },
                    colors = suiteTextFieldColors(),
                    shape = RoundedCornerShape(SuiteRadius.Small),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.opt_extra_proot),
                    color = SuiteColors.TextPrimary,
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
                    placeholder = { Text("-v 1", color = SuiteColors.TextSubtle, fontSize = 12.sp) },
                    colors = suiteTextFieldColors(),
                    shape = RoundedCornerShape(SuiteRadius.Small),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.opt_autostart_script),
                    color = SuiteColors.TextPrimary,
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
                    placeholder = { Text("# /usr/sbin/sshd -p 2222", color = SuiteColors.TextSubtle, fontSize = 12.sp) },
                    colors = suiteTextFieldColors(),
                    shape = RoundedCornerShape(SuiteRadius.Small),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.opt_ram_trim_exclusions),
                    color = SuiteColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = draft.ramTrimExclusions,
                    onValueChange = {
                        onFocus("ram_trim_exclusions")
                        onUpdate(draft.copy(ramTrimExclusions = it))
                    },
                    placeholder = { Text(stringResource(R.string.opt_ram_trim_exclusions_placeholder), color = SuiteColors.TextSubtle, fontSize = 12.sp) },
                    singleLine = true,
                    colors = suiteTextFieldColors(),
                    shape = RoundedCornerShape(SuiteRadius.Small),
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
    SuiteSectionLabel(stringResource(R.string.sec_startup))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        SuiteSettingRow(
            title = stringResource(R.string.opt_autoboot),
            subtitle = stringResource(R.string.opt_autoboot_sub),
            selected = selectedKey == "autoboot",
            onSelect = { onFocus("autoboot") },
            control = {
                SuiteSegmentedControl(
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

    SuiteSectionLabel(stringResource(R.string.opt_default_system))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        val policies = listOf(
            DefaultBootPolicy.LAST_USED to stringResource(R.string.policy_last_used),
            DefaultBootPolicy.DESKTOP_XFCE to stringResource(R.string.target_xfce_title),
            DefaultBootPolicy.TERMINAL to stringResource(R.string.target_terminal_title),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((policy, label) in policies) {
                SuiteSelectableItem(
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
                            color = SuiteColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (draft.defaultBootPolicy == policy) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (draft.defaultBootPolicy == policy) {
                            CheckIcon(tint = SuiteColors.Accent, size = 14.dp)
                        }
                    }
                }
            }
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_desktop_env))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        SuiteSegmentedControl(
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
    onExportBackupFile: (RootfsBackupInfo) -> Unit,
    onImportBackupFile: () -> Unit,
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

    SuiteSectionLabel(stringResource(R.string.sec_storage))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 16.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Lunixis $appUsedLabel",
                color = SuiteColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${DeviceProbe.formatBytes(storageStats.freeBytes)} free / ${DeviceProbe.formatBytes(storageStats.totalBytes)}",
                color = SuiteColors.TextMuted,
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
            color = SuiteColors.Accent,
            trackColor = SuiteColors.SurfaceInteractive,
        )
        Spacer(modifier = Modifier.height(12.dp))
        InfoLine(activeDistroName, rootfsUsedLabel)
        SuiteDivider()
        InfoLine("APT & Downloads Cache", cacheLabel)
        SuiteDivider()
        val ready = installState as? InstallState.Ready
        InfoLine(
            "${activeDesktopEnv.label} Desktop",
            if (ready?.isDesktopReady(activeDesktopEnv) == true) stringResource(R.string.badge_ready) else stringResource(R.string.status_not_installed),
        )
    }

    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.btn_refresh_storage),
                selected = selectedKey == "storage_refresh",
                onSelect = onRefresh,
                control = { RefreshIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_verify_integrity),
                selected = selectedKey == "storage_verify",
                onSelect = onVerifyIntegrity,
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_clean_cache),
                subtitle = cacheLabel,
                selected = selectedKey == "storage_clean",
                onSelect = onCleanCaches,
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_backup_rootfs),
                subtitle = if (toolTaskRunning) stringResource(R.string.step_preparing) else null,
                selected = selectedKey == "storage_backup",
                onSelect = onBackupRootfs,
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_restore_rootfs),
                subtitle = latestBackupPath?.let { java.io.File(it).name } ?: stringResource(R.string.no_backup_found),
                selected = selectedKey == "storage_restore",
                onSelect = onRestoreBackup,
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_import_custom_rootfs),
                subtitle = stringResource(R.string.opt_import_custom_sub),
                selected = selectedKey == "storage_import",
                onSelect = onImportCustomRootfs,
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_reinstall),
                selected = selectedKey == "storage_delete",
                onSelect = onRequestDelete,
                control = { TrashIcon(tint = SuiteColors.Error, size = 16.dp) },
            )
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_snapshots_backups))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.btn_import_backup_saf),
                subtitle = stringResource(R.string.opt_import_backup_saf_sub),
                selected = selectedKey == "bk_import_saf",
                onSelect = {
                    onFocus("bk_import_saf")
                    onImportBackupFile()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            if (backupsList.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_backup_found),
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
                for (bk in backupsList) {
                    SuiteSettingRow(
                        title = bk.name,
                        subtitle = "${DeviceProbe.formatBytes(bk.sizeBytes)} - ${fmt.format(Date(bk.modifiedMs))}",
                        selected = selectedKey == "bk_${bk.name}",
                        onSelect = {
                            onFocus("bk_${bk.name}")
                            onRestoreBackupFile(bk)
                        },
                        control = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.btn_export_short),
                                    color = SuiteColors.Accent,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clickable { onExportBackupFile(bk) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                                Text(
                                    text = "Del",
                                    color = SuiteColors.Error,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clickable { onDeleteBackupFile(bk) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    val dirTitle = if (homeRelDir.isEmpty()) stringResource(R.string.sec_home_bridge) else "/root/$homeRelDir"
    SuiteSectionLabel(dirTitle)
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.btn_import_home_file),
                selected = selectedKey == "home_import",
                onSelect = {
                    onFocus("home_import")
                    onImportFileToHome()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            if (homeRelDir.isNotEmpty()) {
                SuiteSettingRow(
                    title = "../",
                    subtitle = stringResource(R.string.home_up_dir),
                    selected = selectedKey == "home_up",
                    onSelect = {
                        onFocus("home_up")
                        onNavigateHomeUp()
                    },
                    control = { ChevronRightIcon(tint = SuiteColors.TextMuted, size = 16.dp) },
                )
            }
            if (homeFiles.isEmpty()) {
                Text(
                    text = stringResource(R.string.home_files_empty),
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                for (entry in homeFiles.take(30)) {
                    SuiteSettingRow(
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
                                color = SuiteColors.Error,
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
    mesaDriverStatus: MesaDriverStatus,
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
    onImportCustomMesaDriver: () -> Unit,
    onResetMesaDriver: () -> Unit,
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

    SuiteSectionLabel(stringResource(R.string.sec_gpu_accel))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 14.dp) {
        InfoLine("GPU", hardwareInfo.gpuInfo.deviceLabel)
        SuiteDivider()
        InfoLine("Driver", "${resolvedGpu.summary} (${mesaDriverStatus.label})")
        if (resolvedGpu.warning != null) {
            Text(
                text = resolvedGpu.warning ?: "",
                color = SuiteColors.Warn,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.opt_gpu_driver),
                selected = selectedKey == "gpu_driver",
                onSelect = { onFocus("gpu_driver") },
                control = {
                    SuiteSegmentedControl(
                        options = listOf(
                            GpuDriverMode.AUTO to "Auto",
                            GpuDriverMode.TURNIP_ZINK to "Turnip",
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
            SuiteSettingRow(
                title = stringResource(R.string.opt_experimental_dri3),
                subtitle = stringResource(R.string.opt_experimental_dri3_desc),
                selected = selectedKey == "experimental_dri3",
                onSelect = {
                    val next = !draft.experimentalDri3
                    onFocus("experimental_dri3")
                    onUpdate(draft.copy(experimentalDri3 = next))
                },
                control = {
                    SuiteToggle(draft.experimentalDri3) {
                        onFocus("experimental_dri3")
                        onUpdate(draft.copy(experimentalDri3 = it))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_import_custom_mesa),
                subtitle = stringResource(R.string.opt_import_custom_mesa_sub),
                selected = selectedKey == "gpu_custom_mesa",
                onSelect = {
                    onFocus("gpu_custom_mesa")
                    onImportCustomMesaDriver()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            if (mesaDriverStatus.custom) {
                SuiteSettingRow(
                    title = stringResource(R.string.btn_reset_bundled_mesa),
                    subtitle = mesaDriverStatus.label,
                    selected = selectedKey == "gpu_reset_mesa",
                    onSelect = {
                        onFocus("gpu_reset_mesa")
                        onResetMesaDriver()
                    },
                    control = { ChevronRightIcon(tint = SuiteColors.Warn, size = 16.dp) },
                )
            }
            SuiteSettingRow(
                title = stringResource(R.string.btn_install_gpu_tools),
                subtitle = if (toolTaskRunning) "Đang cài đặt..." else null,
                selected = selectedKey == "gpu_tools",
                onSelect = {
                    onFocus("gpu_tools")
                    onInstallGpuTools()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_run_gpu_diag),
                subtitle = if (gpuDiagRunning) "Đang chạy vulkaninfo + glxinfo..." else null,
                selected = selectedKey == "gpu_diag",
                onSelect = {
                    onFocus("gpu_diag")
                    onRunGpuDiagnostics()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
        }
        if (toolTaskLog != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = toolTaskLog,
                color = SuiteColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SuiteRadius.Small))
                    .background(SuiteColors.Bg)
                    .padding(10.dp),
            )
        }
        if (gpuDiagOutput != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = gpuDiagOutput,
                color = SuiteColors.Success,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SuiteRadius.Small))
                    .background(SuiteColors.Bg)
                    .padding(10.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            SuiteSecondaryButton(
                text = stringResource(R.string.btn_copy_output),
                onClick = { copyToClipboard(context, gpuDiagOutput) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_shizuku_phantom))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 14.dp) {
        InfoLine(stringResource(R.string.label_privilege_tier), privilegeTier.displayLabel(includeUid = true))
        SuiteDivider()
        val shizukuLabel = when (shizukuState) {
            ShizukuState.Ready -> "Sẵn sàng"
            ShizukuState.NoPermission -> "Chưa cấp quyền"
            ShizukuState.PermissionDenied -> "Đã từ chối"
            ShizukuState.Outdated -> "Phiên bản cũ"
            ShizukuState.NotRunning -> "Chưa chạy"
        }
        InfoLine("Shizuku", shizukuLabel)
        SuiteDivider()
        InfoLine(
            "Phantom Killer",
            phantomStatus?.let { if (it.isProtected) "Đã tắt / An toàn" else "Đang bật (max=${it.maxProcesses})" }
                ?: "Chưa kiểm tra",
        )
        if (phantomStatus != null) {
            Text(
                text = phantomStatus.detail,
                color = if (phantomStatus.isProtected) SuiteColors.Success else SuiteColors.Warn,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shizukuState == ShizukuState.NoPermission) {
                SuiteSettingRow(
                    title = stringResource(R.string.btn_shizuku_grant),
                    selected = selectedKey == "shizuku_grant",
                    onSelect = {
                        onFocus("shizuku_grant")
                        onRequestShizukuPermission()
                    },
                    control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
                )
            }
            if (privilegeTier == PrivilegeTier.ROOT || privilegeTier == PrivilegeTier.SHIZUKU) {
                SuiteSettingRow(
                    title = stringResource(R.string.btn_disable_phantom),
                    selected = selectedKey == "phantom_disable",
                    onSelect = {
                        onFocus("phantom_disable")
                        onDisablePhantomKiller()
                    },
                    control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
                )
            }
            SuiteSettingRow(
                title = stringResource(R.string.btn_shizuku_refresh),
                selected = selectedKey == "shizuku_refresh",
                onSelect = {
                    onFocus("shizuku_refresh")
                    onRefreshShizuku()
                },
                control = { RefreshIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            val adbCmd = PhantomProcessHelper.adbDisableCommand()
            Text(
                text = adbCmd,
                color = SuiteColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SuiteRadius.Small))
                    .background(SuiteColors.Bg)
                    .padding(10.dp),
            )
            SuiteSecondaryButton(
                text = stringResource(R.string.btn_copy_adb),
                onClick = { copyToClipboard(context, adbCmd) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    SuiteSectionLabel(stringResource(R.string.sec_audio_storage))
    SuiteCard(cornerRadius = SuiteRadius.Card, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteSettingRow(
                title = stringResource(R.string.opt_audio_tcp),
                subtitle = stringResource(R.string.opt_audio_tcp_sub),
                selected = selectedKey == "audio_tcp",
                onSelect = { onFocus("audio_tcp") },
                control = {
                    SuiteToggle(draft.audioEnabled) {
                        onFocus("audio_tcp")
                        onUpdate(draft.copy(audioEnabled = it))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_install_audio),
                selected = selectedKey == "install_audio",
                onSelect = {
                    onFocus("install_audio")
                    onInstallAudioTools()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.opt_share_storage),
                subtitle = stringResource(R.string.opt_share_storage_sub),
                selected = selectedKey == "share_storage",
                onSelect = { onFocus("share_storage") },
                control = {
                    SuiteToggle(draft.shareAndroidStorage) { enabled ->
                        onFocus("share_storage")
                        if (enabled) onRequestStoragePermission()
                        onUpdate(draft.copy(shareAndroidStorage = enabled))
                    }
                },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_install_vi_fonts),
                selected = selectedKey == "vi_fonts",
                onSelect = {
                    onFocus("vi_fonts")
                    onInstallVietnameseFonts()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(if (headlessRunning) R.string.btn_stop_headless else R.string.btn_start_headless),
                subtitle = stringResource(R.string.opt_headless_sub),
                selected = selectedKey == "headless",
                onSelect = {
                    onFocus("headless")
                    onToggleHeadless()
                },
                control = { ChevronRightIcon(tint = if (headlessRunning) SuiteColors.Error else SuiteColors.Accent, size = 16.dp) },
            )
            SuiteSettingRow(
                title = stringResource(R.string.btn_view_session_logs),
                selected = selectedKey == "session_logs",
                onSelect = {
                    onFocus("session_logs")
                    onShowSessionLogs()
                },
                control = { ChevronRightIcon(tint = SuiteColors.Accent, size = 16.dp) },
            )
        }
    }

    SuiteSecondaryButton(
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

    SuiteSecondaryButton(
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
        color = SuiteColors.TextSubtle,
        fontSize = 12.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp),
    )
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = SuiteColors.TextMuted, fontSize = 13.sp)
        Text(
            text = value,
            color = SuiteColors.TextPrimary,
            fontFamily = FontFamily.Monospace,
            style = TextStyle(fontFeatureSettings = "tnum"),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun suiteTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = SuiteColors.TextPrimary,
    unfocusedTextColor = SuiteColors.TextPrimary,
    focusedContainerColor = SuiteColors.Bg,
    unfocusedContainerColor = SuiteColors.Bg,
    focusedBorderColor = SuiteColors.Accent,
    unfocusedBorderColor = SuiteColors.Border,
)

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("lunixis", text))
}
