// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import dev.kryvanta.koreon.display.ExternalDisplayDetector
import dev.kryvanta.koreon.display.ExternalDisplayInfo
import dev.kryvanta.koreon.display.X11SessionController
import dev.kryvanta.koreon.display.X11State
import dev.kryvanta.koreon.gpu.EffectiveGpuConfig
import dev.kryvanta.koreon.runtime.DistroCatalog
import dev.kryvanta.koreon.session.AudioStreamClient
import dev.kryvanta.koreon.session.KoreonSessionService
import dev.kryvanta.koreon.session.ProcessSupervisor
import dev.kryvanta.koreon.session.SupervisedState
import dev.kryvanta.koreon.session.shizuku.PhantomProcessHelper
import dev.kryvanta.koreon.session.shizuku.PhantomProcessStatus
import dev.kryvanta.koreon.session.shizuku.PrivilegeTier
import dev.kryvanta.koreon.session.shizuku.RootPrivilegeHelper
import dev.kryvanta.koreon.session.shizuku.ShizukuManager
import dev.kryvanta.koreon.session.shizuku.ShizukuState
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

enum class LunixisScreen {
    BOOT_MANAGER,
    UEFI_SETUP,
    BOOT_PROGRESS,
    TERMINAL,
    DESKTOP,
}

enum class BootStepStatus {
    PENDING,
    ACTIVE,
    DONE,
    ERROR,
}

data class BootStepItem(
    val id: String,
    val label: String,
    val status: BootStepStatus = BootStepStatus.PENDING,
)

data class BootProgressState(
    val target: BootTarget = BootTarget.DESKTOP_XFCE,
    val steps: List<BootStepItem> = emptyList(),
    val progressFraction: Float = 0f,
    val statusDetail: String = "",
    val recentLogs: List<String> = emptyList(),
    val elapsedSeconds: Int = 0,
    val errorMessage: String? = null,
)

data class TerminalTab(
    val id: Int,
    val title: String,
    val session: TerminalSession,
)

class LunixisViewModel(application: Application) : AndroidViewModel(application) {

    val prootEnv = PRootEnvironment(application)
    val distroRepo = DistroRepository(prootEnv)
    private val settingsStore = LunixisSettingsStore(application)
    val x11Controller = X11SessionController(application)
    val externalDisplayDetector = ExternalDisplayDetector(application)
    val desktopSupervisor = ProcessSupervisor()
    val audioClient = AudioStreamClient(port = 4714)

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<LunixisSettings> = _settings.asStateFlow()

    private val _selectedTarget = MutableStateFlow(_settings.value.effectiveBootTarget())
    val selectedTarget: StateFlow<BootTarget> = _selectedTarget.asStateFlow()

    private val _installState = MutableStateFlow(distroRepo.currentState())
    val installState: StateFlow<InstallState> = _installState.asStateFlow()

    private val _installedDistroIds = MutableStateFlow(distroRepo.listInstalledDistroIds())
    val installedDistroIds: StateFlow<Set<String>> = _installedDistroIds.asStateFlow()

    private val _externalDisplay = MutableStateFlow<ExternalDisplayInfo?>(null)
    val externalDisplay: StateFlow<ExternalDisplayInfo?> = _externalDisplay.asStateFlow()

    private val _latestBackupPath = MutableStateFlow(distroRepo.latestBackupFile()?.absolutePath)
    val latestBackupPath: StateFlow<String?> = _latestBackupPath.asStateFlow()

    private val _activeScreen = MutableStateFlow(LunixisScreen.BOOT_MANAGER)
    val activeScreen: StateFlow<LunixisScreen> = _activeScreen.asStateFlow()

    private val _hardwareInfo = MutableStateFlow(DeviceProbe.readHardwareInfo(application))
    val hardwareInfo: StateFlow<DeviceHardwareInfo> = _hardwareInfo.asStateFlow()

    private val _storageStats = MutableStateFlow(DeviceProbe.readFastStorageStats(prootEnv))
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _storageScanning = MutableStateFlow(false)
    val storageScanning: StateFlow<Boolean> = _storageScanning.asStateFlow()

    private val _bootProgress = MutableStateFlow(BootProgressState())
    val bootProgress: StateFlow<BootProgressState> = _bootProgress.asStateFlow()

    private val _desktopStatus = MutableStateFlow<String?>(null)
    val desktopStatus: StateFlow<String?> = _desktopStatus.asStateFlow()

    private val _lastMessage = MutableStateFlow<String?>(null)
    val lastMessage: StateFlow<String?> = _lastMessage.asStateFlow()

    private val _mesaInstalled = MutableStateFlow(prootEnv.isMesaInstalled())
    val mesaInstalled: StateFlow<Boolean> = _mesaInstalled.asStateFlow()

    private val _phantomStatus = MutableStateFlow<PhantomProcessStatus?>(null)
    val phantomStatus: StateFlow<PhantomProcessStatus?> = _phantomStatus.asStateFlow()

    private val _gpuDiagRunning = MutableStateFlow(false)
    val gpuDiagRunning: StateFlow<Boolean> = _gpuDiagRunning.asStateFlow()

    private val _gpuDiagOutput = MutableStateFlow<String?>(null)
    val gpuDiagOutput: StateFlow<String?> = _gpuDiagOutput.asStateFlow()

    private val _toolTaskRunning = MutableStateFlow(false)
    val toolTaskRunning: StateFlow<Boolean> = _toolTaskRunning.asStateFlow()

    private val _toolTaskLog = MutableStateFlow<String?>(null)
    val toolTaskLog: StateFlow<String?> = _toolTaskLog.asStateFlow()

    private val _headlessRunning = MutableStateFlow(false)
    val headlessRunning: StateFlow<Boolean> = _headlessRunning.asStateFlow()

    val isAudioMuted: StateFlow<Boolean> = audioClient.isMuted
    val isAudioConnected: StateFlow<Boolean> = audioClient.isConnected
    val shizukuState: StateFlow<ShizukuState> = ShizukuManager.state
    private val _privilegeTier = MutableStateFlow(PrivilegeTier.NONE)
    val privilegeTier: StateFlow<PrivilegeTier> = _privilegeTier.asStateFlow()
    val x11State: StateFlow<X11State> = x11Controller.state
    val processState: StateFlow<SupervisedState> = desktopSupervisor.state

    private val _terminalTabs = MutableStateFlow<List<TerminalTab>>(emptyList())
    val terminalTabs: StateFlow<List<TerminalTab>> = _terminalTabs.asStateFlow()

    private val _activeTerminalTabId = MutableStateFlow<Int?>(null)
    val activeTerminalTabId: StateFlow<Int?> = _activeTerminalTabId.asStateFlow()

    val terminalSession: TerminalSession?
        get() = _terminalTabs.value.firstOrNull { it.id == _activeTerminalTabId.value }?.session
            ?: _terminalTabs.value.lastOrNull()?.session

    private var nextTerminalTabId = 1

    private var bootJob: Job? = null
    private var timerJob: Job? = null
    private var refreshJob: Job? = null
    private var storageScanJob: Job? = null
    private var openTerminalJob: Job? = null
    private val cancelBoot = AtomicBoolean(false)
    private val stoppingSession = AtomicBoolean(false)
    private var activeDesktopTarget: BootTarget? = null

    init {
        distroRepo.selectDistro(_settings.value.selectedDistroId)
        KoreonSessionService.onStopRequested = {
            stopDesktopSession()
        }
        viewModelScope.launch {
            externalDisplayDetector.externalDisplays().collect { info ->
                _externalDisplay.value = info
            }
        }
    }

    fun selectBootTarget(target: BootTarget) {
        _selectedTarget.value = target
    }

    fun refreshSystemInfo(scanStorage: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch(Dispatchers.IO) {
            if (bootJob?.isActive != true) {
                distroRepo.selectDistro(_settings.value.selectedDistroId)
                _installState.value = distroRepo.currentState()
                _installedDistroIds.value = distroRepo.listInstalledDistroIds()
                _latestBackupPath.value = distroRepo.latestBackupFile()?.absolutePath
                _mesaInstalled.value = prootEnv.isMesaInstalled()
            }
            _hardwareInfo.value = DeviceProbe.readHardwareInfo(getApplication())
        }
        ShizukuManager.refresh()
        refreshPrivilegeTierAsync()
        if (scanStorage) {
            refreshStorageStats()
        }
    }

    fun refreshStorageStats() {
        storageScanJob?.cancel()
        _storageScanning.value = true
        lateinit var job: Job
        job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                val stats = DeviceProbe.readStorageStats(prootEnv, isCancelled = { !isActive })
                if (isActive) {
                    _storageStats.value = stats
                }
            } finally {
                if (storageScanJob === job) {
                    _storageScanning.value = false
                }
            }
        }
        storageScanJob = job
        job.start()
    }

    fun openUefiSetup() {
        refreshSystemInfo(scanStorage = false)
        refreshShizukuAndPhantom()
        _activeScreen.value = LunixisScreen.UEFI_SETUP
    }

    fun closeUefiSetup() {
        _activeScreen.value = LunixisScreen.BOOT_MANAGER
    }

    fun saveSettings(updated: LunixisSettings) {
        val distroChanged = updated.selectedDistroId != _settings.value.selectedDistroId
        settingsStore.save(updated)
        _settings.value = updated
        distroRepo.selectDistro(updated.selectedDistroId)
        if (distroChanged && bootJob?.isActive != true) {
            _installState.value = distroRepo.currentState()
            _installedDistroIds.value = distroRepo.listInstalledDistroIds()
            _latestBackupPath.value = distroRepo.latestBackupFile()?.absolutePath
            _mesaInstalled.value = prootEnv.isMesaInstalled()
        }
        if (updated.defaultBootPolicy != DefaultBootPolicy.LAST_USED) {
            _selectedTarget.value = updated.effectiveBootTarget()
        }
    }

    fun resetRecommendedSettings(): LunixisSettings {
        val recommended = LunixisSettings.recommended().copy(lastBootTarget = _settings.value.lastBootTarget)
        saveSettings(recommended)
        return recommended
    }

    fun clearMessage() {
        _lastMessage.value = null
    }

    fun cleanCaches() {
        viewModelScope.launch {
            val freed = distroRepo.cleanCaches()
            refreshSystemInfo(scanStorage = true)
            _lastMessage.value = "Đã dọn cache (${DeviceProbe.formatBytes(freed)})"
        }
    }

    fun deleteAndResetDistro() {
        if (bootJob?.isActive == true) return
        stopDesktopSession()
        closeAllTerminalTabs()
        viewModelScope.launch {
            _installState.value = distroRepo.deleteRootfs()
            refreshSystemInfo(scanStorage = true)
            _lastMessage.value = "Đã xóa ${prootEnv.activeDistro.displayName} rootfs"
        }
    }

    fun bootTarget(
        context: Context,
        target: BootTarget,
        terminalClient: TerminalSessionClient,
    ) {
        if (bootJob?.isActive == true) return
        _selectedTarget.value = target
        val updatedSettings = _settings.value.copy(lastBootTarget = target)
        saveSettings(updatedSettings)

        if (target == BootTarget.TERMINAL && _installState.value is InstallState.Ready) {
            openTerminal(terminalClient)
            return
        }

        if (target == BootTarget.DESKTOP_XFCE &&
            desktopSupervisor.isRunning() &&
            x11Controller.state.value is X11State.Running
        ) {
            if (activeDesktopTarget == target) {
                _activeScreen.value = LunixisScreen.DESKTOP
                return
            }
            stopDesktopSession()
        } else if (target == BootTarget.DESKTOP_XFCE &&
            activeDesktopTarget != target &&
            (desktopSupervisor.isRunning() || x11Controller.state.value is X11State.Running)
        ) {
            stopDesktopSession()
        }

        cancelBoot.set(false)
        val isTerminal = target == BootTarget.TERMINAL
        val initialSteps = if (isTerminal) {
            listOf(
                BootStepItem("rootfs", context.getString(R.string.step_rootfs)),
                BootStepItem("launch", context.getString(R.string.step_open_terminal)),
            )
        } else {
            listOf(
                BootStepItem("rootfs", context.getString(R.string.step_rootfs)),
                BootStepItem("pkgs", context.getString(R.string.step_pkgs_xfce)),
                BootStepItem("x11", context.getString(R.string.step_x11)),
                BootStepItem("launch", context.getString(R.string.step_launch_desktop)),
            )
        }

        _bootProgress.value = BootProgressState(
            target = target,
            steps = initialSteps,
            progressFraction = 0.05f,
            statusDetail = context.getString(R.string.step_preparing),
        )
        _activeScreen.value = LunixisScreen.BOOT_PROGRESS

        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                _bootProgress.update { current ->
                    current.copy(elapsedSeconds = current.elapsedSeconds + 1)
                }
            }
        }

        bootJob = viewModelScope.launch {
            try {
                // Step 1: Linux ARM64 rootfs
                distroRepo.selectDistro(updatedSettings.selectedDistroId)
                val activeEntry = prootEnv.activeDistro
                updateStep("rootfs", BootStepStatus.ACTIVE, 0.1f, context.getString(R.string.step_checking_rootfs))
                val isRootfsReady = withContext(Dispatchers.IO) { distroRepo.currentState() is InstallState.Ready }
                if (!isRootfsReady) {
                    var lastProgressEmitNs = 0L
                    val installResult = distroRepo.installRootfs(cancelled = cancelBoot) { st ->
                        _installState.value = st
                        val now = System.nanoTime()
                        when (st) {
                            is InstallState.Downloading -> {
                                if (now - lastProgressEmitNs >= PROGRESS_EMIT_INTERVAL_NS) {
                                    lastProgressEmitNs = now
                                    val mb = String.format("%.1f MB", st.downloadedBytes / (1024.0 * 1024.0))
                                    val frac = st.totalBytes?.let {
                                        0.05f + 0.25f * (st.downloadedBytes.toFloat() / it.toFloat()).coerceIn(0f, 1f)
                                    } ?: 0.15f
                                    updateStep("rootfs", BootStepStatus.ACTIVE, frac, "${activeEntry.displayName}: $mb")
                                }
                            }
                            is InstallState.Verifying -> {
                                lastProgressEmitNs = now
                                updateStep("rootfs", BootStepStatus.ACTIVE, 0.32f, context.getString(R.string.status_verifying))
                            }
                            is InstallState.Extracting -> {
                                if (now - lastProgressEmitNs >= PROGRESS_EMIT_INTERVAL_NS) {
                                    lastProgressEmitNs = now
                                    updateStep("rootfs", BootStepStatus.ACTIVE, 0.36f, context.getString(R.string.status_extracting, st.entries))
                                }
                            }
                            else -> Unit
                        }
                    }
                    if (installResult.isFailure) {
                        throw installResult.exceptionOrNull() ?: IllegalStateException("Rootfs install failed")
                    }
                    withContext(Dispatchers.IO) { prootEnv.prepareRootfs(updatedSettings) }
                } else {
                    withContext(Dispatchers.IO) { prootEnv.prepareRootfs(updatedSettings) }
                }
                _mesaInstalled.value = withContext(Dispatchers.IO) { prootEnv.isMesaInstalled() }
                updateStep("rootfs", BootStepStatus.DONE, if (isTerminal) 0.7f else 0.4f, activeEntry.displayName)

                if (isTerminal) {
                    updateStep("launch", BootStepStatus.DONE, 1.0f, "bash")
                    timerJob?.cancel()
                    openTerminal(terminalClient)
                    refreshSystemInfo(scanStorage = false)
                    return@launch
                }

                // Step 2: Desktop packages
                val needsInstall = withContext(Dispatchers.IO) {
                    !distroRepo.isTargetInstalled(target)
                }
                if (needsInstall) {
                    updateStep("pkgs", BootStepStatus.ACTIVE, 0.45f, "apt-get update & install...")
                    val installCmd = prootEnv.installXfceCommand(updatedSettings)
                    val logTail = ArrayDeque<String>(MAX_BOOT_LOG_LINES)
                    var lastLogEmitNs = 0L
                    val (exitCode, logs) = desktopSupervisor.runAndStream(
                        command = installCmd,
                        environment = prootEnv.hostEnvironmentMap(updatedSettings),
                        workingDir = prootEnv.filesRoot,
                        cancelled = cancelBoot,
                    ) { line ->
                        if (logTail.size >= MAX_BOOT_LOG_LINES) logTail.removeFirst()
                        logTail.addLast(line)
                        val now = System.nanoTime()
                        if (now - lastLogEmitNs >= PROGRESS_EMIT_INTERVAL_NS) {
                            lastLogEmitNs = now
                            val snapshot = logTail.toList()
                            _bootProgress.update { current ->
                                current.copy(
                                    statusDetail = line.take(96),
                                    recentLogs = snapshot,
                                )
                            }
                        }
                    }
                    val finalTail = logTail.toList()
                    _bootProgress.update { current ->
                        current.copy(
                            statusDetail = finalTail.lastOrNull()?.take(96) ?: current.statusDetail,
                            recentLogs = finalTail,
                        )
                    }
                    val targetInstalled = withContext(Dispatchers.IO) { distroRepo.isTargetInstalled(target) }
                    if (exitCode != 0 || !targetInstalled) {
                        val msg = "apt-get exit=$exitCode"
                        _bootProgress.update { current -> current.copy(recentLogs = logs.takeLast(MAX_BOOT_LOG_LINES)) }
                        throw IllegalStateException(msg)
                    }
                }
                updateStep("pkgs", BootStepStatus.DONE, 0.75f, "Packages ready")

                // Step 3: Embedded X11 server (Xlorie)
                updateStep("x11", BootStepStatus.ACTIVE, 0.82f, "Xlorie :0")
                KoreonSessionService.start(
                    context = context,
                    title = context.getString(R.string.app_name),
                    subtitle = context.getString(R.string.session_running),
                )
                val x11Started = x11Controller.startServer(
                    sharedTmpDir = prootEnv.sharedTmpDir,
                    xkbConfigRoot = java.io.File(prootEnv.rootfsDir, "usr/share/X11/xkb"),
                )
                if (x11Started.isFailure) {
                    throw x11Started.exceptionOrNull() ?: IllegalStateException("Xlorie failed")
                }
                updateStep("x11", BootStepStatus.DONE, 0.92f, "X11 :0 connected")

                // Step 4: Launch Desktop session
                updateStep("launch", BootStepStatus.ACTIVE, 0.96f, "Starting window manager...")
                val startCmd = prootEnv.startXfceCommand(updatedSettings)
                if (updatedSettings.audioEnabled) {
                    audioClient.start()
                } else {
                    audioClient.stop()
                }
                desktopSupervisor.start(
                    label = "XFCE4",
                    command = startCmd,
                    environment = prootEnv.hostEnvironmentMap(updatedSettings),
                    workingDir = prootEnv.filesRoot,
                ) { code, killedByOs ->
                    activeDesktopTarget = null
                    _desktopStatus.value = if (killedByOs) {
                        "Desktop stopped by OS (exit=$code - check Phantom Process Killer / RAM)"
                    } else {
                        "Desktop exited ($code)"
                    }
                }
                activeDesktopTarget = target
                updateStep("launch", BootStepStatus.DONE, 1.0f, "Desktop running")
                _desktopStatus.value = null
                timerJob?.cancel()
                refreshSystemInfo(scanStorage = false)
                _activeScreen.value = LunixisScreen.DESKTOP
            } catch (ce: CancellationException) {
                timerJob?.cancel()
                throw ce
            } catch (t: Throwable) {
                timerJob?.cancel()
                val errMsg = t.message ?: t.javaClass.simpleName
                _bootProgress.update { current ->
                    val failedSteps = current.steps.map { step ->
                        if (step.status == BootStepStatus.ACTIVE) step.copy(status = BootStepStatus.ERROR) else step
                    }
                    current.copy(
                        steps = failedSteps,
                        errorMessage = errMsg,
                        statusDetail = errMsg,
                    )
                }
                refreshSystemInfo(scanStorage = false)
            }
        }
    }

    fun cancelBootProgress() {
        cancelBoot.set(true)
        bootJob?.cancel()
        timerJob?.cancel()
        _activeScreen.value = LunixisScreen.BOOT_MANAGER
        refreshSystemInfo(scanStorage = false)
    }

    private fun updateStep(id: String, status: BootStepStatus, fraction: Float, detail: String) {
        _bootProgress.update { current ->
            val updated = current.steps.map { step ->
                if (step.id == id) step.copy(status = status) else step
            }
            current.copy(
                steps = updated,
                progressFraction = fraction,
                statusDetail = detail,
            )
        }
    }

    fun openTerminal(client: TerminalSessionClient) {
        val currentActive = _terminalTabs.value.firstOrNull { it.id == _activeTerminalTabId.value }
        if (currentActive != null && currentActive.session.isRunning) {
            currentActive.session.updateTerminalSessionClient(client)
            _activeScreen.value = LunixisScreen.TERMINAL
            return
        }
        addTerminalTab(client)
    }

    fun addTerminalTab(client: TerminalSessionClient) {
        if (openTerminalJob?.isActive == true) return
        val currentSettings = _settings.value
        openTerminalJob = viewModelScope.launch {
            distroRepo.selectDistro(currentSettings.selectedDistroId)
            withContext(Dispatchers.IO) { prootEnv.prepareRootfs(currentSettings) }
            _mesaInstalled.value = withContext(Dispatchers.IO) { prootEnv.isMesaInstalled() }
            val cmdArgs = prootEnv.shellCommand(currentSettings)
            val envArray = prootEnv.hostEnvironmentArray(currentSettings)
            val executablePath = cmdArgs.firstOrNull() ?: prootEnv.prootBinary.absolutePath
            val nextSession = TerminalSession(
                executablePath,
                prootEnv.filesRoot.absolutePath,
                cmdArgs.toTypedArray(),
                envArray,
                4000,
                client,
            )
            val tabId = nextTerminalTabId++
            val tab = TerminalTab(id = tabId, title = "#$tabId", session = nextSession)
            _terminalTabs.update { it.filter { t -> t.session.isRunning } + tab }
            _activeTerminalTabId.value = tabId
            _activeScreen.value = LunixisScreen.TERMINAL
        }
    }

    fun selectTerminalTab(tabId: Int) {
        if (_terminalTabs.value.any { it.id == tabId }) {
            _activeTerminalTabId.value = tabId
        }
    }

    fun closeTerminalTab(tabId: Int) {
        val target = _terminalTabs.value.firstOrNull { it.id == tabId } ?: return
        target.session.finishIfRunning()
        val remaining = _terminalTabs.value.filterNot { it.id == tabId }
        _terminalTabs.value = remaining
        if (_activeTerminalTabId.value == tabId) {
            _activeTerminalTabId.value = remaining.lastOrNull()?.id
        }
        if (remaining.isEmpty() && _activeScreen.value == LunixisScreen.TERMINAL) {
            closeTerminalScreen()
        }
    }

    fun onTerminalSessionExited(session: TerminalSession) {
        val tab = _terminalTabs.value.firstOrNull { it.session === session } ?: return
        val remaining = _terminalTabs.value.filterNot { it.id == tab.id }
        _terminalTabs.value = remaining
        if (_activeTerminalTabId.value == tab.id) {
            _activeTerminalTabId.value = remaining.lastOrNull()?.id
        }
        if (remaining.isEmpty() && _activeScreen.value == LunixisScreen.TERMINAL) {
            closeTerminalScreen()
        }
    }

    private fun closeAllTerminalTabs() {
        for (tab in _terminalTabs.value) {
            tab.session.finishIfRunning()
        }
        _terminalTabs.value = emptyList()
        _activeTerminalTabId.value = null
    }

    fun closeTerminalScreen() {
        refreshSystemInfo(scanStorage = false)
        _activeScreen.value = LunixisScreen.BOOT_MANAGER
    }

    fun returnToDesktopScreen() {
        _activeScreen.value = LunixisScreen.DESKTOP
    }

    fun showBootManagerScreen() {
        refreshSystemInfo(scanStorage = false)
        _activeScreen.value = LunixisScreen.BOOT_MANAGER
    }

    fun togglePointerMode() {
        val next = when (_settings.value.pointerMode) {
            dev.kryvanta.koreon.input.PointerMode.TOUCHPAD -> dev.kryvanta.koreon.input.PointerMode.DIRECT_TOUCH
            dev.kryvanta.koreon.input.PointerMode.DIRECT_TOUCH -> dev.kryvanta.koreon.input.PointerMode.TOUCHPAD
        }
        saveSettings(_settings.value.copy(pointerMode = next))
    }

    fun stopDesktopSession() {
        if (!stoppingSession.compareAndSet(false, true)) return
        try {
            audioClient.stop()
            desktopSupervisor.stop()
            x11Controller.stopServer()
            KoreonSessionService.stop(getApplication())
            activeDesktopTarget = null
            _headlessRunning.value = false
            _desktopStatus.value = null
            if (_activeScreen.value == LunixisScreen.DESKTOP) {
                _activeScreen.value = LunixisScreen.BOOT_MANAGER
            }
            refreshSystemInfo(scanStorage = false)
        } finally {
            stoppingSession.set(false)
        }
    }

    fun toggleAudioMute() {
        audioClient.setMuted(!audioClient.isMuted.value)
    }

    fun toggleStatsOverlay() {
        saveSettings(_settings.value.copy(showStatsOverlay = !_settings.value.showStatsOverlay))
    }

    fun toggleExternalDisplay() {
        saveSettings(_settings.value.copy(externalDisplayEnabled = !_settings.value.externalDisplayEnabled))
    }

    fun effectiveGpuConfig(settings: LunixisSettings = _settings.value): EffectiveGpuConfig =
        prootEnv.effectiveGpuConfig(settings)

    private fun refreshPrivilegeTierAsync(forceRoot: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val tier = RootPrivilegeHelper.currentTier(forceRootRefresh = forceRoot)
            _privilegeTier.value = tier
            if (tier != PrivilegeTier.NONE) {
                PhantomProcessHelper.queryStatus().onSuccess { _phantomStatus.value = it }
            }
        }
    }

    fun refreshShizukuAndPhantom() {
        ShizukuManager.refresh()
        refreshPrivilegeTierAsync(forceRoot = true)
    }

    fun requestShizukuPermission() {
        ShizukuManager.requestPermission()
    }

    fun disablePhantomProcessKiller() {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            val res = PhantomProcessHelper.disablePhantomKiller()
            res.onSuccess {
                _phantomStatus.value = it
                val tier = RootPrivilegeHelper.currentTier()
                val label = when (tier) {
                    PrivilegeTier.ROOT -> "Root"
                    PrivilegeTier.SHIZUKU -> "Shizuku"
                    PrivilegeTier.NONE -> "ADB"
                }
                _lastMessage.value = "Đã tắt Phantom Process Killer qua $label"
            }.onFailure { err ->
                _lastMessage.value = "Lỗi đặc quyền: ${err.message}"
            }
            _toolTaskRunning.value = false
        }
    }

    fun installGpuTools(settings: LunixisSettings = _settings.value) {
        runRootfsToolTask(
            settings = settings,
            startLog = "Đang chuẩn bị ${prootEnv.activeDistro.displayName} và cài vulkan-tools + mesa-utils...",
        ) {
            _mesaInstalled.value = withContext(Dispatchers.IO) { prootEnv.isMesaInstalled() }
            streamToolCommand(
                command = prootEnv.installGpuToolsCommand(settings),
                settings = settings,
                successMessage = "Đã cài xong công cụ GPU (vulkan-tools, mesa-utils).",
                failurePrefix = "apt-get kết thúc với mã",
            )
        }
    }

    fun installAudioTools(settings: LunixisSettings = _settings.value) {
        runRootfsToolTask(
            settings = settings,
            startLog = "Đang cài PulseAudio trong ${prootEnv.activeDistro.displayName}...",
        ) {
            streamToolCommand(
                command = prootEnv.installAudioToolsCommand(settings),
                settings = settings,
                successMessage = "Đã cài xong PulseAudio (module-simple-protocol-tcp).",
                failurePrefix = "apt-get kết thúc với mã",
            )
        }
    }

    fun installVietnameseFontsAndLocale(settings: LunixisSettings = _settings.value) {
        runRootfsToolTask(
            settings = settings,
            startLog = "Đang cài font tiếng Việt, locale vi_VN.UTF-8 và bộ gõ fcitx5-unikey...",
        ) {
            streamToolCommand(
                command = prootEnv.installVietnameseFontsCommand(settings),
                settings = settings,
                successMessage = "Đã cài xong font tiếng Việt + locale vi_VN.UTF-8 + Unikey.",
                failurePrefix = "Cài font/locale kết thúc với mã",
            )
        }
    }

    fun installAndStartSsh(settings: LunixisSettings = _settings.value) {
        runRootfsToolTask(
            settings = settings,
            startLog = "Đang cài và khởi động OpenSSH server (127.0.0.1:2222)...",
        ) {
            val tail = ArrayDeque<String>(16)
            val (code, _) = desktopSupervisor.runAndStream(
                command = prootEnv.installAndStartSshCommand(settings),
                environment = prootEnv.hostEnvironmentMap(settings),
                workingDir = prootEnv.filesRoot,
            ) { line ->
                if (tail.size >= 16) tail.removeFirst()
                tail.addLast(line)
                _toolTaskLog.value = tail.joinToString("\n")
            }
            if (code == 0) {
                tail.lastOrNull { it.startsWith("SSH ready") }
                    ?: "SSH đang lắng nghe tại 127.0.0.1:2222 (dùng adb forward tcp:2222 tcp:2222)"
            } else {
                "SSH setup kết thúc với mã $code:\n" + tail.joinToString("\n")
            }
        }
    }

    private fun runRootfsToolTask(
        settings: LunixisSettings,
        startLog: String,
        block: suspend () -> String,
    ) {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _toolTaskLog.value = startLog
            try {
                val ready = withContext(Dispatchers.IO) { distroRepo.currentState() is InstallState.Ready }
                if (!ready) {
                    _toolTaskLog.value = "Chưa cài ${prootEnv.activeDistro.displayName}. Hãy boot một chế độ Linux trước."
                    return@launch
                }
                withContext(Dispatchers.IO) { prootEnv.prepareRootfs(settings) }
                _toolTaskLog.value = block()
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    private suspend fun streamToolCommand(
        command: List<String>,
        settings: LunixisSettings,
        successMessage: String,
        failurePrefix: String,
    ): String {
        val tail = ArrayDeque<String>(16)
        val (code, _) = desktopSupervisor.runAndStream(
            command = command,
            environment = prootEnv.hostEnvironmentMap(settings),
            workingDir = prootEnv.filesRoot,
        ) { line ->
            if (tail.size >= 16) tail.removeFirst()
            tail.addLast(line)
            _toolTaskLog.value = tail.joinToString("\n")
        }
        return if (code == 0) {
            successMessage
        } else {
            "$failurePrefix $code:\n" + tail.joinToString("\n")
        }
    }

    fun backupActiveDistro() {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Đang nén bản sao lưu ${prootEnv.activeDistro.displayName}..."
            try {
                val res = distroRepo.backupRootfs()
                res.onSuccess { file ->
                    _latestBackupPath.value = file.absolutePath
                    _lastMessage.value = "Đã sao lưu (${DeviceProbe.formatBytes(file.length())}): ${file.name}"
                }.onFailure { err ->
                    _lastMessage.value = "Sao lưu thất bại: ${err.message}"
                }
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun restoreLatestBackup() {
        if (_toolTaskRunning.value) return
        val archive = distroRepo.latestBackupFile()
        if (archive == null) {
            _lastMessage.value = "Chưa có bản sao lưu cho ${prootEnv.activeDistro.displayName}"
            return
        }
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Đang khôi phục từ ${archive.name}..."
            try {
                val res = distroRepo.restoreRootfs(archive)
                res.onSuccess { ready ->
                    _installState.value = ready
                    refreshSystemInfo(scanStorage = true)
                    _lastMessage.value = "Khôi phục thành công ${prootEnv.activeDistro.displayName}"
                }.onFailure { err ->
                    _lastMessage.value = "Khôi phục thất bại: ${err.message}"
                }
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun importCustomRootfs(context: Context, uri: Uri, settings: LunixisSettings = _settings.value) {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Đang nhập rootfs từ tệp đã chọn..."
            var tempArchive: File? = null
            try {
                tempArchive = withContext(Dispatchers.IO) {
                    val downloadsDir = File(prootEnv.filesRoot, "downloads").apply { mkdirs() }
                    val displayName = resolveOpenableDisplayName(context, uri) ?: "custom-rootfs.tar.gz"
                    val lower = displayName.lowercase()
                    val ext = when {
                        lower.endsWith(".tar.xz") -> ".tar.xz"
                        lower.endsWith(".txz") -> ".txz"
                        lower.endsWith(".tgz") -> ".tgz"
                        lower.endsWith(".tar.gz") -> ".tar.gz"
                        '.' in lower -> "." + lower.substringAfterLast('.')
                        else -> ".tar.gz"
                    }
                    val target = File(downloadsDir, "custom-import$ext")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    } ?: throw IllegalStateException("Không thể đọc tệp rootfs từ URI")
                    target
                }
                distroRepo.selectDistro(settings.selectedDistroId)
                val res = distroRepo.importCustomRootfsArchive(tempArchive)
                res.onSuccess { ready ->
                    _installState.value = ready
                    refreshSystemInfo(scanStorage = true)
                    _lastMessage.value = "Đã nhập rootfs vào ${prootEnv.activeDistro.displayName}"
                }.onFailure { err ->
                    _lastMessage.value = "Nhập rootfs thất bại: ${err.message}"
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _lastMessage.value = "Nhập rootfs lỗi: ${t.message}"
            } finally {
                tempArchive?.delete()
                _toolTaskRunning.value = false
            }
        }
    }

    fun toggleHeadlessSession(context: Context, settings: LunixisSettings = _settings.value) {
        if (_headlessRunning.value) {
            stopHeadlessSession()
            return
        }
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { distroRepo.currentState() is InstallState.Ready }
            if (!ready) {
                _lastMessage.value = "Chưa cài ${prootEnv.activeDistro.displayName}. Hãy boot Linux trước."
                return@launch
            }
            if (desktopSupervisor.isRunning() || x11Controller.state.value is X11State.Running) {
                stopDesktopSession()
            }
            withContext(Dispatchers.IO) { prootEnv.prepareRootfs(settings) }
            KoreonSessionService.start(
                context = context,
                title = "${prootEnv.activeDistro.displayName} (Headless)",
                subtitle = "Chạy nền không Xlorie",
            )
            desktopSupervisor.start(
                label = "Headless",
                command = prootEnv.startHeadlessCommand(settings),
                environment = prootEnv.hostEnvironmentMap(settings),
                workingDir = prootEnv.filesRoot,
            ) { code, _ ->
                _headlessRunning.value = false
                _toolTaskLog.value = "Phiên Headless đã dừng (exit=$code)"
            }
            _headlessRunning.value = true
            _toolTaskLog.value = "Phiên Headless đang chạy nền (SSH cổng 2222 nếu đã cài openssh-server)."
        }
    }

    fun stopHeadlessSession() {
        desktopSupervisor.stop()
        KoreonSessionService.stop(getApplication())
        _headlessRunning.value = false
    }

    private fun resolveOpenableDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    fun runGpuDiagnostics(settings: LunixisSettings = _settings.value) {
        if (_gpuDiagRunning.value) return
        viewModelScope.launch {
            _gpuDiagRunning.value = true
            var startedTempX11 = false
            try {
                val ready = withContext(Dispatchers.IO) { distroRepo.currentState() is InstallState.Ready }
                if (!ready) {
                    _gpuDiagOutput.value = "Chưa cài Ubuntu 24.04 rootfs. Hãy khởi động Linux trước rồi chạy kiểm tra."
                    return@launch
                }
                withContext(Dispatchers.IO) { prootEnv.prepareRootfs(settings) }
                val mesaOk = withContext(Dispatchers.IO) { prootEnv.isMesaInstalled() }
                _mesaInstalled.value = mesaOk

                val gpuCfg = prootEnv.effectiveGpuConfig(settings)
                if (x11Controller.state.value !is X11State.Running) {
                    val x11Res = x11Controller.startServer(
                        sharedTmpDir = prootEnv.sharedTmpDir,
                        xkbConfigRoot = java.io.File(prootEnv.rootfsDir, "usr/share/X11/xkb"),
                    )
                    startedTempX11 = x11Res.isSuccess
                }

                val (_, logs) = desktopSupervisor.runAndStream(
                    command = prootEnv.gpuDiagnosticCommand(settings),
                    environment = prootEnv.hostEnvironmentMap(settings),
                    workingDir = prootEnv.filesRoot,
                )
                _gpuDiagOutput.value = buildString {
                    appendLine("Driver: ${gpuCfg.summary} (${gpuCfg.resolvedMode.name})")
                    if (gpuCfg.warning != null) {
                        appendLine("Cảnh báo: ${gpuCfg.warning}")
                    }
                    append(logs.joinToString("\n"))
                }.trim()
            } finally {
                if (startedTempX11) {
                    x11Controller.stopServer()
                }
                _gpuDiagRunning.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        bootJob?.cancel()
        refreshJob?.cancel()
        storageScanJob?.cancel()
        openTerminalJob?.cancel()
        closeAllTerminalTabs()
        stopDesktopSession()
        desktopSupervisor.shutdown()
    }

    private companion object {
        const val PROGRESS_EMIT_INTERVAL_NS = 150_000_000L
        const val MAX_BOOT_LOG_LINES = 20
    }
}
