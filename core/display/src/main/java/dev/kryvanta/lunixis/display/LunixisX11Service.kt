// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.display

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.system.Os
import android.util.Log
import com.termux.x11.CmdEntryPoint
import java.io.File

/**
 * Isolated ":x11" process service hosting the embedded X11 server inside the single APK.
 * Running X11 in a separate process isolates Xorg exit behavior from the main UI process.
 */
class LunixisX11Service : Service() {

    private var entryPoint: CmdEntryPoint? = null
    @Volatile
    private var started = false
    @Volatile
    private var isBound = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? {
        isBound = true
        mainHandler.removeCallbacksAndMessages(null)
        val tmpDir = intent?.getStringExtra(EXTRA_SHARED_TMP_DIR)
            ?: File(filesDir, "tmp").absolutePath
        val xkbRoot = intent?.getStringExtra(EXTRA_XKB_CONFIG_ROOT)
            ?: File(filesDir, "rootfs/ubuntu-24.04-arm64/usr/share/X11/xkb").absolutePath
        ensureStarted(tmpDir, xkbRoot)
        return entryPoint
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isBound = false
        return false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Never killProcess inside onStartCommand before returning START_NOT_STICKY,
        // otherwise ActivityManager treats the service as crashed and auto-restarts :x11 forever.
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        val wasStarted = started
        started = false
        entryPoint = null
        // Delay process exit slightly so ActivityThread finishes reporting serviceDoneExecuting cleanly.
        if (wasStarted && !isBound) {
            mainHandler.postDelayed(
                {
                    if (!isBound) {
                        Process.killProcess(Process.myPid())
                    }
                },
                150L,
            )
        }
    }

    @Synchronized
    private fun ensureStarted(tmpDir: String, xkbRoot: String) {
        if (entryPoint != null) return
        val x11UnixDir = File(tmpDir, ".X11-unix")
        x11UnixDir.mkdirs()
        File(tmpDir, ".X0-lock").delete()
        File(x11UnixDir, "X0").delete()

        // Must be set before CmdEntryPoint opens the X11 Unix domain socket and loads XKB rules.
        Os.setenv("TMPDIR", tmpDir, true)
        Os.setenv("XDG_RUNTIME_DIR", tmpDir, true)
        Os.setenv("XKB_CONFIG_ROOT", xkbRoot, true)

        Log.i(TAG, "Starting X11 server on :0 with TMPDIR=$tmpDir XKB_CONFIG_ROOT=$xkbRoot")
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        entryPoint = CmdEntryPoint(applicationContext, arrayOf(":0"))
        started = true
    }

    companion object {
        private const val TAG = "Lunixis/X11Service"
        const val EXTRA_SHARED_TMP_DIR = "extra_shared_tmp_dir"
        const val EXTRA_XKB_CONFIG_ROOT = "extra_xkb_config_root"
    }
}
