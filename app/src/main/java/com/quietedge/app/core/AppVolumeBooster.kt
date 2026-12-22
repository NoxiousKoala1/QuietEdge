package com.quietedge.app.core

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import com.quietedge.app.data.AppBoostRule
import com.quietedge.app.data.AppBoostRuleCodec
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.GuardPrefs

/**
 * Applies per-app media volume boost and optional global [LoudnessEnhancer] gain (session 0)
 * when a configured target app enters the foreground, restoring the prior volume upon exit.
 *
 * Uses zero polling: driven strictly by `TYPE_WINDOW_STATE_CHANGED` events emitted only when
 * the user switches windows/apps.
 */
object AppVolumeBooster {

    enum class GainSupport {
        UNKNOWN,
        SUPPORTED,
        UNSUPPORTED
    }

    @Volatile
    var gainSupport: GainSupport = GainSupport.UNKNOWN
        private set

    @Volatile
    var activePackage: String? = null
        private set

    @Volatile
    var activeRule: AppBoostRule? = null
        private set

    @Volatile
    private var enhancer: LoudnessEnhancer? = null

    @Volatile
    private var isAdjustingVolume = false

    fun isCurrentlyAdjustingVolume(): Boolean = isAdjustingVolume

    fun onForegroundAppChanged(context: Context, packageName: String) {
        val appContext = context.applicationContext
        if (AppBoostRuleCodec.shouldIgnoreTransientPackage(packageName, appContext.packageName)) {
            return
        }

        val config = GuardState.getConfig(appContext)
        if (!config.appBoostEnabled || config.appBoostRules.isEmpty()) {
            releaseAndRestore(appContext, restoreVolume = true)
            return
        }

        val matchedRule = config.appBoostRules.firstOrNull { it.packageName == packageName }
        if (matchedRule != null) {
            activateRule(appContext, matchedRule)
        } else if (activeRule != null || GuardPrefs(appContext).savedPreBoostVolume >= 0) {
            releaseAndRestore(appContext, restoreVolume = true)
        }
    }

    fun applyConfig(context: Context, config: GuardConfig) {
        val appContext = context.applicationContext
        if (!config.appBoostEnabled || config.appBoostRules.isEmpty()) {
            releaseAndRestore(appContext, restoreVolume = true)
            return
        }

        val currentPkg = activePackage
        if (currentPkg != null) {
            val updatedRule = config.appBoostRules.firstOrNull { it.packageName == currentPkg }
            if (updatedRule != null) {
                activateRule(appContext, updatedRule)
            } else {
                releaseAndRestore(appContext, restoreVolume = true)
            }
        }
    }

    fun releaseAndRestore(context: Context, restoreVolume: Boolean) {
        val appContext = context.applicationContext
        releaseEnhancer()
        activeRule = null
        activePackage = null

        val prefs = GuardPrefs(appContext)
        val saved = prefs.savedPreBoostVolume
        prefs.clearSavedPreBoostVolume()
        if (restoreVolume && saved >= 0) {
            setMediaVolumeSafe(appContext, saved)
        }
    }

    /**
     * Quick non-destructive probe so the UI can show whether the device ROM allows
     * global session-0 [LoudnessEnhancer].
     */
    fun probeGainSupport(): GainSupport {
        if (gainSupport != GainSupport.UNKNOWN) return gainSupport
        var probe: LoudnessEnhancer? = null
        gainSupport = try {
            probe = LoudnessEnhancer(0)
            probe.setTargetGain(0)
            GainSupport.SUPPORTED
        } catch (_: Throwable) {
            GainSupport.UNSUPPORTED
        } finally {
            runCatching { probe?.release() }
        }
        return gainSupport
    }

    private fun activateRule(context: Context, rule: AppBoostRule) {
        val prefs = GuardPrefs(context)
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

        // Save pre-boost volume once when transitioning into a boosted app.
        if (activeRule == null && prefs.savedPreBoostVolume < 0) {
            prefs.savedPreBoostVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        }

        activePackage = rule.packageName
        activeRule = rule

        if (rule.targetVolume >= 0) {
            setMediaVolumeSafe(context, rule.targetVolume.coerceIn(0, maxVol))
        }

        if (rule.loudnessGainMb > 0) {
            applyLoudnessGain(rule.loudnessGainMb)
        } else {
            releaseEnhancer()
        }
    }

    private fun setMediaVolumeSafe(context: Context, target: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val clamped = target.coerceIn(0, maxVol)
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == clamped) return
        try {
            isAdjustingVolume = true
            am.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0)
        } catch (_: SecurityException) {
        } finally {
            isAdjustingVolume = false
        }
    }

    private fun applyLoudnessGain(gainMb: Int) {
        val safeGain = gainMb.coerceIn(0, AppBoostRule.MAX_GAIN_MB)
        try {
            val fx = enhancer ?: LoudnessEnhancer(0).also { enhancer = it }
            fx.setTargetGain(safeGain)
            fx.enabled = true
            gainSupport = GainSupport.SUPPORTED
        } catch (_: Throwable) {
            gainSupport = GainSupport.UNSUPPORTED
            releaseEnhancer()
        }
    }

    private fun releaseEnhancer() {
        val fx = enhancer ?: return
        enhancer = null
        runCatching {
            fx.enabled = false
            fx.release()
        }
    }
}
