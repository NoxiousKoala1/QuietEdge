package com.quietedge.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.quietedge.app.R
import com.quietedge.app.core.GuardOverlayController
import com.quietedge.app.core.GuardState
import com.quietedge.app.core.SystemLocksManager
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.ui.MainActivity

/**
 * Minimal event-driven foreground service.
 * Only lives while at least one guard overlay or system lock is active; stops itself immediately otherwise.
 */
class GuardService : Service() {

    private lateinit var overlayController: GuardOverlayController
    private lateinit var locksManager: SystemLocksManager
    private var isForeground = false

    override fun onCreate() {
        super.onCreate()
        overlayController = GuardOverlayController(this)
        locksManager = SystemLocksManager(this)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ALL) {
            GuardState.update(this) { cfg ->
                cfg.copy(
                    overlayEnabled = false,
                    dimOverlayEnabled = false,
                    brightnessLockEnabled = false,
                    volumeLockEnabled = false,
                    timeoutLockEnabled = false,
                    appBoostEnabled = false
                )
            }
            teardownAndStop()
            return START_NOT_STICKY
        }

        val config = GuardState.getConfig(this)
        if (!config.anyFeatureEnabled) {
            teardownAndStop()
            return START_NOT_STICKY
        }

        promoteToForeground(config)
        overlayController.applyConfig(config)
        locksManager.applyConfig(config)
        com.quietedge.app.core.AppVolumeBooster.applyConfig(this, config)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayController.onConfigurationChanged()
    }

    override fun onDestroy() {
        overlayController.removeAllViews()
        com.quietedge.app.core.AppVolumeBooster.releaseAndRestore(this, restoreVolume = true)
        // Restore original settings cleanly if service stops while locks are disabled or torn down.
        val cfg = GuardState.getConfig(this)
        if (!cfg.brightnessLockEnabled && !cfg.timeoutLockEnabled) {
            locksManager.releaseAll(restoreSystemValues = true)
        } else {
            locksManager.releaseAll(restoreSystemValues = false)
        }
        isForeground = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun teardownAndStop() {
        overlayController.removeAllViews()
        com.quietedge.app.core.AppVolumeBooster.releaseAndRestore(this, restoreVolume = true)
        locksManager.releaseAll(restoreSystemValues = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        isForeground = false
        stopSelf()
    }

    private fun promoteToForeground(config: GuardConfig) {
        val notification = buildNotification(config)
        if (isForeground) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForeground = true
    }

    private fun buildNotification(config: GuardConfig): Notification {
        val activeParts = ArrayList<String>(6)
        if (config.overlayEnabled) activeParts.add(getString(R.string.status_part_overlay))
        if (config.dimOverlayEnabled) activeParts.add(getString(R.string.status_part_dim))
        if (config.brightnessLockEnabled) activeParts.add(getString(R.string.status_part_brightness))
        if (config.volumeLockEnabled) activeParts.add(getString(R.string.status_part_volume))
        if (config.timeoutLockEnabled) activeParts.add(getString(R.string.status_part_timeout))
        if (config.appBoostEnabled && config.appBoostRules.isNotEmpty()) {
            activeParts.add(getString(R.string.status_part_boost))
        }
        val text = activeParts.joinToString(" · ").ifEmpty { getString(R.string.notif_content_idle) }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, GuardService::class.java).apply {
            action = ACTION_STOP_ALL
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_guard)
            .setContentTitle(getString(R.string.notif_title_active))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPendingIntent)
            .addAction(0, getString(R.string.notif_action_stop_all), stopPendingIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "guard_active_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_SYNC = "com.quietedge.app.ACTION_SYNC"
        const val ACTION_STOP_ALL = "com.quietedge.app.ACTION_STOP_ALL"

        fun sync(context: Context, config: GuardConfig) {
            val intent = Intent(context, GuardService::class.java).apply {
                action = if (config.anyFeatureEnabled) ACTION_SYNC else ACTION_STOP_ALL
            }
            if (config.anyFeatureEnabled) {
                try {
                    ContextCompat.startForegroundService(context, intent)
                } catch (_: Throwable) {
                    // Fallback if OEM blocks background FGS start from unexpected edge case.
                }
            } else {
                // Only stop if running; never start a service just to stop it.
                context.stopService(Intent(context, GuardService::class.java))
            }
        }
    }
}
