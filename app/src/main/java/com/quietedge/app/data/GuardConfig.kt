package com.quietedge.app.data

/**
 * Top swipe-down guard coverage mode.
 */
enum class TopZoneMode(val id: Int) {
    CORNERS(0),      // Left & right upper corners (ideal for video apps)
    FULL_TOP(1),     // Full top edge bar
    LEFT_ONLY(2),    // Upper-left corner only
    RIGHT_ONLY(3);   // Upper-right corner only

    companion object {
        fun fromId(id: Int): TopZoneMode = entries.firstOrNull { it.id == id } ?: CORNERS
    }
}

/**
 * Preset duration for screen timeout lock.
 */
enum class TimeoutPreset(val id: Int, val millis: Int) {
    MIN_15(0, 15 * 60 * 1000),
    MIN_30(1, 30 * 60 * 1000),
    ALWAYS_ON(2, Int.MAX_VALUE);

    companion object {
        fun fromId(id: Int): TimeoutPreset = entries.firstOrNull { it.id == id } ?: MIN_30
    }
}

/**
 * Immutable snapshot of all user configuration and active toggle states.
 */
data class GuardConfig(
    // Overlay guard
    val overlayEnabled: Boolean = false,
    val topZoneMode: TopZoneMode = TopZoneMode.CORNERS,
    val topHeightDp: Int = DEFAULT_TOP_HEIGHT_DP,
    val topWidthPercent: Int = DEFAULT_TOP_WIDTH_PERCENT,
    val sideShieldEnabled: Boolean = false,
    val sideWidthDp: Int = DEFAULT_SIDE_WIDTH_DP,
    val avoidBackGesture: Boolean = true,
    val showPreviewTint: Boolean = false,
    val autoExpandShade: Boolean = true,

    // System locks
    val brightnessLockEnabled: Boolean = false,
    val lockedBrightness: Int = DEFAULT_BRIGHTNESS,
    val volumeLockEnabled: Boolean = false,
    val lockedVolume: Int = -1, // -1 means capture current when enabled
    val timeoutLockEnabled: Boolean = false,
    val timeoutPreset: TimeoutPreset = TimeoutPreset.MIN_30,

    // Quick Settings Lock tile preference: which locks it toggles
    val tileIncludeTimeout: Boolean = false
) {
    val anyLockEnabled: Boolean
        get() = brightnessLockEnabled || volumeLockEnabled || timeoutLockEnabled

    val anyFeatureEnabled: Boolean
        get() = overlayEnabled || anyLockEnabled

    fun sanitized(): GuardConfig = copy(
        topHeightDp = topHeightDp.coerceIn(MIN_TOP_HEIGHT_DP, MAX_TOP_HEIGHT_DP),
        topWidthPercent = topWidthPercent.coerceIn(MIN_TOP_WIDTH_PERCENT, MAX_TOP_WIDTH_PERCENT),
        sideWidthDp = sideWidthDp.coerceIn(MIN_SIDE_WIDTH_DP, MAX_SIDE_WIDTH_DP),
        lockedBrightness = lockedBrightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
    )

    companion object {
        const val MIN_TOP_HEIGHT_DP = 24
        const val MAX_TOP_HEIGHT_DP = 96
        const val DEFAULT_TOP_HEIGHT_DP = 48

        const val MIN_TOP_WIDTH_PERCENT = 20
        const val MAX_TOP_WIDTH_PERCENT = 50
        const val DEFAULT_TOP_WIDTH_PERCENT = 38

        const val MIN_SIDE_WIDTH_DP = 8
        const val MAX_SIDE_WIDTH_DP = 44
        const val DEFAULT_SIDE_WIDTH_DP = 18

        const val MIN_BRIGHTNESS = 1
        const val MAX_BRIGHTNESS = 255
        const val DEFAULT_BRIGHTNESS = 128
    }
}
