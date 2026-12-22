package com.quietedge.app.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.GuardGeometry
import com.quietedge.app.data.ZoneRect
import com.quietedge.app.service.ShadeAccessibilityService
import kotlin.math.abs

/**
 * Manages ultra-lightweight WindowManager overlay strips that absorb accidental vertical swipes
 * before underlying video players see them. Zero draw calls when preview tint is disabled.
 */
class GuardOverlayController(private val context: Context) {

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = appContext.resources.displayMetrics.density
    private val swipeTriggerPx = 16f * density

    private val activeViews = ArrayList<View>(4)
    private var lastConfig: GuardConfig? = null

    fun applyConfig(config: GuardConfig) {
        lastConfig = config
        if (!config.overlayEnabled || !PermissionHelper.canDrawOverlays(appContext)) {
            removeAllViews()
            return
        }

        val (screenW, screenH) = getRealScreenSize()
        val isLandscape = appContext.resources.configuration.orientation ==
            Configuration.ORIENTATION_LANDSCAPE || screenW > screenH

        val zones = GuardGeometry.computeZones(screenW, screenH, density, isLandscape, config)
        syncViews(zones, config)
    }

    fun onConfigurationChanged() {
        val cfg = lastConfig ?: return
        if (cfg.overlayEnabled) {
            applyConfig(cfg)
        }
    }

    fun removeAllViews() {
        for (view in activeViews) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
            }
        }
        activeViews.clear()
    }

    private fun syncViews(zones: List<ZoneRect>, config: GuardConfig) {
        // Reuse existing WindowManager views when count matches to avoid thrashing the compositor.
        while (activeViews.size > zones.size) {
            val view = activeViews.removeAt(activeViews.lastIndex)
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
            }
        }

        zones.forEachIndexed { index, rect ->
            val params = buildLayoutParams(rect)
            if (index < activeViews.size) {
                val existing = activeViews[index]
                configureStripAppearance(existing, rect, config.showPreviewTint)
                configureTouchListener(existing, rect, config.autoExpandShade)
                try {
                    windowManager.updateViewLayout(existing, params)
                } catch (_: Throwable) {
                    // View may have been detached by system; recreate cleanly.
                    reattachView(index, existing, params)
                }
            } else {
                val strip = View(appContext).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                configureStripAppearance(strip, rect, config.showPreviewTint)
                configureTouchListener(strip, rect, config.autoExpandShade)
                try {
                    windowManager.addView(strip, params)
                    activeViews.add(strip)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun reattachView(index: Int, view: View, params: WindowManager.LayoutParams) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Throwable) {
        }
        try {
            windowManager.addView(view, params)
        } catch (_: Throwable) {
            if (index < activeViews.size) activeViews.removeAt(index)
        }
    }

    private fun buildLayoutParams(rect: ZoneRect): WindowManager.LayoutParams {
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        return WindowManager.LayoutParams(
            rect.width,
            rect.height,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = rect.x
            y = rect.y
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Keep alpha full so touch input is never dropped by untrusted-touch filter.
                alpha = 1f
            }
        }
    }

    private fun configureStripAppearance(view: View, rect: ZoneRect, showPreviewTint: Boolean) {
        if (!showPreviewTint) {
            view.background = null
            view.setBackgroundColor(Color.TRANSPARENT)
            view.setWillNotDraw(true)
            return
        }

        view.setWillNotDraw(false)
        val fillColor = if (rect.isTopZone) 0x3D6366F1 else 0x3338BDF8
        val strokeColor = if (rect.isTopZone) 0x99818CF8.toInt() else 0x8838BDF8.toInt()
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
            cornerRadius = if (rect.isTopZone) 6f * density else 4f * density
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun configureTouchListener(view: View, rect: ZoneRect, autoExpandShade: Boolean) {
        if (!rect.isTopZone || !autoExpandShade) {
            // Pure touch absorber: consumes motion events so video app never triggers brightness/volume.
            view.setOnTouchListener { _, _ -> true }
            return
        }

        var downX = 0f
        var downY = 0f
        var shadeTriggered = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    shadeTriggered = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!shadeTriggered) {
                        val dy = event.rawY - downY
                        val dx = abs(event.rawX - downX)
                        if (dy > swipeTriggerPx && dy > dx * 1.15f) {
                            shadeTriggered = true
                            ShadeAccessibilityService.expandNotifications()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    shadeTriggered = false
                    true
                }

                else -> true
            }
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }
}
