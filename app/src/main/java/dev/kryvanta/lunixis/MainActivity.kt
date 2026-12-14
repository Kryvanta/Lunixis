// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.termux.view.TerminalView
import dev.kryvanta.lunixis.session.SupervisedState
import dev.kryvanta.lunixis.session.shizuku.ShizukuManager
import dev.kryvanta.lunixis.terminal.LunixisTerminalClient
import dev.kryvanta.lunixis.terminal.TerminalExtraKeysState
import dev.kryvanta.lunixis.ui.*

private val SuiteColorScheme = darkColorScheme(
    primary = SuiteColors.PrimaryBtn,
    onPrimary = SuiteColors.TextPrimary,
    background = SuiteColors.Bg,
    surface = SuiteColors.Surface,
    onBackground = SuiteColors.TextPrimary,
    onSurface = SuiteColors.TextPrimary,
    onSurfaceVariant = SuiteColors.TextMuted,
    error = SuiteColors.Error,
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        setContent {
            MaterialTheme(colorScheme = SuiteColorScheme) {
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
                    LunixisScreen.MACHINES -> SuiteHubRoute(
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
                        containerColor = SuiteColors.SurfaceElevated,
                        titleContentColor = SuiteColors.TextPrimary,
                        textContentColor = SuiteColors.TextMuted,
                        onDismissRequest = { crashReport = null },
                        title = { Text("Lunixis", fontWeight = FontWeight.SemiBold) },
                        text = { Text(stringResource(R.string.crash_notice)) },
                        confirmButton = {
                            TextButton(onClick = {
                                LunixisUpdateChecker.openUrl(this@MainActivity, LunixisCrashReporter.issueUrl(report))
                                crashReport = null
                            }) {
                                Text(stringResource(R.string.crash_send), color = SuiteColors.Accent)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("Lunixis crash", report))
                                crashReport = null
                            }) {
                                Text(stringResource(R.string.crash_copy), color = SuiteColors.TextPrimary)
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
private fun SuiteHubRoute(
    activity: MainActivity,
    viewModel: LunixisViewModel,
    terminalClient: LunixisTerminalClient,
) {
    var activeTab by rememberSaveable { mutableStateOf(SuiteHubTab.MACHINES) }
    BackHandler(enabled = activeTab != SuiteHubTab.MACHINES) {
        activeTab = SuiteHubTab.MACHINES
    }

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

    val storageScanning by viewModel.storageScanning.collectAsState()
    val mesaInstalled by viewModel.mesaInstalled.collectAsState()
    val mesaDriverStatus by viewModel.mesaDriverStatus.collectAsState()
    val shizukuState by viewModel.shizukuState.collectAsState()
    val phantomStatus by viewModel.phantomStatus.collectAsState()
    val gpuDiagRunning by viewModel.gpuDiagRunning.collectAsState()
    val gpuDiagOutput by viewModel.gpuDiagOutput.collectAsState()
    val toolTaskRunning by viewModel.toolTaskRunning.collectAsState()
    val toolTaskLog by viewModel.toolTaskLog.collectAsState()
    val headlessRunning by viewModel.headlessRunning.collectAsState()
    val installedPackageIds by viewModel.installedPackageIds.collectAsState()
    val latestBackupPath by viewModel.latestBackupPath.collectAsState()
    val backupsList by viewModel.backupsList.collectAsState()
    val listeningPorts by viewModel.listeningPorts.collectAsState()
    val homeFiles by viewModel.homeFiles.collectAsState()
    val homeRelDir by viewModel.homeRelDir.collectAsState()
    val webHubUrl by viewModel.webHubUrl.collectAsState()
    val webHubPin by viewModel.webHubPin.collectAsState()
    var pendingExportSource by remember { mutableStateOf<LinuxFileEntry?>(null) }
    var pendingExportBackup by remember { mutableStateOf<RootfsBackupInfo?>(null) }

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

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri ->
        val bk = pendingExportBackup
        pendingExportBackup = null
        if (uri != null && bk != null) {
            viewModel.exportBackupToUri(activity, bk.file, uri)
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importBackupFromUri(activity, uri)
        }
    }

    val customMesaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importCustomMesaDriver(activity, uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SuiteColors.Bg)
            .statusBarsPadding(),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            when (activeTab) {
                SuiteHubTab.MACHINES -> MachinesScreen(
                    selectedTarget = selectedTarget,
                    installState = installState,
                    settings = settings,
                    hardwareInfo = hardwareInfo,
                    installedDistroIds = installedDistroIds,
                    privilegeTier = privilegeTier,
                    freeStorageBytes = storageStats.freeBytes,
                    mesaInstalled = mesaInstalled,
                    webHubActive = webHubUrl != null,
                    x11State = x11State,
                    desktopRunning = processState is SupervisedState.Running,
                    lastMessage = lastMessage,
                    onSelectTarget = { viewModel.selectBootTarget(it) },
                    onBootTarget = { target ->
                        viewModel.bootTarget(activity, target, terminalClient)
                    },
                    onQuickSelectDistro = { viewModel.quickSelectDistro(it) },
                    onQuickSelectDesktopEnv = { viewModel.quickSelectDesktopEnv(it) },
                    onToggleWebHub = { viewModel.toggleWebHub() },
                    onOpenApps = {
                        viewModel.refreshListeningPorts()
                        activeTab = SuiteHubTab.GET_OS
                    },
                    onOpenSetup = {
                        viewModel.refreshSystemInfo(scanStorage = false)
                        viewModel.refreshShizukuAndPhantom()
                        activeTab = SuiteHubTab.CONFIG
                    },
                    onReturnDesktop = { viewModel.returnToDesktopScreen() },
                    onStopSession = { viewModel.stopDesktopSession() },
                    onDismissMessage = { viewModel.clearMessage() },
                )

                SuiteHubTab.GET_OS -> GetOsScreen(
                    settings = settings,
                    installState = installState,
                    installedDistroIds = installedDistroIds,
                    installedPackageIds = installedPackageIds,
                    listeningPorts = listeningPorts,
                    toolTaskRunning = toolTaskRunning,
                    toolTaskLog = toolTaskLog,
                    webHubUrl = webHubUrl,
                    webHubPin = webHubPin,
                    onQuickSelectDistro = { viewModel.quickSelectDistro(it) },
                    onQuickSelectDesktopEnv = { viewModel.quickSelectDesktopEnv(it) },
                    onImportCustomRootfs = { customRootfsLauncher.launch(arrayOf("*/*")) },
                    onStartSshServer = { viewModel.installAndStartSsh(it) },
                    onStartCodeServer = { viewModel.startCodeServer(it) },
                    onInstallSoftwarePackage = { pkg, s -> viewModel.installSoftwarePackage(pkg, s) },
                    onRefreshPorts = { viewModel.refreshListeningPorts() },
                    onToggleWebHub = { viewModel.toggleWebHub() },
                )

                SuiteHubTab.CONFIG -> ConfigScreen(
                    settings = settings,
                    installState = installState,
                    hardwareInfo = hardwareInfo,
                    storageStats = storageStats,
                    storageScanning = storageScanning,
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
                    installedDistroIds = installedDistroIds,
                    latestBackupPath = latestBackupPath,
                    backupsList = backupsList,
                    homeFiles = homeFiles,
                    homeRelDir = homeRelDir,
                    onSaveSettings = { viewModel.saveSettings(it) },
                    onCleanCaches = { viewModel.cleanCaches() },
                    onDeleteRootfs = { viewModel.deleteAndResetDistro() },
                    onRefreshStorage = { viewModel.refreshStorageStats() },
                    onBackupRootfs = { viewModel.backupActiveDistro() },
                    onRestoreBackup = { viewModel.restoreLatestBackup() },
                    onRestoreBackupFile = { bk -> viewModel.restoreBackupFile(bk.file) },
                    onDeleteBackupFile = { bk -> viewModel.deleteBackupFile(bk.file) },
                    onExportBackupFile = { bk ->
                        pendingExportBackup = bk
                        backupExportLauncher.launch(bk.name)
                    },
                    onImportBackupFile = { backupImportLauncher.launch(arrayOf("*/*")) },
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
                    onImportCustomMesaDriver = { customMesaLauncher.launch(arrayOf("*/*")) },
                    onResetMesaDriver = { viewModel.resetMesaDriverToBundled() },
                    onInstallAudioTools = { viewModel.installAudioTools(it) },
                    onInstallVietnameseFonts = { viewModel.installVietnameseFontsAndLocale(it) },
                    onToggleHeadless = { viewModel.toggleHeadlessSession(activity, it) },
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
        }

        SuiteBottomNav(
            activeTab = activeTab,
            machinesLabel = stringResource(R.string.tab_machines),
            getOsLabel = stringResource(R.string.tab_get_os),
            configLabel = stringResource(R.string.tab_config),
            onSelect = { tab ->
                activeTab = tab
                if (tab == SuiteHubTab.CONFIG) {
                    viewModel.refreshSystemInfo(scanStorage = false)
                    viewModel.refreshShizukuAndPhantom()
                }
            },
            modifier = Modifier
                .background(SuiteColors.NavBg)
                .navigationBarsPadding(),
        )
    }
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
    BackHandler { viewModel.showMachinesScreen() }
    val x11State by viewModel.x11State.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val desktopStatus by viewModel.desktopStatus.collectAsState()
    val desktopToast by viewModel.desktopToast.collectAsState()
    val isAudioMuted by viewModel.isAudioMuted.collectAsState()
    val externalDisplay by viewModel.externalDisplay.collectAsState()
    val webStreamActive by viewModel.webStreamActive.collectAsState()
    val memoryPressureWarning by viewModel.memoryPressureWarning.collectAsState()

    DesktopScreen(
        x11Controller = viewModel.x11Controller,
        externalDisplayDetector = viewModel.externalDisplayDetector,
        externalDisplay = externalDisplay,
        x11State = x11State,
        settings = settings,
        statusMessage = desktopStatus,
        toastMessage = desktopToast,
        isAudioMuted = isAudioMuted,
        webStreamActive = webStreamActive,
        memoryPressureWarning = memoryPressureWarning,
        onMemoryPressureSample = { pressure -> viewModel.reportMemoryPressure(pressure) },
        onTrimBackgroundMemory = { viewModel.trimBackgroundLinuxProcesses() },
        onDismissMemoryPressureWarning = { viewModel.dismissMemoryPressureWarning() },
        onStopWebStream = { viewModel.stopWebDesktopStream() },
        onTogglePointerMode = { viewModel.togglePointerMode() },
        onToggleMute = { viewModel.toggleAudioMute() },
        onToggleStatsOverlay = { viewModel.toggleStatsOverlay() },
        onToggleExternalDisplay = { viewModel.toggleExternalDisplay() },
        onOpenTerminal = { viewModel.openTerminal(terminalClient) },
        onBackHome = { viewModel.showMachinesScreen() },
        onStopSession = { viewModel.stopDesktopSession() },
    )
}
