package com.quietedge.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.quietedge.app.R
import com.quietedge.app.core.GuardState
import com.quietedge.app.core.PermissionHelper
import com.quietedge.app.ui.MainActivity

/**
 * Quick Settings Tile 1: Toggles the QuietEdge overlay immediately from the notification shade.
 */
class GuardTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val current = GuardState.getConfig(this)

        if (!current.overlayEnabled && !PermissionHelper.canDrawOverlays(this)) {
            openMainActivity()
            return
        }

        GuardState.update(this) { cfg ->
            cfg.copy(overlayEnabled = !cfg.overlayEnabled)
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val hasPerm = PermissionHelper.canDrawOverlays(this)
        val active = hasPerm && GuardState.getConfig(this).overlayEnabled

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_guard_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasPerm -> getString(R.string.tile_subtitle_need_perm)
                active -> getString(R.string.tile_subtitle_on)
                else -> getString(R.string.tile_subtitle_off)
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
                100,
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
