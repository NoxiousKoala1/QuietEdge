package com.quietedge.app.xposed

import android.app.Activity
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.view.Window
import android.view.WindowManager
import com.quietedge.app.data.LspConfig
import com.quietedge.app.data.LspMath
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.ConcurrentHashMap

/**
 * LSPosed module entry point (only executes inside apps enabled in LSPosed Scope).
 *
 * Capabilities:
 * 1. Prevents video apps from overriding `window.attributes.screenBrightness`.
 * 2. Keeps playback active in split-screen / freeform / PiP (or always) by suppressing
 *    window focus loss, top-resumed loss, and AudioFocus loss callbacks (never crashes onPause).
 * 3. True per-app audio boost: multiplies internal AudioTrack/MediaPlayer volume AND attaches
 *    a private `LoudnessEnhancer(audioSessionId)` solely to the target app's own sessions.
 */
class QuietEdgeHook : IXposedHookLoadPackage {

    private var xPrefs: XSharedPreferences? = null

    @Volatile
    private var lastConfigReloadMs = 0L

    @Volatile
    private var cachedConfig: LspConfig = LspConfig()

    private val hookedFocusListenerClasses = ConcurrentHashMap.newKeySet<Class<*>>()
    private val sessionEnhancers = ConcurrentHashMap<Int, LoudnessEnhancer>()

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == SELF_PACKAGE) {
            hookSelfStatus(lpparam)
            return
        }

        // Load module preferences lazily via LSPosed New XSharedPreferences (API 93+).
        xPrefs = runCatching {
            XSharedPreferences(SELF_PACKAGE, LspConfig.PREFS_NAME).apply {
                makeWorldReadable()
            }
        }.getOrNull()
        readConfig(force = true)

        hookWindowBrightness()
        hookWindowFocus()
        hookAudioFocusLoss()
        hookPerAppAudioBoost()
    }

    private fun readConfig(force: Boolean = false): LspConfig {
        val now = System.currentTimeMillis()
        if (!force && now - lastConfigReloadMs < CONFIG_RELOAD_DEBOUNCE_MS) {
            return cachedConfig
        }
        lastConfigReloadMs = now
        val prefs = xPrefs ?: return cachedConfig
        runCatching { prefs.reload() }
        val loaded = LspConfig(
            blockWindowBrightness = prefs.getBoolean(LspConfig.KEY_BLOCK_WINDOW_BRIGHTNESS, true),
            keepFocusInMultiWindow = prefs.getBoolean(LspConfig.KEY_KEEP_FOCUS_MULTI_WINDOW, true),
            keepFocusAlways = prefs.getBoolean(LspConfig.KEY_KEEP_FOCUS_ALWAYS, false),
            blockAudioFocusLoss = prefs.getBoolean(LspConfig.KEY_BLOCK_AUDIO_FOCUS_LOSS, true),
            audioVolumeBoostPercent = prefs.getInt(LspConfig.KEY_AUDIO_VOLUME_PERCENT, 100),
            audioGainDb = prefs.getInt(LspConfig.KEY_AUDIO_GAIN_DB, 0)
        ).sanitized()
        cachedConfig = loaded
        return loaded
    }

    private fun hookSelfStatus(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                "com.quietedge.app.xposed.LspModuleStatus",
                lpparam.classLoader,
                "isActivated",
                XC_MethodReplacement.returnConstant(true)
            )
        }
    }

    // 1. Completely block app-level window brightness overrides.
    private fun hookWindowBrightness() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                Window::class.java,
                "setAttributes",
                WindowManager.LayoutParams::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = readConfig()
                        if (!cfg.blockWindowBrightness) return
                        val lp = param.args[0] as? WindowManager.LayoutParams ?: return
                        if (lp.screenBrightness >= 0f) {
                            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        }
                    }
                }
            )
        }.onFailure { XposedBridge.log("QuietEdge: setAttributes hook failed: ${it.message}") }
    }

    // 2. Prevent focus-loss pausing safely (never swallows Activity.onPause() itself to avoid SuperNotCalledException).
    private fun hookWindowFocus() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onWindowFocusChanged",
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val hasFocus = param.args[0] as? Boolean ?: return
                        if (hasFocus) return
                        val activity = param.thisObject as? Activity ?: return
                        if (shouldKeepFocus(activity, readConfig(force = true))) {
                            param.args[0] = true
                        }
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "hasWindowFocus",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val hasFocus = param.result as? Boolean ?: return
                        if (hasFocus) return
                        val activity = param.thisObject as? Activity ?: return
                        if (shouldKeepFocus(activity, readConfig())) {
                            param.result = true
                        }
                    }
                }
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    Activity::class.java,
                    "onTopResumedActivityChanged",
                    Boolean::class.javaPrimitiveType,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val isTop = param.args[0] as? Boolean ?: return
                            if (isTop) return
                            val activity = param.thisObject as? Activity ?: return
                            if (shouldKeepFocus(activity, readConfig(force = true))) {
                                param.result = null
                            }
                        }
                    }
                )
            }
        }
    }

    private fun shouldKeepFocus(activity: Activity, cfg: LspConfig): Boolean {
        val multiWindow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { activity.isInMultiWindowMode }.getOrDefault(false)
        } else {
            false
        }
        val pip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { activity.isInPictureInPictureMode }.getOrDefault(false)
        } else {
            false
        }
        return LspMath.shouldSuppressFocusLoss(
            keepFocusAlways = cfg.keepFocusAlways,
            keepFocusInMultiWindow = cfg.keepFocusInMultiWindow,
            isInMultiWindow = multiWindow,
            isInPip = pip
        )
    }

    // 3. Suppress AUDIOFOCUS_LOSS / TRANSIENT / CAN_DUCK callbacks on the target app's listeners.
    private fun hookAudioFocusLoss() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                AudioManager::class.java,
                "requestAudioFocus",
                AudioManager.OnAudioFocusChangeListener::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val listener = param.args[0] as? AudioManager.OnAudioFocusChangeListener ?: return
                        hookFocusListenerClass(listener.javaClass)
                    }
                }
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    AudioManager::class.java,
                    "requestAudioFocus",
                    AudioFocusRequest::class.java,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val req = param.args[0] as? AudioFocusRequest ?: return
                            val listener = runCatching {
                                XposedHelpers.getObjectField(req, "mFocusListener")
                                    as? AudioManager.OnAudioFocusChangeListener
                            }.getOrNull() ?: return
                            hookFocusListenerClass(listener.javaClass)
                        }
                    }
                )
            }
        }
    }

    private fun hookFocusListenerClass(listenerClass: Class<*>) {
        if (!hookedFocusListenerClasses.add(listenerClass)) return
        runCatching {
            XposedHelpers.findAndHookMethod(
                listenerClass,
                "onAudioFocusChange",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = readConfig()
                        if (!cfg.blockAudioFocusLoss) return
                        val focusChange = param.args[0] as? Int ?: return
                        if (LspMath.isAudioFocusLoss(focusChange)) {
                            param.result = null
                        }
                    }
                }
            )
        }
    }

    // 4. True per-app audio boost via internal volume scaling + private audioSessionId LoudnessEnhancer.
    private fun hookPerAppAudioBoost() {
        // AudioTrack.setVolume(float gain)
        runCatching {
            XposedHelpers.findAndHookMethod(
                AudioTrack::class.java,
                "setVolume",
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = readConfig()
                        if (cfg.audioVolumeBoostPercent <= 100) return
                        val vol = param.args[0] as? Float ?: return
                        param.args[0] = LspMath.scaleVolume(vol, cfg.audioVolumeBoostPercent)
                    }
                }
            )
        }

        // AudioTrack.setStereoVolume(float left, float right)
        runCatching {
            XposedHelpers.findAndHookMethod(
                AudioTrack::class.java,
                "setStereoVolume",
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = readConfig()
                        if (cfg.audioVolumeBoostPercent <= 100) return
                        val left = param.args[0] as? Float ?: return
                        val right = param.args[1] as? Float ?: return
                        param.args[0] = LspMath.scaleVolume(left, cfg.audioVolumeBoostPercent)
                        param.args[1] = LspMath.scaleVolume(right, cfg.audioVolumeBoostPercent)
                    }
                }
            )
        }

        // MediaPlayer.setVolume(float left, float right)
        runCatching {
            XposedHelpers.findAndHookMethod(
                MediaPlayer::class.java,
                "setVolume",
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = readConfig()
                        if (cfg.audioVolumeBoostPercent <= 100) return
                        val left = param.args[0] as? Float ?: return
                        val right = param.args[1] as? Float ?: return
                        param.args[0] = LspMath.scaleVolume(left, cfg.audioVolumeBoostPercent)
                        param.args[1] = LspMath.scaleVolume(right, cfg.audioVolumeBoostPercent)
                    }
                }
            )
        }

        // Private AudioSession LoudnessEnhancer on AudioTrack.play() / release()
        runCatching {
            XposedHelpers.findAndHookMethod(
                AudioTrack::class.java,
                "play",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val track = param.thisObject as? AudioTrack ?: return
                        val sessionId = runCatching { track.audioSessionId }.getOrDefault(0)
                        syncSessionEnhancer(sessionId, readConfig(force = true))
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                AudioTrack::class.java,
                "release",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val track = param.thisObject as? AudioTrack ?: return
                        val sessionId = runCatching { track.audioSessionId }.getOrDefault(0)
                        releaseSessionEnhancer(sessionId)
                    }
                }
            )
        }

        // Private AudioSession LoudnessEnhancer on MediaPlayer.start() / release()
        runCatching {
            XposedHelpers.findAndHookMethod(
                MediaPlayer::class.java,
                "start",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val player = param.thisObject as? MediaPlayer ?: return
                        val sessionId = runCatching { player.audioSessionId }.getOrDefault(0)
                        syncSessionEnhancer(sessionId, readConfig(force = true))
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                MediaPlayer::class.java,
                "release",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val player = param.thisObject as? MediaPlayer ?: return
                        val sessionId = runCatching { player.audioSessionId }.getOrDefault(0)
                        releaseSessionEnhancer(sessionId)
                    }
                }
            )
        }
    }

    private fun syncSessionEnhancer(sessionId: Int, cfg: LspConfig) {
        if (sessionId <= 0) return
        val totalGainMb = LspMath.effectiveGainMb(cfg.audioGainDb, cfg.audioVolumeBoostPercent)
        if (totalGainMb <= 0) {
            releaseSessionEnhancer(sessionId)
            return
        }

        runCatching {
            val fx = sessionEnhancers[sessionId] ?: LoudnessEnhancer(sessionId).also {
                sessionEnhancers[sessionId] = it
            }
            fx.setTargetGain(totalGainMb)
            fx.enabled = true
        }.onFailure {
            releaseSessionEnhancer(sessionId)
        }
    }

    private fun releaseSessionEnhancer(sessionId: Int) {
        if (sessionId <= 0) return
        val fx = sessionEnhancers.remove(sessionId) ?: return
        runCatching {
            fx.enabled = false
            fx.release()
        }
    }

    companion object {
        private const val SELF_PACKAGE = "com.quietedge.app"
        private const val CONFIG_RELOAD_DEBOUNCE_MS = 1500L
    }
}
