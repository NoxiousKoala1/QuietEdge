package com.quietedge.app.data

import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Configuration shared from QuietEdge UI to hooked target video apps via LSPosed
 * New XSharedPreferences (`quiet_edge_lsp.xml`).
 */
data class LspConfig(
    val blockWindowBrightness: Boolean = true,
    val keepFocusInMultiWindow: Boolean = true,
    val keepFocusAlways: Boolean = false,
    val blockAudioFocusLoss: Boolean = true,
    val blockAutoPause: Boolean = true,
    val audioVolumeBoostPercent: Int = 100, // 100..250%
    val audioGainDb: Int = 0                // 0..15 dB on private audioSessionId LoudnessEnhancer
) {
    fun sanitized(): LspConfig = copy(
        audioVolumeBoostPercent = audioVolumeBoostPercent.coerceIn(MIN_VOLUME_PERCENT, MAX_VOLUME_PERCENT),
        audioGainDb = audioGainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
    )

    companion object {
        const val PREFS_NAME = "quiet_edge_lsp"

        const val KEY_BLOCK_WINDOW_BRIGHTNESS = "block_window_brightness"
        const val KEY_KEEP_FOCUS_MULTI_WINDOW = "keep_focus_multi_window"
        const val KEY_KEEP_FOCUS_ALWAYS = "keep_focus_always"
        const val KEY_BLOCK_AUDIO_FOCUS_LOSS = "block_audio_focus_loss"
        const val KEY_BLOCK_AUTO_PAUSE = "block_auto_pause"
        const val KEY_AUDIO_VOLUME_PERCENT = "audio_volume_percent"
        const val KEY_AUDIO_GAIN_DB = "audio_gain_db"

        const val MIN_VOLUME_PERCENT = 100
        const val MAX_VOLUME_PERCENT = 250
        const val MIN_GAIN_DB = 0
        const val MAX_GAIN_DB = 15
        const val MAX_TOTAL_GAIN_MB = 1800 // +18 dB absolute hard ceiling for speaker safety
        const val AUTO_PAUSE_WINDOW_MS = 1200L
    }
}

/**
 * Pure Kotlin math & decision helpers for LSPosed hooks (100% JVM unit-testable).
 */
object LspMath {

    /** AudioManager focus loss constants (duplicated to keep pure JVM test compatibility). */
    const val AUDIOFOCUS_LOSS = -1
    const val AUDIOFOCUS_LOSS_TRANSIENT = -2
    const val AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK = -3

    private val LIFECYCLE_PAUSE_TOKENS = arrayOf(
        "onPause",
        "onStop",
        "performPause",
        "performStop",
        "onWindowFocusChanged",
        "onTopResumedActivityChanged",
        "onAudioFocusChange",
        "handleLifecycleEvent",
        "dispatchPause"
    )

    fun shouldSuppressFocusLoss(
        keepFocusAlways: Boolean,
        keepFocusInMultiWindow: Boolean,
        isInMultiWindow: Boolean,
        isInPip: Boolean
    ): Boolean {
        if (keepFocusAlways) return true
        return keepFocusInMultiWindow && (isInMultiWindow || isInPip)
    }

    /**
     * Detects OEM freeform/small-window modes (e.g. HyperOS/ColorOS/OriginOS) from Configuration text
     * even when `Activity.isInMultiWindowMode()` reports false.
     */
    fun isMultiWindowConfigString(configText: String): Boolean {
        val lower = configText.lowercase()
        return lower.contains("freeform") ||
            lower.contains("multi-window") ||
            lower.contains("multiwindow") ||
            lower.contains("pinned") ||
            lower.contains("mwmode") ||
            lower.contains("mwindowingmode=5") || // WINDOWING_MODE_FREEFORM
            lower.contains("mwindowingmode=6") || // WINDOWING_MODE_MULTI_WINDOW
            lower.contains("mwindowingmode=2")    // WINDOWING_MODE_PINNED (PiP)
    }

    fun isAudioFocusLoss(focusChange: Int): Boolean =
        focusChange == AUDIOFOCUS_LOSS ||
            focusChange == AUDIOFOCUS_LOSS_TRANSIENT ||
            focusChange == AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK

    /**
     * Determines whether a player `pause()` / `setPlayWhenReady(false)` call was triggered
     * automatically by a lifecycle/focus-loss event rather than by the user tapping Pause.
     */
    fun shouldBlockPlayerPause(
        blockAutoPause: Boolean,
        focusProtectionActive: Boolean,
        nowMs: Long,
        lastAutoPauseEventMs: Long,
        stackMethodNames: Iterable<String>,
        windowMs: Long = LspConfig.AUTO_PAUSE_WINDOW_MS
    ): Boolean {
        if (!blockAutoPause || !focusProtectionActive) return false
        if (lastAutoPauseEventMs > 0L && (nowMs - lastAutoPauseEventMs) in 0L..windowMs) {
            return true
        }
        return stackMethodNames.any { method ->
            LIFECYCLE_PAUSE_TOKENS.any { token -> method.contains(token) }
        }
    }

    /**
     * Scales an app-internal track volume [0..1] by boost percent (100..250%), clamped safely to [0..1].
     * Zero volume (muted) stays zero.
     */
    fun scaleVolume(requested: Float, volumeBoostPercent: Int): Float {
        if (requested <= 0f) return 0f
        val mult = (volumeBoostPercent.coerceIn(
            LspConfig.MIN_VOLUME_PERCENT,
            LspConfig.MAX_VOLUME_PERCENT
        ) / 100f)
        return (requested * mult).coerceIn(0f, 1f)
    }

    /**
     * Computes total LoudnessEnhancer gain in millibels (mB = 100 * dB), combining explicit
     * dB boost with any overflow headroom above 100% software volume scaling.
     */
    fun effectiveGainMb(audioGainDb: Int, volumeBoostPercent: Int): Int {
        val baseMb = audioGainDb.coerceIn(LspConfig.MIN_GAIN_DB, LspConfig.MAX_GAIN_DB) * 100
        val mult = volumeBoostPercent.coerceIn(
            LspConfig.MIN_VOLUME_PERCENT,
            LspConfig.MAX_VOLUME_PERCENT
        ) / 100.0
        val overflowMb = if (mult > 1.0) {
            (20.0 * log10(mult) * 100.0).roundToInt()
        } else {
            0
        }
        return (baseMb + overflowMb).coerceIn(0, LspConfig.MAX_TOTAL_GAIN_MB)
    }
}
