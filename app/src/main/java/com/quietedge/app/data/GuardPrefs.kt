package com.quietedge.app.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight SharedPreferences wrapper with zero reflection and instant commit/apply.
 */
class GuardPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): GuardConfig = GuardConfig(
        overlayEnabled = prefs.getBoolean(KEY_OVERLAY_ENABLED, false),
        topZoneMode = TopZoneMode.fromId(prefs.getInt(KEY_TOP_ZONE_MODE, TopZoneMode.CORNERS.id)),
        topHeightDp = prefs.getInt(KEY_TOP_HEIGHT_DP, GuardConfig.DEFAULT_TOP_HEIGHT_DP),
        topWidthPercent = prefs.getInt(KEY_TOP_WIDTH_PERCENT, GuardConfig.DEFAULT_TOP_WIDTH_PERCENT),
        sideShieldEnabled = prefs.getBoolean(KEY_SIDE_SHIELD_ENABLED, false),
        sideWidthDp = prefs.getInt(KEY_SIDE_WIDTH_DP, GuardConfig.DEFAULT_SIDE_WIDTH_DP),
        avoidBackGesture = prefs.getBoolean(KEY_AVOID_BACK_GESTURE, true),
        showPreviewTint = prefs.getBoolean(KEY_SHOW_PREVIEW_TINT, false),
        autoExpandShade = prefs.getBoolean(KEY_AUTO_EXPAND_SHADE, true),
        dimOverlayEnabled = prefs.getBoolean(KEY_DIM_OVERLAY_ENABLED, false),
        dimOverlayPercent = prefs.getInt(KEY_DIM_OVERLAY_PERCENT, GuardConfig.DEFAULT_DIM_PERCENT),
        brightnessLockEnabled = prefs.getBoolean(KEY_BRIGHTNESS_LOCK_ENABLED, false),
        lockedBrightness = prefs.getInt(KEY_LOCKED_BRIGHTNESS, GuardConfig.DEFAULT_BRIGHTNESS),
        brightnessCurve = BrightnessCurve.fromId(prefs.getInt(KEY_BRIGHTNESS_CURVE, BrightnessCurve.AOSP_LOG.id)),
        volumeLockEnabled = prefs.getBoolean(KEY_VOLUME_LOCK_ENABLED, false),
        lockedVolume = prefs.getInt(KEY_LOCKED_VOLUME, -1),
        timeoutLockEnabled = prefs.getBoolean(KEY_TIMEOUT_LOCK_ENABLED, false),
        timeoutPreset = TimeoutPreset.fromId(prefs.getInt(KEY_TIMEOUT_PRESET, TimeoutPreset.MIN_30.id)),
        appBoostEnabled = prefs.getBoolean(KEY_APP_BOOST_ENABLED, false),
        appBoostRules = AppBoostRuleCodec.decode(prefs.getString(KEY_APP_BOOST_RULES, "") ?: ""),
        tileIncludeTimeout = prefs.getBoolean(KEY_TILE_INCLUDE_TIMEOUT, false)
    ).sanitized()

    fun save(config: GuardConfig) {
        val c = config.sanitized()
        prefs.edit()
            .putBoolean(KEY_OVERLAY_ENABLED, c.overlayEnabled)
            .putInt(KEY_TOP_ZONE_MODE, c.topZoneMode.id)
            .putInt(KEY_TOP_HEIGHT_DP, c.topHeightDp)
            .putInt(KEY_TOP_WIDTH_PERCENT, c.topWidthPercent)
            .putBoolean(KEY_SIDE_SHIELD_ENABLED, c.sideShieldEnabled)
            .putInt(KEY_SIDE_WIDTH_DP, c.sideWidthDp)
            .putBoolean(KEY_AVOID_BACK_GESTURE, c.avoidBackGesture)
            .putBoolean(KEY_SHOW_PREVIEW_TINT, c.showPreviewTint)
            .putBoolean(KEY_AUTO_EXPAND_SHADE, c.autoExpandShade)
            .putBoolean(KEY_DIM_OVERLAY_ENABLED, c.dimOverlayEnabled)
            .putInt(KEY_DIM_OVERLAY_PERCENT, c.dimOverlayPercent)
            .putBoolean(KEY_BRIGHTNESS_LOCK_ENABLED, c.brightnessLockEnabled)
            .putInt(KEY_LOCKED_BRIGHTNESS, c.lockedBrightness)
            .putInt(KEY_BRIGHTNESS_CURVE, c.brightnessCurve.id)
            .putBoolean(KEY_VOLUME_LOCK_ENABLED, c.volumeLockEnabled)
            .putInt(KEY_LOCKED_VOLUME, c.lockedVolume)
            .putBoolean(KEY_TIMEOUT_LOCK_ENABLED, c.timeoutLockEnabled)
            .putInt(KEY_TIMEOUT_PRESET, c.timeoutPreset.id)
            .putBoolean(KEY_APP_BOOST_ENABLED, c.appBoostEnabled)
            .putString(KEY_APP_BOOST_RULES, AppBoostRuleCodec.encode(c.appBoostRules))
            .putBoolean(KEY_TILE_INCLUDE_TIMEOUT, c.tileIncludeTimeout)
            .apply()
    }

    var detectedMaxBrightness: Int
        get() = prefs.getInt(KEY_DETECTED_MAX_BRIGHTNESS, GuardConfig.MAX_BRIGHTNESS)
        set(value) = prefs.edit()
            .putInt(KEY_DETECTED_MAX_BRIGHTNESS, value.coerceIn(255, GuardConfig.MAX_BRIGHTNESS_CEILING))
            .apply()

    // Saved original system values so unlocking restores the user's prior state cleanly.
    var savedBrightnessMode: Int
        get() = prefs.getInt(KEY_SAVED_BRIGHTNESS_MODE, -1)
        set(value) = prefs.edit().putInt(KEY_SAVED_BRIGHTNESS_MODE, value).apply()

    var savedBrightness: Int
        get() = prefs.getInt(KEY_SAVED_BRIGHTNESS, -1)
        set(value) = prefs.edit().putInt(KEY_SAVED_BRIGHTNESS, value).apply()

    var savedScreenTimeout: Int
        get() = prefs.getInt(KEY_SAVED_SCREEN_TIMEOUT, -1)
        set(value) = prefs.edit().putInt(KEY_SAVED_SCREEN_TIMEOUT, value).apply()

    var savedPreBoostVolume: Int
        get() = prefs.getInt(KEY_SAVED_PRE_BOOST_VOLUME, -1)
        set(value) = prefs.edit().putInt(KEY_SAVED_PRE_BOOST_VOLUME, value).apply()

    fun clearSavedBrightness() {
        prefs.edit()
            .remove(KEY_SAVED_BRIGHTNESS_MODE)
            .remove(KEY_SAVED_BRIGHTNESS)
            .apply()
    }

    fun clearSavedTimeout() {
        prefs.edit().remove(KEY_SAVED_SCREEN_TIMEOUT).apply()
    }

    fun clearSavedPreBoostVolume() {
        prefs.edit().remove(KEY_SAVED_PRE_BOOST_VOLUME).apply()
    }

    companion object {
        private const val PREFS_NAME = "quiet_edge_prefs"

        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_TOP_ZONE_MODE = "top_zone_mode"
        private const val KEY_TOP_HEIGHT_DP = "top_height_dp"
        private const val KEY_TOP_WIDTH_PERCENT = "top_width_percent"
        private const val KEY_SIDE_SHIELD_ENABLED = "side_shield_enabled"
        private const val KEY_SIDE_WIDTH_DP = "side_width_dp"
        private const val KEY_AVOID_BACK_GESTURE = "avoid_back_gesture"
        private const val KEY_SHOW_PREVIEW_TINT = "show_preview_tint"
        private const val KEY_AUTO_EXPAND_SHADE = "auto_expand_shade"
        private const val KEY_DIM_OVERLAY_ENABLED = "dim_overlay_enabled"
        private const val KEY_DIM_OVERLAY_PERCENT = "dim_overlay_percent"

        private const val KEY_BRIGHTNESS_LOCK_ENABLED = "brightness_lock_enabled"
        private const val KEY_LOCKED_BRIGHTNESS = "locked_brightness"
        private const val KEY_BRIGHTNESS_CURVE = "brightness_curve"
        private const val KEY_VOLUME_LOCK_ENABLED = "volume_lock_enabled"
        private const val KEY_LOCKED_VOLUME = "locked_volume"
        private const val KEY_TIMEOUT_LOCK_ENABLED = "timeout_lock_enabled"
        private const val KEY_TIMEOUT_PRESET = "timeout_preset"
        private const val KEY_APP_BOOST_ENABLED = "app_boost_enabled"
        private const val KEY_APP_BOOST_RULES = "app_boost_rules"
        private const val KEY_TILE_INCLUDE_TIMEOUT = "tile_include_timeout"

        private const val KEY_DETECTED_MAX_BRIGHTNESS = "detected_max_brightness"
        private const val KEY_SAVED_BRIGHTNESS_MODE = "saved_brightness_mode"
        private const val KEY_SAVED_BRIGHTNESS = "saved_brightness"
        private const val KEY_SAVED_SCREEN_TIMEOUT = "saved_screen_timeout"
        private const val KEY_SAVED_PRE_BOOST_VOLUME = "saved_pre_boost_volume"
    }
}
