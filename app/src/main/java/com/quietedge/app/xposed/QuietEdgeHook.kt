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
import android.widget.VideoView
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
 * QuietEdge v2.1.0 LSPosed module entry point (executes ONLY inside apps enabled in LSPosed Scope).
 *
 * 3-layer crash-safe anti-pause protection:
 * 1. Focus & OEM multi-window detection (`onWindowFocusChanged`, `hasWindowFocus`, `onTopResumedActivityChanged`,
 *    plus Configuration `freeform`/`mWindowingMode` detection for HyperOS/ColorOS/OriginOS small windows).
 * 2. Safe lifecycle guard (records timestamp in `onPause`/`onStop` without ever breaking `super.onPause()`,
 *    and suppresses AndroidX `LifecycleRegistry.handleLifecycleEvent(ON_PAUSE)`).
 * 3. Smart automatic player pause blocker (`MediaPlayer.pause`, `AudioTrack.pause`, `VideoView.pause`,
 *    Media3/ExoPlayer2 `setPlayWhenReady(false)`, IjkMediaPlayer `pause`/`_pause`) — blocks ONLY pauses
 *    triggered during a focus-loss/lifecycle window or lifecycle call stack so manual Pause still works!
 *
 * Plus:
 * - Blocks `Window.setAttributes()` screenBrightness overrides.
 * - True per-app audio boost via internal volume scaling + private `audioSessionId` LoudnessEnhancer.
 */
class QuietEdgeHook : IXposedHookLoadPackage {

    private var xPrefs: XSharedPreferences? = null

    @Volatile
    private var lastConfigReloadMs = 0L

    @Volatile
    private var cachedConfig: LspConfig = LspConfig()

    @Volatile
    private var lastAutoPauseEventMs = 0L

    @Volatile
    private var lastFocusProtectionActive = false

    private val hookedFocusListenerClasses = ConcurrentHashMap.newKeySet<Class<*>>()
    private val sessionEnhancers = ConcurrentHashMap<Int, LoudnessEnhancer>()

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == SELF_PACKAGE) {
            hookSelfStatus(lpparam)
            return
        }

        xPrefs = runCatching {
            XSharedPreferences(SELF_PACKAGE, LspConfig.PREFS_NAME).apply {
                makeWorldReadable()
            }
        }.getOrNull()
        val cfg = readConfig(force = true)

        XposedBridge.log(
            "QuietEdge v2.1.0 loaded in ${lpparam.packageName} " +
                "(multiWin=${cfg.keepFocusInMultiWindow}, always=${cfg.keepFocusAlways}, " +
                "autoPause=${cfg.blockAutoPause}, audioFocus=${cfg.blockAudioFocusLoss}, " +
                "vol=${cfg.audioVolumeBoostPercent}%, gain=+${cfg.audioGainDb}dB)"
        )

        hookWindowBrightness()
        hookWindowFocusAndLifecycle()
        hookAndroidXLifecycle(lpparam.classLoader)
        hookAudioFocusLoss()
        hookPlayerAutoPause(lpparam.classLoader)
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
            blockAutoPause = prefs.getBoolean(LspConfig.KEY_BLOCK_AUTO_PAUSE, true),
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
        }
    }

    // 2. Focus & lifecycle shield (records auto-pause window without ever breaking super.onPause()).
    private fun hookWindowFocusAndLifecycle() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onPause",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? Activity ?: return
                        val cfg = readConfig(force = true)
                        if (shouldKeepFocus(activity, cfg)) {
                            markAutoPauseWindow(active = true, reason = "Activity.onPause")
                        } else {
                            lastFocusProtectionActive = false
                        }
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onStop",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? Activity ?: return
                        val cfg = readConfig(force = true)
                        if (shouldKeepFocus(activity, cfg)) {
                            markAutoPauseWindow(active = true, reason = "Activity.onStop")
                        }
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Activity::class.java,
                "onWindowFocusChanged",
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val hasFocus = param.args[0] as? Boolean ?: return
                        val activity = param.thisObject as? Activity ?: return
                        if (hasFocus) {
                            // Clear pause guard when returning cleanly to focus.
                            lastAutoPauseEventMs = 0L
                            return
                        }
                        val cfg = readConfig(force = true)
                        if (shouldKeepFocus(activity, cfg)) {
                            markAutoPauseWindow(active = true, reason = "onWindowFocusChanged(false)")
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
                            val activity = param.thisObject as? Activity ?: return
                            if (isTop) {
                                lastAutoPauseEventMs = 0L
                                return
                            }
                            if (shouldKeepFocus(activity, readConfig(force = true))) {
                                markAutoPauseWindow(active = true, reason = "onTopResumedActivityChanged(false)")
                                param.result = null
                            }
                        }
                    }
                )
            }
        }
    }

    // Suppress AndroidX LifecycleRegistry ON_PAUSE (and ON_STOP in keepFocusAlways) for Lifecycle-aware players.
    private fun hookAndroidXLifecycle(classLoader: ClassLoader) {
        val registryClass = XposedHelpers.findClassIfExists(
            "androidx.lifecycle.LifecycleRegistry",
            classLoader
        ) ?: return
        val eventClass = XposedHelpers.findClassIfExists(
            "androidx.lifecycle.Lifecycle\$Event",
            classLoader
        ) ?: return

        runCatching {
            XposedHelpers.findAndHookMethod(
                registryClass,
                "handleLifecycleEvent",
                eventClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = readConfig()
                        val eventName = (param.args[0] as? Enum<*>)?.name ?: return
                        if (eventName == "ON_PAUSE" && (lastFocusProtectionActive || cfg.keepFocusAlways)) {
                            markAutoPauseWindow(active = true, reason = "Lifecycle.ON_PAUSE")
                            param.result = null
                        } else if (eventName == "ON_STOP" && cfg.keepFocusAlways) {
                            markAutoPauseWindow(active = true, reason = "Lifecycle.ON_STOP")
                            param.result = null
                        }
                    }
                }
            )
        }
    }

    private fun shouldKeepFocus(activity: Activity, cfg: LspConfig): Boolean {
        val multiWindowApi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { activity.isInMultiWindowMode }.getOrDefault(false)
        } else {
            false
        }
        val pipApi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { activity.isInPictureInPictureMode }.getOrDefault(false)
        } else {
            false
        }
        val configMultiWin = if (!multiWindowApi && !pipApi) {
            runCatching {
                LspMath.isMultiWindowConfigString(activity.resources.configuration.toString())
            }.getOrDefault(false)
        } else {
            false
        }
        val active = LspMath.shouldSuppressFocusLoss(
            keepFocusAlways = cfg.keepFocusAlways,
            keepFocusInMultiWindow = cfg.keepFocusInMultiWindow,
            isInMultiWindow = multiWindowApi || configMultiWin,
            isInPip = pipApi
        )
        if (active) {
            lastFocusProtectionActive = true
        }
        return active
    }

    private fun markAutoPauseWindow(active: Boolean, reason: String) {
        lastFocusProtectionActive = active
        lastAutoPauseEventMs = System.currentTimeMillis()
        XposedBridge.log("QuietEdge: focus/lifecycle event [$reason] marked")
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
                        val focusChange = param.args[0] as? Int ?: return
                        if (LspMath.isAudioFocusLoss(focusChange) && cfg.blockAudioFocusLoss) {
                            markAutoPauseWindow(active = true, reason = "onAudioFocusChange($focusChange)")
                            param.result = null
                        }
                    }
                }
            )
        }
    }

    // 4. Smart automatic player pause blocker (covers system + Media3 + ExoPlayer2 + IjkMediaPlayer).
    private fun hookPlayerAutoPause(classLoader: ClassLoader) {
        val pauseHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val cfg = readConfig()
                val stack = Thread.currentThread().stackTrace.map { it.methodName }
                val block = LspMath.shouldBlockPlayerPause(
                    blockAutoPause = cfg.blockAutoPause,
                    focusProtectionActive = lastFocusProtectionActive || cfg.keepFocusAlways,
                    nowMs = System.currentTimeMillis(),
                    lastAutoPauseEventMs = lastAutoPauseEventMs,
                    stackMethodNames = stack
                )
                if (block) {
                    XposedBridge.log("QuietEdge: blocked auto-pause in ${param.method.declaringClass.simpleName}.${param.method.name}")
                    param.result = null
                }
            }
        }

        val playWhenReadyHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val playWhenReady = param.args[0] as? Boolean ?: return
                if (playWhenReady) return
                val cfg = readConfig()
                val stack = Thread.currentThread().stackTrace.map { it.methodName }
                val block = LspMath.shouldBlockPlayerPause(
                    blockAutoPause = cfg.blockAutoPause,
                    focusProtectionActive = lastFocusProtectionActive || cfg.keepFocusAlways,
                    nowMs = System.currentTimeMillis(),
                    lastAutoPauseEventMs = lastAutoPauseEventMs,
                    stackMethodNames = stack
                )
                if (block) {
                    XposedBridge.log("QuietEdge: blocked setPlayWhenReady(false) in ${param.method.declaringClass.simpleName}")
                    param.result = null
                }
            }
        }

        // Standard Android players
        runCatching { XposedHelpers.findAndHookMethod(MediaPlayer::class.java, "pause", pauseHook) }
        runCatching { XposedHelpers.findAndHookMethod(AudioTrack::class.java, "pause", pauseHook) }
        runCatching { XposedHelpers.findAndHookMethod(VideoView::class.java, "pause", pauseHook) }

        // Optional third-party player engines (only hooked if present in target app)
        hookClassMethodIfExists(classLoader, "androidx.media3.exoplayer.ExoPlayerImpl", "setPlayWhenReady", Boolean::class.javaPrimitiveType!!, playWhenReadyHook)
        hookClassMethodIfExists(classLoader, "androidx.media3.exoplayer.ExoPlayerImpl", "pause", hook = pauseHook)
        hookClassMethodIfExists(classLoader, "com.google.android.exoplayer2.ExoPlayerImpl", "setPlayWhenReady", Boolean::class.javaPrimitiveType!!, playWhenReadyHook)
        hookClassMethodIfExists(classLoader, "com.google.android.exoplayer2.SimpleExoPlayer", "setPlayWhenReady", Boolean::class.javaPrimitiveType!!, playWhenReadyHook)
        hookClassMethodIfExists(classLoader, "tv.danmaku.ijk.media.player.IjkMediaPlayer", "pause", hook = pauseHook)
        hookClassMethodIfExists(classLoader, "tv.danmaku.ijk.media.player.IjkMediaPlayer", "_pause", hook = pauseHook)
    }

    private fun hookClassMethodIfExists(
        classLoader: ClassLoader,
        className: String,
        methodName: String,
        paramType: Class<*>? = null,
        hook: XC_MethodHook
    ) {
        val cls = XposedHelpers.findClassIfExists(className, classLoader) ?: return
        runCatching {
            if (paramType != null) {
                XposedHelpers.findAndHookMethod(cls, methodName, paramType, hook)
            } else {
                XposedHelpers.findAndHookMethod(cls, methodName, hook)
            }
            XposedBridge.log("QuietEdge: attached pause hook on $className.$methodName")
        }
    }

    // 5. True per-app audio boost via internal volume scaling + private audioSessionId LoudnessEnhancer.
    private fun hookPerAppAudioBoost() {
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
        private const val CONFIG_RELOAD_DEBOUNCE_MS = 1200L
    }
}
