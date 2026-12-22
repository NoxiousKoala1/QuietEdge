package com.quietedge.app.data

import android.content.Context
import android.content.res.Resources
import android.provider.Settings
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Mapping curve between raw linear system brightness values and displayed percentage (0-100%).
 *
 * AOSP 9+ uses a logarithmic/gamma curve (`SettingsLib.BrightnessUtils`), where 50% on the
 * system slider corresponds to roughly 8.3% linear hardware brightness (e.g. ~21/255 or ~341/4095).
 */
enum class BrightnessCurve(val id: Int) {
    AOSP_LOG(0),
    LINEAR(1);

    companion object {
        fun fromId(id: Int): BrightnessCurve = entries.firstOrNull { it.id == id } ?: AOSP_LOG
    }
}

/**
 * Real device brightness integer bounds (many OEM ROMs use 0..1023 / 0..2047 / 0..4095).
 */
data class BrightnessRange(
    val min: Int = 1,
    val max: Int = 255
) {
    val span: Int get() = (max - min).coerceAtLeast(1)

    fun clamp(raw: Int): Int = raw.coerceIn(min, max)
}

/**
 * Brightness range detection and perceptual curve conversion helpers.
 */
object BrightnessScale {

    // Exact AOSP SettingsLib BrightnessUtils constants
    private const val GAMMA_SPACE_SPLIT = 0.5f
    private const val LINEAR_SPLIT = 1f / 12f
    private const val A = 0.17883277f
    private const val B = 0.28466892f
    private const val C = 0.55991073f

    private const val KEY_SCREEN_BRIGHTNESS_FLOAT = "screen_brightness_float"

    private val STANDARD_OEM_CEILINGS = intArrayOf(255, 511, 1023, 2047, 4095, 8191, 16383)

    /** Pure math: convert normalized linear brightness [0..1] to perceptual slider [0..1]. */
    fun linearToGamma(linear: Float): Float {
        val v = linear.coerceIn(0f, 1f)
        val gamma = if (v <= LINEAR_SPLIT) {
            sqrt(v * 3f)
        } else {
            A * ln(12f * v - B) + C
        }
        return gamma.coerceIn(0f, 1f)
    }

    /** Pure math: convert perceptual slider [0..1] to normalized linear brightness [0..1]. */
    fun gammaToLinear(gamma: Float): Float {
        val g = gamma.coerceIn(0f, 1f)
        val linear = if (g <= GAMMA_SPACE_SPLIT) {
            (g * g) / 3f
        } else {
            (exp((g - C) / A) + B) / 12f
        }
        return linear.coerceIn(0f, 1f)
    }

    /** Converts a raw integer brightness value into UI percentage [1..100]. */
    fun rawToPercent(raw: Int, range: BrightnessRange, curve: BrightnessCurve): Int {
        val linear = ((range.clamp(raw) - range.min).toFloat() / range.span.toFloat()).coerceIn(0f, 1f)
        val display = when (curve) {
            BrightnessCurve.AOSP_LOG -> linearToGamma(linear)
            BrightnessCurve.LINEAR -> linear
        }
        return (display * 100f).roundToInt().coerceIn(0, 100)
    }

    /** Converts a UI percentage [0..100] into a clamped raw integer value for the device range. */
    fun percentToRaw(percent: Int, range: BrightnessRange, curve: BrightnessCurve): Int {
        val display = (percent.coerceIn(0, 100) / 100f)
        val linear = when (curve) {
            BrightnessCurve.AOSP_LOG -> gammaToLinear(display)
            BrightnessCurve.LINEAR -> display
        }
        return (range.min + linear * range.span).roundToInt().coerceIn(range.min, range.max)
    }

    /**
     * Expands the inferred max brightness ceiling if an observed system integer exceeds it
     * (handles OEM ROMs that hide `config_screenBrightnessSettingMaximum`).
     */
    fun inferCeiling(observedRaw: Int, currentMax: Int): Int {
        val base = currentMax.coerceAtLeast(255)
        if (observedRaw <= base) return base
        return STANDARD_OEM_CEILINGS.firstOrNull { it >= observedRaw } ?: observedRaw
    }

    /**
     * Detects the device's real `Settings.System.SCREEN_BRIGHTNESS` integer range.
     */
    fun detectRange(context: Context): BrightnessRange {
        val sysRes = Resources.getSystem()
        val minId = sysRes.getIdentifier("config_screenBrightnessSettingMinimum", "integer", "android")
        val maxId = sysRes.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")

        val resMin = if (minId != 0) runCatching { sysRes.getInteger(minId) }.getOrDefault(1) else 1
        val resMax = if (maxId != 0) runCatching { sysRes.getInteger(maxId) }.getOrDefault(255) else 255

        val prefs = GuardPrefs(context)
        var maxVal = maxOf(resMax, prefs.detectedMaxBrightness, 255)

        val currentRaw = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()

        if (currentRaw != null && currentRaw > maxVal) {
            maxVal = inferCeiling(currentRaw, maxVal)
        }

        // Also cross-check `screen_brightness_float` (Android 10+) to infer OEM extended scales
        // like 0..2047 or 0..4095 even when resources report 255.
        val currentFloat = readSystemBrightnessFloat(context)
        if (currentRaw != null && currentFloat != null && currentFloat > 0.05f) {
            val estimatedMax = (currentRaw / currentFloat).roundToInt()
            if (estimatedMax > maxVal * 1.4f && estimatedMax <= 16383) {
                maxVal = inferCeiling(estimatedMax, maxVal)
            }
        }

        if (maxVal != prefs.detectedMaxBrightness) {
            prefs.detectedMaxBrightness = maxVal
        }

        val minVal = resMin.coerceIn(0, (maxVal - 1).coerceAtLeast(1))
        return BrightnessRange(min = minVal.coerceAtLeast(1), max = maxVal)
    }

    /** Reads current raw brightness integer safely, falling back to `screen_brightness_float`. */
    fun readCurrentRaw(context: Context, range: BrightnessRange = detectRange(context)): Int {
        val rawInt = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()

        if (rawInt != null) {
            val updatedRange = if (rawInt > range.max) {
                val expanded = inferCeiling(rawInt, range.max)
                GuardPrefs(context).detectedMaxBrightness = expanded
                range.copy(max = expanded)
            } else {
                range
            }
            return updatedRange.clamp(rawInt)
        }

        val rawFloat = readSystemBrightnessFloat(context)
        if (rawFloat != null) {
            return (range.min + rawFloat.coerceIn(0f, 1f) * range.span)
                .roundToInt()
                .coerceIn(range.min, range.max)
        }

        return (range.min + range.span / 2).coerceIn(range.min, range.max)
    }

    fun readSystemBrightnessFloat(context: Context): Float? = runCatching {
        val raw = Settings.System.getString(context.contentResolver, KEY_SCREEN_BRIGHTNESS_FLOAT)
        raw?.toFloatOrNull()?.takeIf { !it.isNaN() && it >= 0f && it <= 1f }
    }.getOrNull()

    const val SYSTEM_BRIGHTNESS_FLOAT_KEY: String = KEY_SCREEN_BRIGHTNESS_FLOAT
}
