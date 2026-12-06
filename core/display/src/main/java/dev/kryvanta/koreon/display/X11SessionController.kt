// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.koreon.display

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.util.Log
import com.termux.x11.ICmdEntryInterface
import com.termux.x11.LorieView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

sealed interface X11State {
    data object Stopped : X11State
    data object Starting : X11State
    data object Running : X11State
    data class Error(val message: String) : X11State
}

/**
 * Coordinates lifecycle of [XlorieServerService] and attaches [LorieView] surfaces to Xlorie.
 */
class X11SessionController(private val context: Context) {

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<X11State>(X11State.Stopped)
    val state: StateFlow<X11State> = _state.asStateFlow()

    @Volatile
    private var bound = false
    @Volatile
    private var cmdEntry: ICmdEntryInterface? = null
    @Volatile
    private var bindDeferred: CompletableDeferred<ICmdEntryInterface>? = null
    @Volatile
    private var lastStopTimeMs = 0L

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val iface = ICmdEntryInterface.Stub.asInterface(service)
            cmdEntry = iface
            bindDeferred?.complete(iface)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "XlorieServerService disconnected")
            cmdEntry = null
            if (_state.value is X11State.Running) {
                _state.value = X11State.Stopped
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            Log.w(TAG, "XlorieServerService binding died")
            cmdEntry = null
            bindDeferred?.completeExceptionally(IllegalStateException("XlorieServerService binding died"))
            bindDeferred = null
            if (_state.value is X11State.Running) {
                _state.value = X11State.Stopped
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            Log.w(TAG, "XlorieServerService null binding")
            bindDeferred?.completeExceptionally(IllegalStateException("XlorieServerService returned null binder"))
            bindDeferred = null
        }
    }

    suspend fun startServer(
        sharedTmpDir: File,
        xkbConfigRoot: File? = null,
        timeoutMs: Long = 10_000L,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val remainingCooldown = 350L - (System.currentTimeMillis() - lastStopTimeMs)
                if (lastStopTimeMs > 0L && remainingCooldown in 1L..350L) {
                    delay(remainingCooldown)
                }
                _state.value = X11State.Starting
                sharedTmpDir.mkdirs()
                File(sharedTmpDir, ".X11-unix").mkdirs()

                val iface = try {
                    bindOrGetInterface(sharedTmpDir, xkbConfigRoot, timeoutMs)
                } catch (t: Throwable) {
                    if (t is DeadObjectException || t.message?.contains("binding died") == true) {
                        Log.w(TAG, "Xlorie bind died during restart race, retrying once...", t)
                        unbindQuietly()
                        delay(250L)
                        bindOrGetInterface(sharedTmpDir, xkbConfigRoot, timeoutMs)
                    } else {
                        throw t
                    }
                }
                val socketFile = File(sharedTmpDir, ".X11-unix/X0")
                val deadline = System.currentTimeMillis() + timeoutMs
                while (!socketFile.exists() && System.currentTimeMillis() < deadline) {
                    delay(50)
                }
                if (!socketFile.exists()) {
                    val msg = "X11 socket not created at ${socketFile.absolutePath}"
                    _state.value = X11State.Error(msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                cmdEntry = iface
                _state.value = X11State.Running
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start Xlorie", t)
                _state.value = X11State.Error(t.message ?: "Failed to start X11 server")
                Result.failure(t)
            }
        }

    fun attachView(lorieView: LorieView): Boolean {
        val iface = cmdEntry ?: return false
        return try {
            val pfd = iface.xConnection ?: return false
            lorieView.connect(pfd.detachFd())
            lorieView.triggerCallback()
            lorieView.setSurfaceChangeListener { surface ->
                runCatching { cmdEntry?.windowChanged(surface) }
            }
            val currentSurface = lorieView.holder?.surface
            if (currentSurface != null && currentSurface.isValid) {
                runCatching { iface.windowChanged(currentSurface) }
            }
            lorieView.post { lorieView.triggerCallback() }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to attach LorieView to Xlorie", t)
            false
        }
    }

    fun detachView(lorieView: LorieView?) {
        lorieView?.setSurfaceChangeListener(null)
        runCatching { cmdEntry?.windowChanged(null) }
    }

    fun stopServer() {
        runCatching { cmdEntry?.windowChanged(null) }
        unbindQuietly()
        cmdEntry = null
        bindDeferred?.cancel()
        bindDeferred = null
        runCatching {
            appContext.stopService(Intent(appContext, XlorieServerService::class.java))
        }
        lastStopTimeMs = System.currentTimeMillis()
        _state.value = X11State.Stopped
    }

    private fun unbindQuietly() {
        try {
            if (bound) {
                appContext.unbindService(serviceConnection)
                bound = false
            }
        } catch (_: Throwable) {
            bound = false
        }
    }

    private suspend fun bindOrGetInterface(
        sharedTmpDir: File,
        xkbConfigRoot: File?,
        timeoutMs: Long,
    ): ICmdEntryInterface {
        val existing = cmdEntry
        val socketExists = File(sharedTmpDir, ".X11-unix/X0").exists()
        if (existing != null && socketExists && existing.asBinder().pingBinder()) {
            return existing
        }
        if (bound) {
            unbindQuietly()
        }
        cmdEntry = null

        val deferred = CompletableDeferred<ICmdEntryInterface>()
        bindDeferred = deferred
        val intent = Intent(appContext, XlorieServerService::class.java).apply {
            putExtra(XlorieServerService.EXTRA_SHARED_TMP_DIR, sharedTmpDir.absolutePath)
            if (xkbConfigRoot != null) {
                putExtra(XlorieServerService.EXTRA_XKB_CONFIG_ROOT, xkbConfigRoot.absolutePath)
            }
        }
        val ok = appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        if (!ok) {
            bindDeferred = null
            throw IllegalStateException("bindService(XlorieServerService) returned false")
        }
        bound = true
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            if (bindDeferred === deferred) bindDeferred = null
            unbindQuietly()
            throw t
        } finally {
            if (bindDeferred === deferred) bindDeferred = null
        }
    }

    companion object {
        private const val TAG = "Koreon/X11Controller"
    }
}
