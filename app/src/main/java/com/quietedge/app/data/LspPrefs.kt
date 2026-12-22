package com.quietedge.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences

/**
 * World-readable SharedPreferences wrapper compatible with LSPosed New XSharedPreferences (API 93+).
 * Gracefully falls back to MODE_PRIVATE on non-root devices where LSPosed is not active.
 */
class LspPrefs(context: Context) {

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    private val prefs: SharedPreferences = try {
        context.applicationContext.getSharedPreferences(LspConfig.PREFS_NAME, Context.MODE_WORLD_READABLE)
    } catch (_: SecurityException) {
        context.applicationContext.getSharedPreferences(LspConfig.PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun load(): LspConfig = LspConfig(
        blockWindowBrightness = prefs.getBoolean(LspConfig.KEY_BLOCK_WINDOW_BRIGHTNESS, true),
        keepFocusInMultiWindow = prefs.getBoolean(LspConfig.KEY_KEEP_FOCUS_MULTI_WINDOW, true),
        keepFocusAlways = prefs.getBoolean(LspConfig.KEY_KEEP_FOCUS_ALWAYS, false),
        blockAudioFocusLoss = prefs.getBoolean(LspConfig.KEY_BLOCK_AUDIO_FOCUS_LOSS, true),
        blockAutoPause = prefs.getBoolean(LspConfig.KEY_BLOCK_AUTO_PAUSE, true),
        audioVolumeBoostPercent = prefs.getInt(LspConfig.KEY_AUDIO_VOLUME_PERCENT, 100),
        audioGainDb = prefs.getInt(LspConfig.KEY_AUDIO_GAIN_DB, 0)
    ).sanitized()

    fun save(config: LspConfig): LspConfig {
        val c = config.sanitized()
        prefs.edit()
            .putBoolean(LspConfig.KEY_BLOCK_WINDOW_BRIGHTNESS, c.blockWindowBrightness)
            .putBoolean(LspConfig.KEY_KEEP_FOCUS_MULTI_WINDOW, c.keepFocusInMultiWindow)
            .putBoolean(LspConfig.KEY_KEEP_FOCUS_ALWAYS, c.keepFocusAlways)
            .putBoolean(LspConfig.KEY_BLOCK_AUDIO_FOCUS_LOSS, c.blockAudioFocusLoss)
            .putBoolean(LspConfig.KEY_BLOCK_AUTO_PAUSE, c.blockAutoPause)
            .putInt(LspConfig.KEY_AUDIO_VOLUME_PERCENT, c.audioVolumeBoostPercent)
            .putInt(LspConfig.KEY_AUDIO_GAIN_DB, c.audioGainDb)
            .apply()
        return c
    }
}
