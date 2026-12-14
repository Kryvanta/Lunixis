// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.display

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.termux.x11.ICmdEntryInterface
import com.termux.x11.LorieView
import com.termux.x11.input.InputStub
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

sealed interface X11State {
    data object Stopped : X11State
    data object Starting : X11State
    data object Running : X11State
    data class Error(val message: String) : X11State
}

/**
 * Coordinates lifecycle of [LunixisX11Service] and attaches [LorieView] surfaces to X11.
 */
class X11SessionController(private val context: Context) {

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<X11State>(X11State.Stopped)
    val state: StateFlow<X11State> = _state.asStateFlow()
    private val _webStreamActive = MutableStateFlow(false)
    val webStreamActive: StateFlow<Boolean> = _webStreamActive.asStateFlow()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var bound = false
    @Volatile
    private var cmdEntry: ICmdEntryInterface? = null
    @Volatile
    private var bindDeferred: CompletableDeferred<ICmdEntryInterface>? = null
    @Volatile
    private var lastStopTimeMs = 0L
    @Volatile
    private var webEncoder: X11H264Encoder? = null
    @Volatile
    private var headlessView: LorieView? = null
    @Volatile
    private var attachedView: LorieView? = null
    private val streamLock = Any()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val iface = ICmdEntryInterface.Stub.asInterface(service)
            cmdEntry = iface
            bindDeferred?.complete(iface)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "LunixisX11Service disconnected")
            cmdEntry = null
            if (_state.value is X11State.Running) {
                _state.value = X11State.Stopped
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            Log.w(TAG, "LunixisX11Service binding died")
            cmdEntry = null
            bindDeferred?.completeExceptionally(IllegalStateException("LunixisX11Service binding died"))
            bindDeferred = null
            if (_state.value is X11State.Running) {
                _state.value = X11State.Stopped
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            Log.w(TAG, "LunixisX11Service null binding")
            bindDeferred?.completeExceptionally(IllegalStateException("LunixisX11Service returned null binder"))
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
                        Log.w(TAG, "X11 bind died during restart race, retrying once...", t)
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
                    delay(25)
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
                Log.e(TAG, "Failed to start X11", t)
                _state.value = X11State.Error(t.message ?: "Failed to start X11 server")
                Result.failure(t)
            }
        }

    fun attachView(lorieView: LorieView): Boolean {
        if (_webStreamActive.value) return false
        val iface = cmdEntry ?: return false
        return try {
            val pfd = iface.xConnection ?: return false
            attachedView = lorieView
            lorieView.connect(pfd.detachFd())
            lorieView.triggerCallback()
            lorieView.setSurfaceChangeListener { surface ->
                if (!_webStreamActive.value) {
                    runCatching { cmdEntry?.windowChanged(surface) }
                }
            }
            val currentSurface = lorieView.holder?.surface
            if (currentSurface != null && currentSurface.isValid && !_webStreamActive.value) {
                runCatching { iface.windowChanged(currentSurface) }
            }
            lorieView.post { lorieView.triggerCallback() }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to attach LorieView to X11", t)
            false
        }
    }

    fun detachView(lorieView: LorieView?) {
        if (attachedView === lorieView) {
            attachedView = null
        }
        lorieView?.setSurfaceChangeListener(null)
        if (!_webStreamActive.value) {
            runCatching { cmdEntry?.windowChanged(null) }
        }
    }

    fun startWebStream(
        reqWidth: Int = 1280,
        reqHeight: Int = 720,
        onPacket: (data: ByteArray, ptsUs: Long, isKey: Boolean, isConfig: Boolean) -> Unit,
    ): Pair<Int, Int>? {
        synchronized(streamLock) {
            val existing = webEncoder
            if (_webStreamActive.value && existing != null) {
                val alignedW = (reqWidth.coerceIn(320, 1920) / 16) * 16
                val alignedH = (reqHeight.coerceIn(240, 1080) / 16) * 16
                if (kotlin.math.abs(existing.encWidth - alignedW) <= 16 && kotlin.math.abs(existing.encHeight - alignedH) <= 16) {
                    existing.requestKeyFrame()
                    return existing.encWidth to existing.encHeight
                }
                stopWebStreamLocked(forceRestoreAttached = false)
            }
            val iface = cmdEntry ?: return null
            if (_state.value !is X11State.Running) return null
            val pfd = runCatching { iface.xConnection }.getOrNull() ?: return null
            val encoder = try {
                X11H264Encoder(reqWidth, reqHeight, onPacket)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to create X11H264Encoder", t)
                runCatching { pfd.close() }
                return null
            }
            val surf = encoder.inputSurface
            if (surf == null || !surf.isValid) {
                runCatching { pfd.close() }
                encoder.stop()
                return null
            }
            return try {
                runOnMainSync {
                    attachedView?.setSurfaceChangeListener(null)
                    val view = LorieView(appContext)
                    headlessView = view
                    view.connect(pfd.detachFd())
                    view.configureHeadlessOutput(encoder.encWidth, encoder.encHeight, 60)
                    webEncoder = encoder
                    _webStreamActive.value = true
                    iface.windowChanged(surf)
                    view.sendMouseEvent(
                        encoder.encWidth / 2f,
                        encoder.encHeight / 2f,
                        InputStub.BUTTON_UNDEFINED,
                        false,
                        false,
                    )
                }
                encoder.encWidth to encoder.encHeight
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to attach headless LorieView stream", t)
                runCatching { pfd.close() }
                if (webEncoder !== encoder) {
                    runCatching { encoder.stop() }
                }
                stopWebStreamLocked(forceRestoreAttached = true)
                null
            }
        }
    }

    fun stopWebStream() {
        synchronized(streamLock) {
            stopWebStreamLocked()
        }
    }

    private fun stopWebStreamLocked(forceRestoreAttached: Boolean = false) {
        val encoder = webEncoder
        val view = headlessView
        val wasActive = _webStreamActive.value || encoder != null || view != null || forceRestoreAttached
        _webStreamActive.value = false
        webEncoder = null
        headlessView = null
        if (!wasActive) return
        runCatching { cmdEntry?.windowChanged(null) }
        if (view != null) {
            runCatching { runOnMainSync { view.destroyHeadless() } }
        }
        encoder?.stop()
        val restoreView = attachedView
        if (restoreView != null) {
            mainHandler.post {
                if (attachedView === restoreView && !_webStreamActive.value) {
                    if (!restoreView.connected()) {
                        attachView(restoreView)
                        return@post
                    }
                    restoreView.setSurfaceChangeListener { surface ->
                        if (!_webStreamActive.value) {
                            runCatching { cmdEntry?.windowChanged(surface) }
                        }
                    }
                    val surface = restoreView.holder?.surface
                    if (surface != null && surface.isValid) {
                        runCatching { cmdEntry?.windowChanged(surface) }
                    }
                    restoreView.triggerCallback()
                }
            }
        }
    }

    fun requestWebStreamKeyFrame() {
        webEncoder?.requestKeyFrame()
    }

    fun sendWebMouse(x: Float, y: Float, button: Int, down: Boolean) {
        val view = headlessView ?: return
        mainHandler.post {
            if (headlessView === view) {
                view.sendMouseEvent(x, y, button, down, false)
            }
        }
    }

    fun sendWebWheel(deltaX: Float, deltaY: Float) {
        val view = headlessView ?: return
        mainHandler.post {
            if (headlessView === view) {
                view.sendMouseWheelEvent(deltaX, deltaY)
            }
        }
    }

    fun sendWebKey(scanCode: Int, keyCode: Int, down: Boolean) {
        val view = headlessView ?: return
        mainHandler.post {
            if (headlessView === view) {
                view.sendKeyEvent(scanCode, keyCode, down)
            }
        }
    }

    fun sendWebText(text: String) {
        if (text.isEmpty()) return
        val view = headlessView ?: return
        val bytes = text.toByteArray(Charsets.UTF_8)
        mainHandler.post {
            if (headlessView === view) {
                view.sendTextEvent(bytes)
            }
        }
    }

    private fun runOnMainSync(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        mainHandler.post {
            try {
                block()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(3L, TimeUnit.SECONDS)) {
            throw IllegalStateException("Timed out waiting for main thread X11 surface op")
        }
        failure?.let { throw it }
    }

    fun stopServer() {
        stopWebStream()
        runCatching { cmdEntry?.windowChanged(null) }
        unbindQuietly()
        cmdEntry = null
        bindDeferred?.cancel()
        bindDeferred = null
        runCatching {
            appContext.stopService(Intent(appContext, LunixisX11Service::class.java))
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
        val intent = Intent(appContext, LunixisX11Service::class.java).apply {
            putExtra(LunixisX11Service.EXTRA_SHARED_TMP_DIR, sharedTmpDir.absolutePath)
            if (xkbConfigRoot != null) {
                putExtra(LunixisX11Service.EXTRA_XKB_CONFIG_ROOT, xkbConfigRoot.absolutePath)
            }
        }
        // Without BIND_IMPORTANT the :x11 process is capped at visible priority (oom_adj 100) and the
        // low memory killer takes the X server before the app process that owns the session.
        val ok = appContext.bindService(
            intent,
            serviceConnection,
            Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
        )
        if (!ok) {
            bindDeferred = null
            throw IllegalStateException("bindService(LunixisX11Service) returned false")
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
        private const val TAG = "Lunixis/X11Controller"
    }
}
