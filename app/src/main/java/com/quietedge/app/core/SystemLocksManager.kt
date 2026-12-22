package com.quietedge.app.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.quietedge.app.data.BrightnessRange
import com.quietedge.app.data.BrightnessScale
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.GuardPrefs

/**
 * Zero-polling event-driven lock controller for:
 * - System brightness (ContentObserver on SCREEN_BRIGHTNESS, SCREEN_BRIGHTNESS_MODE, and screen_brightness_float)
 * - Media volume (BroadcastReceiver on VOLUME_CHANGED_ACTION)
 * - Screen off timeout (writes setting once on lock, restores on unlock)
 */
class SystemLocksManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val prefs = GuardPrefs(appContext)
    private val resolver = appContext.contentResolver
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var brightnessObserverRegistered = false
    private var volumeReceiverRegistered = false

    @Volatile
    private var currentConfig: GuardConfig = prefs.load()

    @Volatile
    private var isApplyingBrightness = false

    @Volatile
    private var isApplyingVolume = false

    private val brightnessObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (isApplyingBrightness) return
            val cfg = currentConfig
            if (!cfg.brightnessLockEnabled || !PermissionHelper.canWriteSettings(appContext)) return
            enforceBrightness(cfg.lockedBrightness)
        }
    }

    private val brightnessModeObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (isApplyingBrightness) return
            val cfg = currentConfig
            if (!cfg.brightnessLockEnabled || !PermissionHelper.canWriteSettings(appContext)) return
            enforceBrightness(cfg.lockedBrightness)
        }
    }

    private val brightnessFloatObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (isApplyingBrightness) return
            val cfg = currentConfig
            if (!cfg.brightnessLockEnabled || !PermissionHelper.canWriteSettings(appContext)) return
            enforceBrightness(cfg.lockedBrightness)
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (isApplyingVolume || AppVolumeBooster.isCurrentlyAdjustingVolume()) return
            val cfg = currentConfig
            if (!cfg.volumeLockEnabled) return
            val stream = intent?.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) ?: -1
            if (stream != -1 && stream != AudioManager.STREAM_MUSIC) return
            val target = resolveVolumeTarget(cfg)
            enforceVolume(target)
        }
    }

    fun applyConfig(newConfig: GuardConfig) {
        val wasBrightnessLocked = brightnessObserverRegistered
        val wasVolumeLocked = volumeReceiverRegistered
        val wasTimeoutLocked = prefs.savedScreenTimeout >= 0
        currentConfig = newConfig

        // 1. Brightness Lock
        if (newConfig.brightnessLockEnabled && PermissionHelper.canWriteSettings(appContext)) {
            if (!wasBrightnessLocked) {
                captureOriginalBrightnessIfNeeded()
                registerBrightnessObservers()
            }
            enforceBrightness(newConfig.lockedBrightness)
        } else if (wasBrightnessLocked || prefs.savedBrightnessMode >= 0) {
            unregisterBrightnessObservers()
            restoreOriginalBrightness()
        }

        // 2. Volume Lock
        if (newConfig.volumeLockEnabled) {
            val targetVol = resolveVolumeTarget(newConfig)
            if (!wasVolumeLocked) {
                registerVolumeReceiver()
            }
            enforceVolume(targetVol)
        } else if (wasVolumeLocked) {
            unregisterVolumeReceiver()
        }

        // 3. Screen Timeout Lock
        if (newConfig.timeoutLockEnabled && PermissionHelper.canWriteSettings(appContext)) {
            if (!wasTimeoutLocked) {
                captureOriginalTimeoutIfNeeded()
            }
            applyScreenTimeout(newConfig.timeoutPreset.millis)
        } else if (wasTimeoutLocked) {
            restoreOriginalTimeout()
        }
    }

    fun releaseAll(restoreSystemValues: Boolean) {
        unregisterBrightnessObservers()
        unregisterVolumeReceiver()
        if (restoreSystemValues) {
            restoreOriginalBrightness()
            restoreOriginalTimeout()
        }
    }

    private fun registerBrightnessObservers() {
        if (brightnessObserverRegistered) return
        try {
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                false,
                brightnessObserver
            )
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
                false,
                brightnessModeObserver
            )
            // Android 10+ / OEM ROMs may update float brightness instead of int directly.
            val floatUri = Settings.System.getUriFor(BrightnessScale.SYSTEM_BRIGHTNESS_FLOAT_KEY)
            if (floatUri != null) {
                resolver.registerContentObserver(floatUri, false, brightnessFloatObserver)
            }
            brightnessObserverRegistered = true
        } catch (_: SecurityException) {
            brightnessObserverRegistered = false
        }
    }

    private fun unregisterBrightnessObservers() {
        if (!brightnessObserverRegistered) return
        try {
            resolver.unregisterContentObserver(brightnessObserver)
            resolver.unregisterContentObserver(brightnessModeObserver)
            resolver.unregisterContentObserver(brightnessFloatObserver)
        } catch (_: IllegalArgumentException) {
        } finally {
            brightnessObserverRegistered = false
        }
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiverRegistered) return
        val filter = IntentFilter(ACTION_VOLUME_CHANGED)
        ContextCompat.registerReceiver(
            appContext,
            volumeReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        volumeReceiverRegistered = true
    }

    private fun unregisterVolumeReceiver() {
        if (!volumeReceiverRegistered) return
        try {
            appContext.unregisterReceiver(volumeReceiver)
        } catch (_: IllegalArgumentException) {
        } finally {
            volumeReceiverRegistered = false
        }
    }

    private fun captureOriginalBrightnessIfNeeded() {
        if (prefs.savedBrightnessMode >= 0) return
        try {
            prefs.savedBrightnessMode = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE
            )
            prefs.savedBrightness = BrightnessScale.readCurrentRaw(appContext)
        } catch (_: Settings.SettingNotFoundException) {
        }
    }

    private fun enforceBrightness(targetBrightness: Int) {
        if (!PermissionHelper.canWriteSettings(appContext)) return
        val range = BrightnessScale.detectRange(appContext)
        val clamped = range.clamp(targetBrightness)
        try {
            isApplyingBrightness = true
            val mode = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            if (mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
            if (current != clamped) {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, clamped)
            }
        } catch (_: SecurityException) {
        } finally {
            isApplyingBrightness = false
        }
    }

    private fun restoreOriginalBrightness() {
        val savedMode = prefs.savedBrightnessMode
        val savedValue = prefs.savedBrightness
        prefs.clearSavedBrightness()
        if (savedMode < 0 || !PermissionHelper.canWriteSettings(appContext)) return
        val range = BrightnessScale.detectRange(appContext)
        try {
            isApplyingBrightness = true
            if (savedValue in range.min..range.max) {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, savedValue)
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, savedMode)
        } catch (_: SecurityException) {
        } finally {
            isApplyingBrightness = false
        }
    }

    private fun resolveVolumeTarget(config: GuardConfig): Int {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val boostedTarget = AppVolumeBooster.activeRule?.targetVolume
        if (config.appBoostEnabled && boostedTarget != null && boostedTarget >= 0) {
            return boostedTarget.coerceIn(0, maxVol)
        }
        return if (config.lockedVolume >= 0) {
            config.lockedVolume.coerceIn(0, maxVol)
        } else {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        }
    }

    private fun enforceVolume(targetVolume: Int) {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val clamped = targetVolume.coerceIn(0, maxVol)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (current == clamped) return
        try {
            isApplyingVolume = true
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0)
        } catch (_: SecurityException) {
        } finally {
            isApplyingVolume = false
        }
    }

    private fun captureOriginalTimeoutIfNeeded() {
        if (prefs.savedScreenTimeout >= 0) return
        try {
            prefs.savedScreenTimeout = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_OFF_TIMEOUT
            )
        } catch (_: Settings.SettingNotFoundException) {
        }
    }

    private fun applyScreenTimeout(timeoutMs: Int) {
        if (!PermissionHelper.canWriteSettings(appContext)) return
        try {
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, -1)
            if (current != timeoutMs) {
                Settings.System.putInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs)
            }
        } catch (_: SecurityException) {
        }
    }

    private fun restoreOriginalTimeout() {
        val saved = prefs.savedScreenTimeout
        prefs.clearSavedTimeout()
        if (saved <= 0 || !PermissionHelper.canWriteSettings(appContext)) return
        try {
            Settings.System.putInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, saved)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

        fun getBrightnessRange(context: Context): BrightnessRange =
            BrightnessScale.detectRange(context)

        fun getCurrentSystemBrightness(context: Context): Int =
            BrightnessScale.readCurrentRaw(context)

        fun getCurrentMediaVolume(context: Context): Pair<Int, Int> {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return am.getStreamVolume(AudioManager.STREAM_MUSIC) to
                am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        }
    }
}
