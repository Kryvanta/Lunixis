// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Foreground service keeping active Lunixis runtime sessions alive across app switches
 * and Activity recreations.
 */
class LunixisSessionService : Service() {

    private var activeTitle: String = "Lunixis"
    private var activeSubtitle: String = "Session running"
    @Volatile
    private var lowRamNoticeShown: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                onStopRequested?.invoke()
                return START_NOT_STICKY
            }
            else -> {
                activeInstance = this
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Lunixis"
                val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "Session running"
                activeTitle = title
                activeSubtitle = subtitle
                lowRamNoticeShown = false
                ensureChannel()
                val notification = buildNotification(title, subtitle)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_STICKY
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val critical = level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_MODERATE
        val low = level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_BACKGROUND
        if (critical || low) {
            handleMemoryPressure(level, critical)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        handleMemoryPressure(TRIM_MEMORY_COMPLETE, critical = true)
    }

    private fun handleMemoryPressure(level: Int, critical: Boolean) {
        onMemoryPressure?.invoke(level, critical)
        if (!critical) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val warningSubtitle = if (activeSubtitle.contains("Low host RAM")) {
            activeSubtitle
        } else {
            "$activeSubtitle | Low host RAM"
        }
        lowRamNoticeShown = true
        runCatching {
            manager.notify(NOTIFICATION_ID, buildNotification(activeTitle, warningSubtitle))
        }
    }

    private fun clearLowMemorySubtitle() {
        if (!lowRamNoticeShown) return
        lowRamNoticeShown = false
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.notify(NOTIFICATION_ID, buildNotification(activeTitle, activeSubtitle))
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Lunixis Active Sessions",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, subtitle: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = if (launchIntent != null) {
            PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            null
        }

        val stopIntent = Intent(this, LunixisSessionService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (contentPending != null) setContentIntent(contentPending)
            }
            .addAction(0, "Stop", stopPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "lunixis_session_channel"
        private const val NOTIFICATION_ID = 4101
        const val ACTION_START = "dev.kryvanta.lunixis.session.START"
        const val ACTION_STOP = "dev.kryvanta.lunixis.session.STOP"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_SUBTITLE = "extra_subtitle"

        @Volatile
        private var activeInstance: LunixisSessionService? = null

        @Volatile
        var onStopRequested: (() -> Unit)? = null

        @Volatile
        var onMemoryPressure: ((level: Int, critical: Boolean) -> Unit)? = null

        fun clearMemoryPressureNotice() {
            activeInstance?.clearLowMemorySubtitle()
        }

        fun start(context: Context, title: String, subtitle: String) {
            val intent = Intent(context, LunixisSessionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, LunixisSessionService::class.java))
            }
        }
    }
}
