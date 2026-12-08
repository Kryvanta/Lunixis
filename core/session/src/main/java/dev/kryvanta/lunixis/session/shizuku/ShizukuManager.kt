// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

enum class ShizukuState {
    NotRunning,
    Outdated,
    NoPermission,
    PermissionDenied,
    Ready,
}

class ShizukuException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Manages Shizuku binder connection, permission checks, and command execution via [LunixisShellService].
 */
object ShizukuManager {
    private const val TAG = "Lunixis/Shizuku"
    const val PERMISSION_REQUEST_CODE = 1001
    private const val BIND_TIMEOUT_MS = 10_000L
    const val DEFAULT_COMMAND_TIMEOUT_MS = 10_000L

    private val _state = MutableStateFlow(ShizukuState.NotRunning)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val lock = Any()
    private var service: IShellService? = null
    private var pendingService: CompletableDeferred<IShellService>? = null
    @Volatile
    private var initialized = false
    private lateinit var userServiceArgs: Shizuku.UserServiceArgs

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                failPending(ShizukuException("LunixisShellService binder invalid"))
                return
            }
            val shell = IShellService.Stub.asInterface(binder)
            synchronized(lock) {
                service = shell
                pendingService?.complete(shell)
                pendingService = null
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) { service = null }
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener {
        synchronized(lock) { service = null }
        failPending(ShizukuException("Shizuku stopped"))
        _state.value = ShizukuState.NotRunning
    }
    private val permissionResult =
        Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == PERMISSION_REQUEST_CODE) refresh()
        }

    fun init(context: Context) {
        if (initialized) {
            refresh()
            return
        }
        val appCtx = context.applicationContext
        val pkgInfo = appCtx.packageManager.getPackageInfo(appCtx.packageName, 0)
        val versionCode = pkgInfo.longVersionCode.toInt()
        val installedSec = (pkgInfo.lastUpdateTime / 1000L).toInt()
        val isDebug = (appCtx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        userServiceArgs = Shizuku.UserServiceArgs(
            ComponentName(appCtx.packageName, LunixisShellService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(isDebug)
            .version(versionCode * 31 + installedSec)

        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        initialized = true
        refresh()
    }

    fun refresh() {
        _state.value = try {
            when {
                !Shizuku.pingBinder() -> ShizukuState.NotRunning
                Shizuku.isPreV11() -> ShizukuState.Outdated
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.Ready
                Shizuku.shouldShowRequestPermissionRationale() -> ShizukuState.PermissionDenied
                else -> ShizukuState.NoPermission
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed checking Shizuku state", e)
            ShizukuState.NotRunning
        }
    }

    fun requestPermission() {
        refresh()
        if (_state.value == ShizukuState.NoPermission) {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        }
    }

    suspend fun runCommand(
        command: String,
        timeoutMs: Long = DEFAULT_COMMAND_TIMEOUT_MS,
    ): ShellResult = withContext(Dispatchers.IO) {
        val shell = shellService()
        try {
            shell.exec(command, timeoutMs)
        } catch (e: RemoteException) {
            synchronized(lock) { if (service === shell) service = null }
            throw ShizukuException("Lost Shizuku ShellService connection", e)
        } catch (e: RuntimeException) {
            throw ShizukuException(e.message ?: "ShellService execution failed", e)
        }
    }

    private suspend fun shellService(): IShellService {
        if (!initialized) {
            throw ShizukuException("ShizukuManager is not initialized")
        }
        refresh()
        if (_state.value != ShizukuState.Ready) {
            throw ShizukuException("Shizuku chưa sẵn sàng: ${_state.value}")
        }
        val deferred = synchronized(lock) {
            service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
            service = null
            pendingService ?: CompletableDeferred<IShellService>().also {
                pendingService = it
                try {
                    Shizuku.bindUserService(userServiceArgs, connection)
                } catch (e: Exception) {
                    pendingService = null
                    throw ShizukuException("Không bind được ShellService", e)
                }
            }
        }
        return try {
            withTimeout(BIND_TIMEOUT_MS) { deferred.await() }
        } catch (e: TimeoutCancellationException) {
            failPending(ShizukuException("Hết thời gian chờ Shizuku ShellService"))
            throw ShizukuException("Hết thời gian chờ Shizuku ShellService", e)
        }
    }

    private fun failPending(error: Throwable) {
        synchronized(lock) {
            pendingService?.completeExceptionally(error)
            pendingService = null
        }
    }
}
