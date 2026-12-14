// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import dev.kryvanta.lunixis.display.ExternalDisplayDetector
import dev.kryvanta.lunixis.display.ExternalDisplayInfo
import dev.kryvanta.lunixis.display.X11SessionController
import dev.kryvanta.lunixis.display.X11State
import dev.kryvanta.lunixis.gpu.MesaDriverInstaller
import dev.kryvanta.lunixis.gpu.MesaDriverStatus
import dev.kryvanta.lunixis.runtime.assertNoActiveMountsUnder
import dev.kryvanta.lunixis.session.AudioStreamClient
import dev.kryvanta.lunixis.session.LunixisSessionService
import dev.kryvanta.lunixis.session.LinuxWebHubServer
import dev.kryvanta.lunixis.session.ListeningPort
import dev.kryvanta.lunixis.session.PortScanner
import dev.kryvanta.lunixis.session.ProcessSupervisor
import dev.kryvanta.lunixis.session.SupervisedState
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessHelper
import dev.kryvanta.lunixis.session.shizuku.PhantomProcessStatus
import dev.kryvanta.lunixis.session.shizuku.PrivilegeTier
import dev.kryvanta.lunixis.session.shizuku.RootPrivilegeHelper
import dev.kryvanta.lunixis.session.shizuku.ShizukuManager
import dev.kryvanta.lunixis.session.shizuku.ShizukuState
import java.io.BufferedOutputStream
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
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class LunixisScreen {
    MACHINES,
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

    private data class ActiveDesktopSession(
        val target: BootTarget,
        val distroId: String,
        val desktopEnv: DesktopEnvironment,
    )

    val prootEnv = PRootEnvironment(application)
    val distroRepo = DistroRepository(prootEnv)
    private val settingsStore = LunixisSettingsStore(application)
    val x11Controller = X11SessionController(application)
    val externalDisplayDetector = ExternalDisplayDetector(application)
    val desktopSupervisor = ProcessSupervisor()
    val audioClient = AudioStreamClient(port = 4714)

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<LunixisSettings> = _settings.asStateFlow()

    init {
        distroRepo.selectDistro(_settings.value.selectedDistroId)
    }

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

    private val _backupsList = MutableStateFlow(distroRepo.listBackups())
    val backupsList: StateFlow<List<RootfsBackupInfo>> = _backupsList.asStateFlow()

    private val _activeScreen = MutableStateFlow(LunixisScreen.MACHINES)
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

    private val _mesaDriverStatus = MutableStateFlow(MesaDriverInstaller.driverStatus(prootEnv.rootfsDir))
    val mesaDriverStatus: StateFlow<MesaDriverStatus> = _mesaDriverStatus.asStateFlow()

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

    private val _listeningPorts = MutableStateFlow<List<ListeningPort>>(emptyList())
    val listeningPorts: StateFlow<List<ListeningPort>> = _listeningPorts.asStateFlow()

    private val _homeFiles = MutableStateFlow<List<LinuxFileEntry>>(emptyList())
    val homeFiles: StateFlow<List<LinuxFileEntry>> = _homeFiles.asStateFlow()

    private val _homeRelDir = MutableStateFlow("")
    val homeRelDir: StateFlow<String> = _homeRelDir.asStateFlow()

    private val _installedPackageIds = MutableStateFlow<Set<String>>(emptySet())
    val installedPackageIds: StateFlow<Set<String>> = _installedPackageIds.asStateFlow()

    private val _webHubUrl = MutableStateFlow<String?>(null)
    val webHubUrl: StateFlow<String?> = _webHubUrl.asStateFlow()

    private val _webHubPin = MutableStateFlow<String?>(null)
    val webHubPin: StateFlow<String?> = _webHubPin.asStateFlow()

    private val _memoryPressureWarning = MutableStateFlow<String?>(null)
    val memoryPressureWarning: StateFlow<String?> = _memoryPressureWarning.asStateFlow()

    private val _desktopToast = MutableStateFlow<String?>(null)
    val desktopToast: StateFlow<String?> = _desktopToast.asStateFlow()

    private var webHubServer: LinuxWebHubServer? = null
    private val mdnsAdvertiser = MdnsAdvertiser(application)

    val isAudioMuted: StateFlow<Boolean> = audioClient.isMuted
    val shizukuState: StateFlow<ShizukuState> = ShizukuManager.state
    private val _privilegeTier = MutableStateFlow(PrivilegeTier.NONE)
    val privilegeTier: StateFlow<PrivilegeTier> = _privilegeTier.asStateFlow()
    val x11State: StateFlow<X11State> = x11Controller.state
    val webStreamActive: StateFlow<Boolean> = x11Controller.webStreamActive
    val processState: StateFlow<SupervisedState> = desktopSupervisor.state

    private val _terminalTabs = MutableStateFlow<List<TerminalTab>>(emptyList())
    val terminalTabs: StateFlow<List<TerminalTab>> = _terminalTabs.asStateFlow()

    private val _activeTerminalTabId = MutableStateFlow<Int?>(null)
    val activeTerminalTabId: StateFlow<Int?> = _activeTerminalTabId.asStateFlow()

    private var nextTerminalTabId = 1

    private var bootJob: Job? = null
    private var timerJob: Job? = null
    private var refreshJob: Job? = null
    private var storageScanJob: Job? = null
    private var openTerminalJob: Job? = null
    private val cancelBoot = AtomicBoolean(false)
    private val stoppingSession = AtomicBoolean(false)
    private val trimmingRam = AtomicBoolean(false)
    @Volatile
    private var memoryWarningDismissedAtMs = 0L
    private var activeDesktopSession: ActiveDesktopSession? = null
    @Volatile
    private var lastPreparedWebHubKey: Triple<String, Boolean, Boolean>? = null

    init {
        LunixisSessionService.onStopRequested = {
            stopDesktopSession()
        }
        LunixisSessionService.onMemoryPressure = { _, critical ->
            if (critical) {
                lastPreparedWebHubKey = null
                _memoryPressureWarning.value =
                    getApplication<Application>().getString(R.string.warning_low_ram_lmk)
            }
        }
        viewModelScope.launch {
            externalDisplayDetector.externalDisplays().collect { info ->
                _externalDisplay.value = info
            }
        }
    }

    fun refreshListeningPorts() {
        viewModelScope.launch(Dispatchers.IO) {
            _listeningPorts.value = PortScanner.scanListeningPorts()
        }
    }

    fun refreshHomeFiles(relDir: String = _homeRelDir.value) {
        viewModelScope.launch(Dispatchers.IO) {
            _homeRelDir.value = relDir.trim().trim('/')
            _homeFiles.value = LinuxFileBridge.listDirectory(prootEnv.rootfsDir, _homeRelDir.value)
        }
    }

    fun openHomeSubdir(name: String) {
        val next = if (_homeRelDir.value.isEmpty()) name else "${_homeRelDir.value}/$name"
        refreshHomeFiles(next)
    }

    fun navigateHomeUp() {
        val cur = _homeRelDir.value
        val next = if ('/' in cur) cur.substringBeforeLast('/') else ""
        refreshHomeFiles(next)
    }

    fun importFileToLinuxHome(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val cur = _homeRelDir.value
            val res = LinuxFileBridge.importUriToDirectory(context, prootEnv.rootfsDir, cur, uri)
            res.onSuccess { imported ->
                _homeFiles.value = LinuxFileBridge.listDirectory(prootEnv.rootfsDir, cur)
                val shownPath = if (cur.isEmpty()) "/root/${imported.name}" else "/root/$cur/${imported.name}"
                _lastMessage.value = "Đã chép vào $shownPath"
            }.onFailure { err ->
                _lastMessage.value = "Lỗi chép tệp: ${err.message}"
            }
        }
    }

    fun exportLinuxHomeFile(context: Context, source: File, targetUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = LinuxFileBridge.exportFileToUri(context, source, targetUri)
            res.onSuccess { bytes ->
                _lastMessage.value = "Đã xuất ${source.name} (${DeviceProbe.formatBytes(bytes)})"
            }.onFailure { err ->
                _lastMessage.value = "Lỗi xuất tệp: ${err.message}"
            }
        }
    }

    fun deleteLinuxHomeFile(target: File) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = LinuxFileBridge.deleteHomeEntry(prootEnv.rootfsDir, target)
            _homeFiles.value = LinuxFileBridge.listDirectory(prootEnv.rootfsDir, _homeRelDir.value)
            if (ok) {
                _lastMessage.value = "Đã xóa ${target.name}"
            }
        }
    }

    fun refreshInstalledPackages() {
        viewModelScope.launch(Dispatchers.IO) {
            val rootfs = prootEnv.rootfsDir
            _installedPackageIds.value = SoftwareCatalog.ALL
                .filter { SoftwareCatalog.isInstalled(rootfs, it) }
                .mapTo(LinkedHashSet()) { it.id }
        }
    }

    fun verifyRootfsIntegrity(de: DesktopEnvironment = _settings.value.desktopEnvironment) {
        viewModelScope.launch(Dispatchers.IO) {
            val issues = distroRepo.verifyRootfsIntegrity(de)
            _lastMessage.value = if (issues.isEmpty()) {
                "${prootEnv.activeDistro.displayName}: Toàn vẹn OK (${de.label} sẵn sàng)"
            } else {
                "Kiểm tra ${prootEnv.activeDistro.displayName}: ${issues.joinToString("; ")}"
            }
        }
    }

    fun buildSessionLogsText(): String = buildString {
        val boot = _bootProgress.value
        appendLine("=== Lunixis Session Logs (${prootEnv.activeDistro.displayName}) ===")
        appendLine("Target: ${boot.target} | Elapsed: ${boot.elapsedSeconds}s | Status: ${boot.statusDetail}")
        if (!boot.errorMessage.isNullOrBlank()) {
            appendLine("Error: ${boot.errorMessage}")
        }
        if (boot.recentLogs.isNotEmpty()) {
            appendLine("\n--- Recent Boot Output ---")
            boot.recentLogs.forEach { appendLine(it) }
        }
        val taskLog = _toolTaskLog.value
        if (!taskLog.isNullOrBlank()) {
            appendLine("\n--- Recent Tool / Package Output ---")
            appendLine(taskLog)
        }
        val gpuOut = _gpuDiagOutput.value
        if (!gpuOut.isNullOrBlank()) {
            appendLine("\n--- GPU Diagnostics ---")
            appendLine(gpuOut)
        }
        val paLog = File(prootEnv.sharedTmpDir, "lunixis-pulseaudio.log")
        if (paLog.isFile && paLog.length() > 0L) {
            val tailLines = runCatching { paLog.readLines().takeLast(25) }.getOrNull().orEmpty()
            if (tailLines.isNotEmpty()) {
                appendLine("\n--- PulseAudio Log ---")
                tailLines.forEach { appendLine(it) }
            }
        }
    }.trim()

    fun toggleWebHub() {
        val current = webHubServer
        if (current != null && current.isRunning()) {
            audioClient.onPcmChunk = null
            audioClient.localPlaybackSuppressed = false
            mdnsAdvertiser.stop()
            current.stop()
            webHubServer = null
            _webHubUrl.value = null
            _webHubPin.value = null
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                lateinit var server: LinuxWebHubServer
                val bridge = object : LinuxWebHubServer.DesktopStreamBridge {
                    override fun isDesktopRunning(): Boolean = x11Controller.state.value is X11State.Running

                    override fun startDesktopStream(width: Int, height: Int): Pair<Int, Int>? {
                        val started = x11Controller.startWebStream(width, height) { data, ptsUs, isKey, isConfig ->
                            server.broadcastDesktopPacket(data, ptsUs, isKey, isConfig)
                        }
                        if (started != null) {
                            audioClient.localPlaybackSuppressed = true
                        }
                        return started
                    }

                    override fun stopDesktopStream() {
                        audioClient.localPlaybackSuppressed = false
                        x11Controller.stopWebStream()
                    }

                    override fun requestKeyFrame() = x11Controller.requestWebStreamKeyFrame()

                    override fun sendMouse(x: Float, y: Float, button: Int, down: Boolean) =
                        x11Controller.sendWebMouse(x, y, button, down)

                    override fun sendWheel(deltaX: Float, deltaY: Float) =
                        x11Controller.sendWebWheel(deltaX, deltaY)

                    override fun sendKey(scanCode: Int, keyCode: Int, down: Boolean) =
                        x11Controller.sendWebKey(scanCode, keyCode, down)

                    override fun sendText(text: String) =
                        x11Controller.sendWebText(text)
                }
                val assetReader: (String) -> ByteArray? = { assetPath ->
                    runCatching {
                        getApplication<Application>().assets.open(assetPath).use { it.readBytes() }
                    }.getOrNull()
                }
                server = LinuxWebHubServer(
                    homeRootProvider = { LinuxFileBridge.homeDir(prootEnv.rootfsDir) },
                    commandExecutor = { cmd -> runWebHubGuestCommand(cmd) },
                    systemInfoProvider = { buildWebHubSystemInfo() },
                    assetReader = assetReader,
                    desktopBridge = bridge,
                    appVersion = BuildConfig.VERSION_NAME,
                    deviceName = android.os.Build.MODEL ?: "Android",
                    onRemoteClipboard = { text ->
                        runCatching {
                            val cm = getApplication<Application>().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Kryvanta Continuity", text))
                        }
                        if (bridge.isDesktopRunning()) {
                            bridge.sendText(text)
                        }
                    },
                )
                server.start()
                mdnsAdvertiser.start(server.boundPort)
                audioClient.onPcmChunk = { pcm, len -> server.broadcastDesktopAudio(pcm, len) }
                webHubServer = server
                _webHubUrl.value = server.authenticatedLanUrl()
                _webHubPin.value = server.pairingPin
            }.onFailure { err ->
                _lastMessage.value = "Laptop Hub error: ${err.message}"
            }
        }
    }

    fun stopWebDesktopStream() {
        audioClient.localPlaybackSuppressed = false
        x11Controller.stopWebStream()
    }

    private fun buildWebHubSystemInfo(): Map<String, String> {
        val snap = SystemStatsMonitor.sample(getApplication())
        val st = DeviceProbe.readFastStorageStats(prootEnv)
        return linkedMapOf(
            "distro" to prootEnv.activeDistro.displayName,
            "desktop" to _settings.value.desktopEnvironment.label,
            "ram" to "${snap.ramUsedMb}/${snap.ramTotalMb} MB",
            "temp" to (snap.cpuTempC?.let { String.format(java.util.Locale.US, "%.1f C", it) } ?: "-"),
            "freeStorage" to DeviceProbe.formatBytes(st.freeBytes),
            "privilege" to _privilegeTier.value.displayLabel(),
        )
    }

    private fun runWebHubGuestCommand(commandText: String): Pair<Int, String> {
        if (distroRepo.currentState() !is InstallState.Ready) {
            return -1 to "Linux rootfs is not installed yet."
        }
        val currentSettings = _settings.value
        val prepKey = Triple(prootEnv.activeDistro.id, currentSettings.shareAndroidStorage, currentSettings.safeMode)
        if (lastPreparedWebHubKey != prepKey) {
            prootEnv.prepareRootfs(currentSettings)
            lastPreparedWebHubKey = prepKey
        }
        val trackedCmd = "$commandText\nprintf '\\n%s%s\\n' '${LinuxWebHubServer.CWD_MARKER}' \"\$(pwd)\""
        val cmd = prootEnv.guestShellScriptCommand(trackedCmd, currentSettings)
        val pb = ProcessBuilder(cmd)
        pb.environment().putAll(prootEnv.hostEnvironmentMap(currentSettings))
        pb.directory(prootEnv.filesRoot)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val outBuf = ByteArrayOutputStream(8192)
        val drain = Thread {
            runCatching {
                val tmp = ByteArray(4096)
                val ins = proc.inputStream
                while (true) {
                    val n = ins.read(tmp)
                    if (n <= 0) break
                    if (outBuf.size() < 65536) {
                        outBuf.write(tmp, 0, minOf(n, 65536 - outBuf.size()))
                    }
                }
            }
        }
        drain.isDaemon = true
        drain.start()
        val finished = proc.waitFor(20L, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
        }
        drain.join(500L)
        val code = if (finished) proc.exitValue() else 124
        val text = String(outBuf.toByteArray(), StandardCharsets.UTF_8)
        return code to (if (finished) text else "$text\n[Timed out after 20s]")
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
                _backupsList.value = distroRepo.listBackups()
                _mesaInstalled.value = prootEnv.isMesaInstalled()
                _mesaDriverStatus.value = MesaDriverInstaller.driverStatus(prootEnv.rootfsDir)
                _installedPackageIds.value = SoftwareCatalog.ALL
                    .filter { SoftwareCatalog.isInstalled(prootEnv.rootfsDir, it) }
                    .mapTo(LinkedHashSet()) { it.id }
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

    fun quickSelectDistro(distroId: String) {
        if (distroId == _settings.value.selectedDistroId) return
        saveSettings(_settings.value.copy(selectedDistroId = distroId))
    }

    fun quickSelectDesktopEnv(de: DesktopEnvironment) {
        if (de == _settings.value.desktopEnvironment) return
        saveSettings(_settings.value.copy(desktopEnvironment = de))
    }

    fun saveSettings(updated: LunixisSettings) {
        val distroChanged = updated.selectedDistroId != _settings.value.selectedDistroId
        settingsStore.save(updated)
        _settings.value = updated
        if (distroChanged) {
            lastPreparedWebHubKey = null
        }
        distroRepo.selectDistro(updated.selectedDistroId)
        if (distroChanged && bootJob?.isActive != true) {
            refreshSystemInfo(scanStorage = false)
        }
        if (updated.defaultBootPolicy != DefaultBootPolicy.LAST_USED) {
            _selectedTarget.value = updated.effectiveBootTarget()
        }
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
        lastPreparedWebHubKey = null
        viewModelScope.launch {
            try {
                releaseChrootMountsSync()
                _installState.value = distroRepo.deleteRootfs()
                refreshSystemInfo(scanStorage = true)
                _lastMessage.value = "Removed ${prootEnv.activeDistro.displayName} rootfs"
            } catch (t: Throwable) {
                _lastMessage.value = "Delete failed: ${t.message ?: t.javaClass.simpleName}"
            }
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

        val desiredSession = ActiveDesktopSession(
            target = target,
            distroId = updatedSettings.selectedDistroId,
            desktopEnv = updatedSettings.desktopEnvironment,
        )
        if (target == BootTarget.DESKTOP_XFCE &&
            desktopSupervisor.isRunning() &&
            x11Controller.state.value is X11State.Running
        ) {
            if (activeDesktopSession == desiredSession) {
                _activeScreen.value = LunixisScreen.DESKTOP
                return
            }
            stopDesktopSession()
        } else if (target == BootTarget.DESKTOP_XFCE &&
            activeDesktopSession != desiredSession &&
            (desktopSupervisor.isRunning() || x11Controller.state.value is X11State.Running)
        ) {
            stopDesktopSession()
        }

        cancelBoot.set(false)
        _memoryPressureWarning.value = null
        _desktopToast.value = null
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
                                    val mb = String.format(java.util.Locale.US, "%.1f MB", st.downloadedBytes / (1024.0 * 1024.0))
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
                val desktopEnv = updatedSettings.desktopEnvironment
                val needsInstall = withContext(Dispatchers.IO) {
                    !distroRepo.isTargetInstalled(target, desktopEnv)
                }
                if (needsInstall) {
                    updateStep("pkgs", BootStepStatus.ACTIVE, 0.45f, "${desktopEnv.label} install...")
                    val installCmd = prootEnv.installDesktopCommand(updatedSettings)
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
                    val targetInstalled = withContext(Dispatchers.IO) { distroRepo.isTargetInstalled(target, desktopEnv) }
                    if (exitCode != 0 || !targetInstalled) {
                        val msg = "desktop install exit=$exitCode"
                        _bootProgress.update { current -> current.copy(recentLogs = logs.takeLast(MAX_BOOT_LOG_LINES)) }
                        throw IllegalStateException(msg)
                    }
                }
                if (updatedSettings.audioEnabled && !withContext(Dispatchers.IO) { prootEnv.isPulseAudioInstalled() }) {
                    updateStep("pkgs", BootStepStatus.ACTIVE, 0.70f, "Installing PulseAudio...")
                    val audioTail = ArrayDeque<String>(MAX_BOOT_LOG_LINES)
                    var lastAudioLogEmitNs = 0L
                    desktopSupervisor.runAndStream(
                        command = prootEnv.installAudioToolsCommand(updatedSettings),
                        environment = prootEnv.hostEnvironmentMap(updatedSettings),
                        workingDir = prootEnv.filesRoot,
                        cancelled = cancelBoot,
                    ) { line ->
                        if (audioTail.size >= MAX_BOOT_LOG_LINES) audioTail.removeFirst()
                        audioTail.addLast(line)
                        val now = System.nanoTime()
                        if (now - lastAudioLogEmitNs >= PROGRESS_EMIT_INTERVAL_NS) {
                            lastAudioLogEmitNs = now
                            val snapshot = audioTail.toList()
                            _bootProgress.update { current ->
                                current.copy(
                                    statusDetail = line.take(96),
                                    recentLogs = snapshot,
                                )
                            }
                        }
                    }
                }
                updateStep("pkgs", BootStepStatus.DONE, 0.75f, "${desktopEnv.label} ready")

                // Step 3: Embedded X11 server
                updateStep("x11", BootStepStatus.ACTIVE, 0.82f, "X11 :0")
                LunixisSessionService.start(
                    context = context,
                    title = context.getString(R.string.app_name),
                    subtitle = context.getString(R.string.session_running),
                )
                val x11Started = x11Controller.startServer(
                    sharedTmpDir = prootEnv.sharedTmpDir,
                    xkbConfigRoot = java.io.File(prootEnv.rootfsDir, "usr/share/X11/xkb"),
                )
                if (x11Started.isFailure) {
                    throw x11Started.exceptionOrNull() ?: IllegalStateException("X11 server failed")
                }
                updateStep("x11", BootStepStatus.DONE, 0.92f, "X11 :0 connected")

                // Step 4: Launch Desktop session
                updateStep("launch", BootStepStatus.ACTIVE, 0.96f, "Starting ${desktopEnv.label}...")
                val startCmd = prootEnv.startDesktopCommand(updatedSettings)
                if (updatedSettings.audioEnabled) {
                    audioClient.start()
                } else {
                    audioClient.stop()
                }
                desktopSupervisor.start(
                    label = desktopEnv.label,
                    command = startCmd,
                    environment = prootEnv.hostEnvironmentMap(updatedSettings),
                    workingDir = prootEnv.filesRoot,
                ) { code, killedByOs ->
                    activeDesktopSession = null
                    _desktopStatus.value = if (killedByOs) {
                        "Desktop stopped by OS (exit=$code - check Phantom Process Killer / RAM)"
                    } else {
                        "Desktop exited ($code)"
                    }
                }
                activeDesktopSession = desiredSession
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
        _activeScreen.value = LunixisScreen.MACHINES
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
        _activeScreen.value = LunixisScreen.MACHINES
    }

    fun returnToDesktopScreen() {
        _activeScreen.value = LunixisScreen.DESKTOP
    }

    fun showMachinesScreen() {
        refreshSystemInfo(scanStorage = false)
        _activeScreen.value = LunixisScreen.MACHINES
    }

    fun togglePointerMode() {
        val next = when (_settings.value.pointerMode) {
            dev.kryvanta.lunixis.input.PointerMode.TOUCHPAD -> dev.kryvanta.lunixis.input.PointerMode.DIRECT_TOUCH
            dev.kryvanta.lunixis.input.PointerMode.DIRECT_TOUCH -> dev.kryvanta.lunixis.input.PointerMode.TOUCHPAD
        }
        saveSettings(_settings.value.copy(pointerMode = next))
    }

    fun dismissMemoryPressureWarning() {
        memoryWarningDismissedAtMs = SystemClock.elapsedRealtime()
        _memoryPressureWarning.value = null
    }

    fun reportMemoryPressure(pressure: MemoryPressure) {
        when (pressure) {
            MemoryPressure.CRITICAL -> {
                val now = SystemClock.elapsedRealtime()
                if (_memoryPressureWarning.value == null && now - memoryWarningDismissedAtMs >= 60_000L) {
                    _memoryPressureWarning.value =
                        getApplication<Application>().getString(R.string.warning_low_ram_lmk)
                }
            }
            MemoryPressure.NORMAL -> {
                LunixisSessionService.clearMemoryPressureNotice()
            }
            MemoryPressure.MODERATE -> Unit
        }
    }

    fun trimBackgroundLinuxProcesses() {
        if (!trimmingRam.compareAndSet(false, true)) return
        // Same cooldown as Dismiss: RAM may stay critical after a trim, and re-showing the banner at once is noise.
        memoryWarningDismissedAtMs = SystemClock.elapsedRealtime()
        _memoryPressureWarning.value = null
        val currentSettings = _settings.value
        val exclusions = currentSettings.parseRamTrimExclusions()
        val exclusionCase = if (exclusions.isNotEmpty()) {
            val pattern = exclusions.joinToString("|") { "*$it*" }
            "case \"${'$'}cmd\" in $pattern) continue ;; esac; "
        } else {
            ""
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val beforeAvailMb = SystemStatsMonitor.sample(getApplication()).ramAvailMb
                val trimScript =
                    "for p in /proc/[0-9]*; do pid=${'$'}{p#/proc/}; [ \"${'$'}pid\" = \"${'$'}${'$'}\" ] || [ \"${'$'}pid\" = \"${'$'}PPID\" ] && continue; " +
                        "cmd=${'$'}(tr '\\0A-Z' ' a-z' < \"${'$'}p/cmdline\" 2>/dev/null || true); " +
                        "case \"${'$'}cmd\" in *--top-chrome-webui*) ;; " +
                        // Chromium keeps the visible tab's renderer at nice <= 0 and renices background ones;
                        // killing the visible one shows "Aw, Snap!". Field 19 of /proc/<pid>/stat is nice.
                        "*[c]hromium*--type=renderer*|*[c]ode*--type=renderer*) ${exclusionCase}" +
                        "st=${'$'}(cat \"${'$'}p/stat\" 2>/dev/null) || continue; set -- ${'$'}{st##*) }; " +
                        "[ \"${'$'}{17:-0}\" -gt 0 ] && kill -TERM \"${'$'}pid\" 2>/dev/null ;; " +
                        "*[g]vfsd*|*[t]racker-miner*|*[a]t-spi*) ${exclusionCase}kill -TERM \"${'$'}pid\" 2>/dev/null || true ;; esac; " +
                        "done >/dev/null 2>&1"
                runCatching {
                    val cmd = prootEnv.guestShellScriptCommand(trimScript, currentSettings)
                    val pb = ProcessBuilder(cmd)
                    pb.environment().putAll(prootEnv.hostEnvironmentMap(currentSettings))
                    pb.directory(prootEnv.filesRoot)
                    pb.redirectErrorStream(true)
                    val proc = pb.start()
                    try {
                        runCatching { proc.outputStream.close() }
                        if (!proc.waitFor(4L, TimeUnit.SECONDS)) {
                            proc.destroyForcibly()
                        }
                    } finally {
                        runCatching { proc.inputStream.close() }
                        runCatching { proc.errorStream.close() }
                    }
                }
                delay(350L)
                LunixisSessionService.clearMemoryPressureNotice()
                val afterAvailMb = SystemStatsMonitor.sample(getApplication()).ramAvailMb
                val freedMb = (afterAvailMb - beforeAvailMb).coerceAtLeast(0L)
                val app = getApplication<Application>()
                val msg = if (freedMb > 0L) {
                    app.getString(R.string.status_ram_trimmed_mb, freedMb)
                } else {
                    app.getString(R.string.status_ram_trimmed)
                }
                _desktopToast.value = msg
                delay(2500L)
                if (_desktopToast.value == msg) {
                    _desktopToast.value = null
                }
            } finally {
                trimmingRam.set(false)
            }
        }
    }

    fun stopDesktopSession(asyncChrootUnmount: Boolean = false) {
        if (!stoppingSession.compareAndSet(false, true)) return
        try {
            _memoryPressureWarning.value = null
            _desktopToast.value = null
            audioClient.stop()
            desktopSupervisor.stop()
            x11Controller.stopServer()
            LunixisSessionService.stop(getApplication())
            releaseChrootMountsIfNeeded(runOnDaemonThread = asyncChrootUnmount)
            activeDesktopSession = null
            _headlessRunning.value = false
            _desktopStatus.value = null
            if (_activeScreen.value == LunixisScreen.DESKTOP) {
                _activeScreen.value = LunixisScreen.MACHINES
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
            try {
                val res = PhantomProcessHelper.disablePhantomKiller()
                res.onSuccess {
                    _phantomStatus.value = it
                    val tier = RootPrivilegeHelper.currentTier()
                    val label = if (tier == PrivilegeTier.NONE) "ADB" else tier.displayLabel()
                    _lastMessage.value = "Đã tắt Phantom Process Killer qua $label"
                }.onFailure { err ->
                    _lastMessage.value = "Lỗi đặc quyền: ${err.message}"
                }
            } finally {
                _toolTaskRunning.value = false
            }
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
            val resultMsg = streamToolCommand(
                command = prootEnv.installAudioToolsCommand(settings),
                settings = settings,
                successMessage = "Đã cài xong PulseAudio (module-simple-protocol-tcp).",
                failurePrefix = "apt-get kết thúc với mã",
            )
            if (settings.audioEnabled &&
                withContext(Dispatchers.IO) { prootEnv.isPulseAudioInstalled() } &&
                desktopSupervisor.isRunning()
            ) {
                desktopSupervisor.runAndStream(
                    command = prootEnv.startPulseAudioCommand(settings),
                    environment = prootEnv.hostEnvironmentMap(settings),
                    workingDir = prootEnv.filesRoot,
                )
                audioClient.start()
            }
            resultMsg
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
            val out = streamToolCommand(
                command = prootEnv.installAndStartSshCommand(settings),
                settings = settings,
                successMessage = "SSH đang lắng nghe tại 127.0.0.1:2222 (dùng adb forward tcp:2222 tcp:2222)",
                failurePrefix = "SSH setup kết thúc với mã",
                onSuccessOutput = { tail, fallback ->
                    tail.lastOrNull { it.startsWith("SSH ready") } ?: fallback
                },
            )
            refreshListeningPorts()
            out
        }
    }

    fun startCodeServer(settings: LunixisSettings = _settings.value) {
        runRootfsToolTask(
            settings = settings,
            startLog = "Đang khởi động code-server tại 127.0.0.1:8080...",
        ) {
            val out = streamToolCommand(
                command = prootEnv.startCodeServerCommand(settings, port = 8080),
                settings = settings,
                successMessage = "code-server đang chạy tại http://127.0.0.1:8080",
                failurePrefix = "code-server kết thúc với mã",
            )
            refreshListeningPorts()
            out
        }
    }

    fun installSoftwarePackage(pkg: SoftwarePackage, settings: LunixisSettings = _settings.value) {
        runRootfsToolTask(
            settings = settings,
            startLog = "Đang cài đặt ${pkg.name} trong ${prootEnv.activeDistro.displayName}...",
        ) {
            val script = SoftwareCatalog.buildInstallScript(pkg, prootEnv.activeDistro.packageManager)
            val msg = streamToolCommand(
                command = prootEnv.guestShellScriptCommand(script, settings),
                settings = settings,
                successMessage = "Đã cài xong ${pkg.name}.",
                failurePrefix = "Cài ${pkg.name} kết thúc với mã",
            )
            refreshInstalledPackages()
            msg
        }
    }

    fun buildDiagnosticReport(): String = LunixisDiagnostics.buildReport(
        context = getApplication(),
        settings = _settings.value,
        hardwareInfo = _hardwareInfo.value,
        storageStats = _storageStats.value,
        installedDistroIds = _installedDistroIds.value,
        mesaInstalled = _mesaInstalled.value,
        effectiveGpu = prootEnv.effectiveGpuConfig(_settings.value),
        privilegeTier = _privilegeTier.value,
        phantomStatus = _phantomStatus.value,
        ports = _listeningPorts.value,
    )

    private suspend fun releaseChrootMountsSync() = withContext(Dispatchers.IO) {
        val script = prootEnv.buildChrootUnmountScript()
        if (RootPrivilegeHelper.isRootAvailable()) {
            RootPrivilegeHelper.execRoot(script, timeoutMs = 6000L)
        }
        assertNoActiveMountsUnder(prootEnv.rootfsDir)
    }

    private fun releaseChrootMountsIfNeeded(runOnDaemonThread: Boolean = false) {
        if (_settings.value.executionBackend != ExecutionBackend.CHROOT_ROOT) return
        val script = prootEnv.buildChrootUnmountScript()
        if (runOnDaemonThread) {
            Thread(
                {
                    if (RootPrivilegeHelper.isRootAvailable()) {
                        RootPrivilegeHelper.execRoot(script, timeoutMs = 4000L)
                    }
                },
                "lunixis-chroot-unmount",
            ).apply {
                isDaemon = true
                start()
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                if (RootPrivilegeHelper.isRootAvailable()) {
                    RootPrivilegeHelper.execRoot(script, timeoutMs = 4000L)
                }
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
        onSuccessOutput: (tail: List<String>, defaultMessage: String) -> String = { _, msg -> msg },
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
            onSuccessOutput(tail.toList(), successMessage)
        } else {
            "$failurePrefix $code:\n" + tail.joinToString("\n")
        }
    }

    fun backupActiveDistro(customTag: String? = null) {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Đang nén bản sao lưu ${prootEnv.activeDistro.displayName}..."
            try {
                val res = distroRepo.backupRootfs(customTag)
                res.onSuccess { file ->
                    _latestBackupPath.value = file.absolutePath
                    _backupsList.value = distroRepo.listBackups()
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
        viewModelScope.launch {
            val archive = withContext(Dispatchers.IO) { distroRepo.latestBackupFile() }
            if (archive == null) {
                _lastMessage.value = "Chưa có bản sao lưu cho ${prootEnv.activeDistro.displayName}"
                return@launch
            }
            restoreBackupFile(archive)
        }
    }

    fun restoreBackupFile(archive: File) {
        if (_toolTaskRunning.value) return
        stopDesktopSession()
        closeAllTerminalTabs()
        lastPreparedWebHubKey = null
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Restoring from ${archive.name}..."
            try {
                releaseChrootMountsSync()
                val res = distroRepo.restoreRootfs(archive)
                res.onSuccess { ready ->
                    _installState.value = ready
                    refreshSystemInfo(scanStorage = true)
                    _lastMessage.value = "Restored ${prootEnv.activeDistro.displayName}"
                }.onFailure { err ->
                    _lastMessage.value = "Restore failed: ${err.message}"
                }
            } catch (t: Throwable) {
                _lastMessage.value = "Restore failed: ${t.message}"
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun deleteBackupFile(archive: File) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = distroRepo.deleteBackup(archive)
            _backupsList.value = distroRepo.listBackups()
            _latestBackupPath.value = distroRepo.latestBackupFile()?.absolutePath
            if (ok) {
                _lastMessage.value = "Đã xóa bản sao lưu ${archive.name}"
            }
        }
    }

    fun exportBackupToUri(context: Context, backupFile: File, destUri: Uri) {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Exporting ${backupFile.name}..."
            try {
                val res = withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(destUri)
                        ?: return@withContext Result.failure<Long>(java.io.IOException("Cannot open destination"))
                    out.use { distroRepo.exportBackupToStream(backupFile, it) }
                }
                res.onSuccess { bytes ->
                    _lastMessage.value = "Exported ${backupFile.name} (${DeviceProbe.formatBytes(bytes)})"
                }.onFailure { err ->
                    _lastMessage.value = "Export failed: ${err.message}"
                }
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun importBackupFromUri(context: Context, sourceUri: Uri) {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Importing backup archive..."
            try {
                val res = withContext(Dispatchers.IO) {
                    val displayName = LinuxFileBridge.resolveDisplayName(context, sourceUri) ?: "imported.tar.gz"
                    val input = context.contentResolver.openInputStream(sourceUri)
                        ?: return@withContext Result.failure<RootfsBackupInfo>(java.io.IOException("Cannot read selected file"))
                    input.use { distroRepo.importBackupFromStream(displayName, it) }
                }
                res.onSuccess { info ->
                    _backupsList.value = distroRepo.listBackups()
                    _latestBackupPath.value = distroRepo.latestBackupFile()?.absolutePath
                    _lastMessage.value = "Imported backup (${DeviceProbe.formatBytes(info.sizeBytes)}): ${info.name}"
                }.onFailure { err ->
                    _lastMessage.value = "Backup import failed: ${err.message}"
                }
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun importCustomMesaDriver(context: Context, sourceUri: Uri) {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Installing custom Mesa Turnip driver..."
            try {
                val res = withContext(Dispatchers.IO) {
                    val displayName = LinuxFileBridge.resolveDisplayName(context, sourceUri) ?: "turnip-custom.zip"
                    val input = context.contentResolver.openInputStream(sourceUri)
                        ?: return@withContext Result.failure<MesaDriverStatus>(java.io.IOException("Cannot open driver file"))
                    input.use {
                        MesaDriverInstaller.installCustomDriver(
                            context = getApplication(),
                            rootfsDir = prootEnv.rootfsDir,
                            archiveName = displayName,
                            inputStream = it,
                        )
                    }
                }
                res.onSuccess { status ->
                    _mesaInstalled.value = status.installed
                    _mesaDriverStatus.value = status
                    _lastMessage.value = "Mesa driver active: ${status.label}"
                }.onFailure { err ->
                    _lastMessage.value = "Driver install failed: ${err.message}"
                }
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun resetMesaDriverToBundled() {
        if (_toolTaskRunning.value) return
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Restoring bundled Mesa driver..."
            try {
                val ok = withContext(Dispatchers.IO) {
                    MesaDriverInstaller.resetToBundled(getApplication(), prootEnv.rootfsDir)
                }
                val status = withContext(Dispatchers.IO) { MesaDriverInstaller.driverStatus(prootEnv.rootfsDir) }
                _mesaInstalled.value = status.installed
                _mesaDriverStatus.value = status
                _lastMessage.value = if (ok) "Restored ${status.label}" else "Failed to restore bundled Mesa driver"
            } finally {
                _toolTaskRunning.value = false
            }
        }
    }

    fun importCustomRootfs(context: Context, uri: Uri, settings: LunixisSettings = _settings.value) {
        if (_toolTaskRunning.value) return
        stopDesktopSession()
        closeAllTerminalTabs()
        lastPreparedWebHubKey = null
        viewModelScope.launch {
            _toolTaskRunning.value = true
            _lastMessage.value = "Importing rootfs archive..."
            var tempArchive: File? = null
            try {
                distroRepo.selectDistro(settings.selectedDistroId)
                releaseChrootMountsSync()
                tempArchive = withContext(Dispatchers.IO) {
                    val downloadsDir = File(prootEnv.filesRoot, "downloads").apply { mkdirs() }
                    val displayName = LinuxFileBridge.resolveDisplayName(context, uri) ?: "custom-rootfs.tar.gz"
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
                        BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { output ->
                            input.copyTo(output, bufferSize = 256 * 1024)
                            output.flush()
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
            LunixisSessionService.start(
                context = context,
                title = "${prootEnv.activeDistro.displayName} (Headless)",
                subtitle = "Chạy nền không X11",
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
        LunixisSessionService.stop(getApplication())
        releaseChrootMountsIfNeeded()
        _headlessRunning.value = false
    }

    fun runGpuDiagnostics(settings: LunixisSettings = _settings.value) {
        if (_gpuDiagRunning.value) return
        viewModelScope.launch {
            _gpuDiagRunning.value = true
            var startedTempX11 = false
            try {
                val ready = withContext(Dispatchers.IO) { distroRepo.currentState() is InstallState.Ready }
                if (!ready) {
                    _gpuDiagOutput.value = "Chưa cài ${prootEnv.activeDistro.displayName} rootfs. Hãy khởi động Linux trước rồi chạy kiểm tra."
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
        LunixisSessionService.onStopRequested = null
        LunixisSessionService.onMemoryPressure = null
        timerJob?.cancel()
        bootJob?.cancel()
        refreshJob?.cancel()
        storageScanJob?.cancel()
        openTerminalJob?.cancel()
        audioClient.onPcmChunk = null
        audioClient.localPlaybackSuppressed = false
        mdnsAdvertiser.stop()
        webHubServer?.stop()
        webHubServer = null
        _webHubUrl.value = null
        _webHubPin.value = null
        closeAllTerminalTabs()
        stopDesktopSession(asyncChrootUnmount = true)
        desktopSupervisor.shutdown()
    }

    private companion object {
        const val PROGRESS_EMIT_INTERVAL_NS = 150_000_000L
        const val MAX_BOOT_LOG_LINES = 20
    }
}
