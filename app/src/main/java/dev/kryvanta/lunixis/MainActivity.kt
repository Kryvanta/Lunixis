// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.termux.view.TerminalView
import dev.kryvanta.lunixis.session.SupervisedState
import dev.kryvanta.lunixis.session.shizuku.ShizukuManager
import dev.kryvanta.lunixis.terminal.LunixisTerminalClient
import dev.kryvanta.lunixis.terminal.TerminalExtraKeysState

private val UefiColorScheme = darkColorScheme(
    primary = UefiColors.PrimaryBtn,
    onPrimary = UefiColors.TextPrimary,
    background = UefiColors.Bg,
    surface = UefiColors.Surface,
    onBackground = UefiColors.TextPrimary,
    onSurface = UefiColors.TextPrimary,
    onSurfaceVariant = UefiColors.TextMuted,
    error = UefiColors.Error,
)

class MainActivity : ComponentActivity() {

    private val viewModel: LunixisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        ShizukuManager.init(applicationContext)
        LunixisCrashReporter.install(applicationContext)
        LunixisUpdateChecker.init(applicationContext)

        setContent {
            MaterialTheme(colorScheme = UefiColorScheme) {
                val activeScreen by viewModel.activeScreen.collectAsState()
                var crashReport by rememberSaveable {
                    mutableStateOf(LunixisCrashReporter.takeLastReport(this@MainActivity))
                }

                var extraKeysState by remember { mutableStateOf(TerminalExtraKeysState()) }
                var activeTerminalView by remember { mutableStateOf<TerminalView?>(null) }

                val terminalClient = remember(this) {
                    LunixisTerminalClient(
                        context = this,
                        getTerminalView = { activeTerminalView },
                        isCtrlActive = { extraKeysState.ctrlActive },
                        isAltActive = { extraKeysState.altActive },
                        clearModifiers = {
                            extraKeysState = TerminalExtraKeysState(ctrlActive = false, altActive = false)
                        },
                        onSessionFinishedCallback = { finishedSession, _ ->
                            runOnUiThread {
                                viewModel.onTerminalSessionExited(finishedSession)
                            }
                        },
                    )
                }

                when (activeScreen) {
                    LunixisScreen.BOOT_MANAGER -> BootManagerRoute(
                        activity = this@MainActivity,
                        viewModel = viewModel,
                        terminalClient = terminalClient,
                    )
                    LunixisScreen.UEFI_SETUP -> UefiSetupRoute(
                        activity = this@MainActivity,
                        viewModel = viewModel,
                        terminalClient = terminalClient,
                    )
                    LunixisScreen.BOOT_PROGRESS -> BootProgressRoute(
                        activity = this@MainActivity,
                        viewModel = viewModel,
                        terminalClient = terminalClient,
                    )
                    LunixisScreen.TERMINAL -> TerminalRoute(
                        viewModel = viewModel,
                        terminalClient = terminalClient,
                        extraKeysState = extraKeysState,
                        onTerminalViewChanged = { view -> activeTerminalView = view },
                        onToggleCtrl = {
                            extraKeysState = extraKeysState.copy(ctrlActive = !extraKeysState.ctrlActive)
                        },
                        onToggleAlt = {
                            extraKeysState = extraKeysState.copy(altActive = !extraKeysState.altActive)
                        },
                    )
                    LunixisScreen.DESKTOP -> DesktopRoute(
                        viewModel = viewModel,
                        terminalClient = terminalClient,
                    )
                }

                crashReport?.let { report ->
                    AlertDialog(
                        containerColor = UefiColors.SurfaceElevated,
                        titleContentColor = UefiColors.TextPrimary,
                        textContentColor = UefiColors.TextMuted,
                        onDismissRequest = { crashReport = null },
                        title = { Text("Lunixis", fontWeight = FontWeight.SemiBold) },
                        text = { Text(stringResource(R.string.crash_notice)) },
                        confirmButton = {
                            TextButton(onClick = {
                                LunixisUpdateChecker.openUrl(this@MainActivity, LunixisCrashReporter.issueUrl(report))
                                crashReport = null
                            }) {
                                Text(stringResource(R.string.crash_send), color = UefiColors.Accent)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("Lunixis crash", report))
                                crashReport = null
                            }) {
                                Text(stringResource(R.string.crash_copy), color = UefiColors.TextPrimary)
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuManager.refresh()
        viewModel.refreshSystemInfo(scanStorage = false)
        LunixisUpdateChecker.checkIfDue(this)
    }
}

@Composable
private fun BootManagerRoute(
    activity: MainActivity,
    viewModel: LunixisViewModel,
    terminalClient: LunixisTerminalClient,
) {
    val selectedTarget by viewModel.selectedTarget.collectAsState()
    val installState by viewModel.installState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val hardwareInfo by viewModel.hardwareInfo.collectAsState()
    val installedDistroIds by viewModel.installedDistroIds.collectAsState()
    val privilegeTier by viewModel.privilegeTier.collectAsState()
    val storageStats by viewModel.storageStats.collectAsState()
    val x11State by viewModel.x11State.collectAsState()
    val processState by viewModel.processState.collectAsState()
    val lastMessage by viewModel.lastMessage.collectAsState()

    BootManagerScreen(
        selectedTarget = selectedTarget,
        installState = installState,
        settings = settings,
        hardwareInfo = hardwareInfo,
        installedDistroIds = installedDistroIds,
        privilegeTier = privilegeTier,
        freeStorageBytes = storageStats.freeBytes,
        x11State = x11State,
        desktopRunning = processState is SupervisedState.Running,
        lastMessage = lastMessage,
        onSelectTarget = { viewModel.selectBootTarget(it) },
        onBootTarget = { target ->
            viewModel.bootTarget(activity, target, terminalClient)
        },
        onQuickSelectDistro = { viewModel.quickSelectDistro(it) },
        onQuickSelectDesktopEnv = { viewModel.quickSelectDesktopEnv(it) },
        onOpenSetup = { viewModel.openUefiSetup() },
        onReturnDesktop = { viewModel.returnToDesktopScreen() },
        onStopSession = { viewModel.stopDesktopSession() },
        onDismissMessage = { viewModel.clearMessage() },
    )
}

@Composable
private fun UefiSetupRoute(
    activity: MainActivity,
    viewModel: LunixisViewModel,
    terminalClient: LunixisTerminalClient,
) {
    BackHandler { viewModel.closeUefiSetup() }
    val settings by viewModel.settings.collectAsState()
    val installState by viewModel.installState.collectAsState()
    val hardwareInfo by viewModel.hardwareInfo.collectAsState()
    val storageStats by viewModel.storageStats.collectAsState()
    val storageScanning by viewModel.storageScanning.collectAsState()
    val mesaInstalled by viewModel.mesaInstalled.collectAsState()
    val shizukuState by viewModel.shizukuState.collectAsState()
    val privilegeTier by viewModel.privilegeTier.collectAsState()
    val phantomStatus by viewModel.phantomStatus.collectAsState()
    val gpuDiagRunning by viewModel.gpuDiagRunning.collectAsState()
    val gpuDiagOutput by viewModel.gpuDiagOutput.collectAsState()
    val toolTaskRunning by viewModel.toolTaskRunning.collectAsState()
    val toolTaskLog by viewModel.toolTaskLog.collectAsState()
    val headlessRunning by viewModel.headlessRunning.collectAsState()
    val installedDistroIds by viewModel.installedDistroIds.collectAsState()
    val installedPackageIds by viewModel.installedPackageIds.collectAsState()
    val latestBackupPath by viewModel.latestBackupPath.collectAsState()
    val backupsList by viewModel.backupsList.collectAsState()
    val listeningPorts by viewModel.listeningPorts.collectAsState()
    val homeFiles by viewModel.homeFiles.collectAsState()
    val homeRelDir by viewModel.homeRelDir.collectAsState()
    val webHubUrl by viewModel.webHubUrl.collectAsState()
    val webHubPin by viewModel.webHubPin.collectAsState()
    var pendingExportSource by remember { mutableStateOf<LinuxFileEntry?>(null) }

    val storagePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ -> }

    val customRootfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importCustomRootfs(activity, uri, settings)
        }
    }

    val homeImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importFileToLinuxHome(activity, uri)
        }
    }

    val homeExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val src = pendingExportSource
        pendingExportSource = null
        if (uri != null && src != null) {
            viewModel.exportLinuxHomeFile(activity, src.file, uri)
        }
    }

    UefiSetupScreen(
        initialSettings = settings,
        installState = installState,
        hardwareInfo = hardwareInfo,
        storageStats = storageStats,
        storageScanning = storageScanning,
        mesaInstalled = mesaInstalled,
        shizukuState = shizukuState,
        privilegeTier = privilegeTier,
        phantomStatus = phantomStatus,
        gpuDiagRunning = gpuDiagRunning,
        gpuDiagOutput = gpuDiagOutput,
        toolTaskRunning = toolTaskRunning,
        toolTaskLog = toolTaskLog,
        headlessRunning = headlessRunning,
        installedDistroIds = installedDistroIds,
        installedPackageIds = installedPackageIds,
        latestBackupPath = latestBackupPath,
        backupsList = backupsList,
        listeningPorts = listeningPorts,
        homeFiles = homeFiles,
        homeRelDir = homeRelDir,
        webHubUrl = webHubUrl,
        webHubPin = webHubPin,
        onSaveAndExit = { updated ->
            viewModel.saveSettings(updated)
            viewModel.closeUefiSetup()
        },
        onSaveAndBoot = { updated, target ->
            viewModel.saveSettings(updated)
            viewModel.bootTarget(activity, target, terminalClient)
        },
        onDiscard = { viewModel.closeUefiSetup() },
        onCleanCaches = { viewModel.cleanCaches() },
        onDeleteRootfs = { viewModel.deleteAndResetDistro() },
        onRefreshStorage = { viewModel.refreshStorageStats() },
        onBackupRootfs = { viewModel.backupActiveDistro() },
        onRestoreBackup = { viewModel.restoreLatestBackup() },
        onRestoreBackupFile = { bk -> viewModel.restoreBackupFile(bk.file) },
        onDeleteBackupFile = { bk -> viewModel.deleteBackupFile(bk.file) },
        onImportCustomRootfs = { customRootfsLauncher.launch(arrayOf("*/*")) },
        onVerifyRootfsIntegrity = { de -> viewModel.verifyRootfsIntegrity(de) },
        onRefreshHomeFiles = { viewModel.refreshHomeFiles() },
        onOpenHomeDir = { name -> viewModel.openHomeSubdir(name) },
        onNavigateHomeUp = { viewModel.navigateHomeUp() },
        onImportFileToHome = { homeImportLauncher.launch(arrayOf("*/*")) },
        onExportHomeFile = { entry ->
            pendingExportSource = entry
            homeExportLauncher.launch(entry.name)
        },
        onDeleteHomeFile = { entry -> viewModel.deleteLinuxHomeFile(entry.file) },
        onRefreshShizuku = { viewModel.refreshShizukuAndPhantom() },
        onRequestShizukuPermission = { viewModel.requestShizukuPermission() },
        onDisablePhantomKiller = { viewModel.disablePhantomProcessKiller() },
        onInstallGpuTools = { viewModel.installGpuTools(it) },
        onRunGpuDiagnostics = { viewModel.runGpuDiagnostics(it) },
        onInstallAudioTools = { viewModel.installAudioTools(it) },
        onInstallVietnameseFonts = { viewModel.installVietnameseFontsAndLocale(it) },
        onStartSshServer = { viewModel.installAndStartSsh(it) },
        onToggleHeadless = { viewModel.toggleHeadlessSession(activity, it) },
        onStartCodeServer = { viewModel.startCodeServer(it) },
        onInstallSoftwarePackage = { pkg, s -> viewModel.installSoftwarePackage(pkg, s) },
        onRefreshPorts = { viewModel.refreshListeningPorts() },
        onToggleWebHub = { viewModel.toggleWebHub() },
        onBuildDiagnosticReport = { viewModel.buildDiagnosticReport() },
        onBuildSessionLogs = { viewModel.buildSessionLogsText() },
        onRequestStoragePermission = {
            val readGranted = ContextCompat.checkSelfPermission(
                activity,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            val writeGranted = ContextCompat.checkSelfPermission(
                activity,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (!readGranted || !writeGranted) {
                storagePermLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ),
                )
            }
        },
    )
}

@Composable
private fun BootProgressRoute(
    activity: MainActivity,
    viewModel: LunixisViewModel,
    terminalClient: LunixisTerminalClient,
) {
    BackHandler { viewModel.cancelBootProgress() }
    val bootProgress by viewModel.bootProgress.collectAsState()
    val x11State by viewModel.x11State.collectAsState()

    BootProgressScreen(
        state = bootProgress,
        x11State = x11State,
        onCancelOrBack = { viewModel.cancelBootProgress() },
        onRetry = {
            viewModel.bootTarget(activity, bootProgress.target, terminalClient)
        },
    )
}

@Composable
private fun TerminalRoute(
    viewModel: LunixisViewModel,
    terminalClient: LunixisTerminalClient,
    extraKeysState: TerminalExtraKeysState,
    onTerminalViewChanged: (TerminalView?) -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
) {
    BackHandler { viewModel.closeTerminalScreen() }
    val tabs by viewModel.terminalTabs.collectAsState()
    val activeTabId by viewModel.activeTerminalTabId.collectAsState()
    val activeSession = tabs.firstOrNull { it.id == activeTabId }?.session ?: tabs.lastOrNull()?.session
    TerminalScreen(
        distroName = viewModel.prootEnv.activeDistro.displayName,
        tabs = tabs,
        activeTabId = activeTabId,
        session = activeSession,
        terminalClient = terminalClient,
        onTerminalViewChanged = onTerminalViewChanged,
        extraKeysState = extraKeysState,
        onToggleCtrl = onToggleCtrl,
        onToggleAlt = onToggleAlt,
        onSelectTab = { viewModel.selectTerminalTab(it) },
        onAddTab = { viewModel.addTerminalTab(terminalClient) },
        onCloseTab = { viewModel.closeTerminalTab(it) },
        onBackHome = { viewModel.closeTerminalScreen() },
    )
}

@Composable
private fun DesktopRoute(
    viewModel: LunixisViewModel,
    terminalClient: LunixisTerminalClient,
) {
    BackHandler { viewModel.showBootManagerScreen() }
    val x11State by viewModel.x11State.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val desktopStatus by viewModel.desktopStatus.collectAsState()
    val isAudioMuted by viewModel.isAudioMuted.collectAsState()
    val externalDisplay by viewModel.externalDisplay.collectAsState()
    val webStreamActive by viewModel.webStreamActive.collectAsState()

    DesktopScreen(
        x11Controller = viewModel.x11Controller,
        externalDisplayDetector = viewModel.externalDisplayDetector,
        externalDisplay = externalDisplay,
        x11State = x11State,
        settings = settings,
        statusMessage = desktopStatus,
        isAudioMuted = isAudioMuted,
        webStreamActive = webStreamActive,
        onStopWebStream = { viewModel.stopWebDesktopStream() },
        onTogglePointerMode = { viewModel.togglePointerMode() },
        onToggleMute = { viewModel.toggleAudioMute() },
        onToggleStatsOverlay = { viewModel.toggleStatsOverlay() },
        onToggleExternalDisplay = { viewModel.toggleExternalDisplay() },
        onOpenTerminal = { viewModel.openTerminal(terminalClient) },
        onBackHome = { viewModel.showBootManagerScreen() },
        onStopSession = { viewModel.stopDesktopSession() },
    )
}
