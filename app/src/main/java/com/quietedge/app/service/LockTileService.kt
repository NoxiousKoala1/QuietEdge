package com.quietedge.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.quietedge.app.R
import com.quietedge.app.core.GuardState
import com.quietedge.app.core.PermissionHelper
import com.quietedge.app.core.SystemLocksManager
import com.quietedge.app.data.BrightnessScale
import com.quietedge.app.ui.MainActivity

/**
 * Quick Settings Tile 2: One-tap lock/unlock for current brightness, media volume
 * (and screen timeout if enabled in app settings).
 */
class LockTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val current = GuardState.getConfig(this)

        if (current.anyLockEnabled) {
            GuardState.update(this) { cfg ->
                cfg.copy(
                    brightnessLockEnabled = false,
                    volumeLockEnabled = false,
                    timeoutLockEnabled = false
                )
            }
        } else {
            val canWrite = PermissionHelper.canWriteSettings(this)
            val currentBrightness = SystemLocksManager.getCurrentSystemBrightness(this)
            val (currentVolume, _) = SystemLocksManager.getCurrentMediaVolume(this)

            // If user wants brightness lock without permission, still allow volume lock or open app cleanly.
            if (!canWrite && current.tileIncludeTimeout) {
                openMainActivity()
                return
            }

            GuardState.update(this) { cfg ->
                cfg.copy(
                    brightnessLockEnabled = canWrite,
                    lockedBrightness = currentBrightness,
                    volumeLockEnabled = true,
                    lockedVolume = currentVolume,
                    timeoutLockEnabled = canWrite && cfg.tileIncludeTimeout
                )
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val cfg = GuardState.getConfig(this)
        val active = cfg.anyLockEnabled

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_lock_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                val parts = ArrayList<String>(2)
                if (cfg.brightnessLockEnabled) {
                    val range = BrightnessScale.detectRange(this)
                    val pct = BrightnessScale.rawToPercent(
                        cfg.lockedBrightness,
                        range,
                        cfg.brightnessCurve
                    )
                    parts.add("亮$pct%")
                }
                if (cfg.volumeLockEnabled) {
                    parts.add("音${cfg.lockedVolume.coerceAtLeast(0)}")
                }
                if (parts.isEmpty()) getString(R.string.tile_subtitle_locked)
                else parts.joinToString("·")
            } else {
                getString(R.string.tile_subtitle_unlocked)
            }
        }
        tile.updateTile()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                101,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
