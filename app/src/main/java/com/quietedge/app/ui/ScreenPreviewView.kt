package com.quietedge.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.GuardGeometry
import kotlin.math.min

/**
 * Interactive device preview canvas displaying exact live guard zones computed by [GuardGeometry].
 * Only redraws when configuration or orientation changes (zero continuous animation loops).
 */
class ScreenPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var config: GuardConfig = GuardConfig()
    private var previewLandscape: Boolean = true

    private val density = context.resources.displayMetrics.density
    private val phoneRect = RectF()
    private val screenRect = RectF()
    private val tmpRect = RectF()
    private val clipPath = Path()
    private val playPath = Path()

    private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E293B.toInt()
    }
    private val bezelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = 0xFF3B4A63.toInt()
    }
    private val screenBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val videoBarBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF
    }
    private val videoBarFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC7C8CFF.toInt()
    }
    private val playPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55FFFFFF
    }
    private val topZoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topZoneStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val sideZoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sideZoneStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }
    private val backSafePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        color = 0x9934D399.toInt()
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
    }
    private val notchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0A0D14.toInt()
    }
    private val homeBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
    }
    private val hintTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * density
        textAlign = Paint.Align.CENTER
        color = 0x99CBD5E1.toInt()
    }

    private var lastGradientKey = 0

    fun setState(newConfig: GuardConfig, landscape: Boolean) {
        if (config == newConfig && previewLandscape == landscape) return
        config = newConfig
        previewLandscape = landscape
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = (186f * density).toInt()
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val padY = 6f * density
        val padX = 12f * density
        val availW = vw - padX * 2
        val availH = vh - padY * 2

        // Aspect ratio matching typical modern 20:9 smartphone
        val aspect = if (previewLandscape) 2.1f else 0.50f
        val phoneW: Float
        val phoneH: Float
        if (availW / availH > aspect) {
            phoneH = availH
            phoneW = phoneH * aspect
        } else {
            phoneW = availW
            phoneH = phoneW / aspect
        }

        val left = (vw - phoneW) * 0.5f
        val top = (vh - phoneH) * 0.5f
        phoneRect.set(left, top, left + phoneW, top + phoneH)

        val bezelRadius = min(phoneW, phoneH) * 0.14f
        val bezelThickness = 4.5f * density
        canvas.drawRoundRect(phoneRect, bezelRadius, bezelRadius, bezelPaint)
        canvas.drawRoundRect(phoneRect, bezelRadius, bezelRadius, bezelStrokePaint)

        screenRect.set(
            phoneRect.left + bezelThickness,
            phoneRect.top + bezelThickness,
            phoneRect.right - bezelThickness,
            phoneRect.bottom - bezelThickness
        )
        val screenRadius = (bezelRadius - bezelThickness).coerceAtLeast(4f * density)

        val gradKey = (screenRect.width().toInt() * 31) + screenRect.height().toInt()
        if (gradKey != lastGradientKey) {
            lastGradientKey = gradKey
            screenBgPaint.shader = LinearGradient(
                screenRect.left,
                screenRect.top,
                screenRect.right,
                screenRect.bottom,
                intArrayOf(0xFF10192B.toInt(), 0xFF17223B.toInt(), 0xFF0E1726.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        clipPath.reset()
        clipPath.addRoundRect(screenRect, screenRadius, screenRadius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // Video player background
        canvas.drawRect(screenRect, screenBgPaint)

        // Subtle center play button + video progress scrubber
        val cx = screenRect.centerX()
        val cy = screenRect.centerY()
        val playR = min(screenRect.width(), screenRect.height()) * 0.10f
        playPath.reset()
        playPath.moveTo(cx - playR * 0.55f, cy - playR * 0.85f)
        playPath.lineTo(cx + playR * 0.95f, cy)
        playPath.lineTo(cx - playR * 0.55f, cy + playR * 0.85f)
        playPath.close()
        canvas.drawPath(playPath, playPaint)

        // Simulated playback bar at bottom
        val barMarginX = screenRect.width() * 0.10f
        val barY = screenRect.bottom - 12f * density
        val barH = 2.5f * density
        tmpRect.set(screenRect.left + barMarginX, barY, screenRect.right - barMarginX, barY + barH)
        canvas.drawRoundRect(tmpRect, barH, barH, videoBarBgPaint)
        tmpRect.right = tmpRect.left + tmpRect.width() * 0.42f
        canvas.drawRoundRect(tmpRect, barH, barH, videoBarFillPaint)

        // Subtle left/right video gesture hints
        hintTextPaint.textSize = if (previewLandscape) 9f * density else 7.5f * density
        if (previewLandscape) {
            canvas.drawText("亮度", screenRect.left + screenRect.width() * 0.18f, cy + 3f * density, hintTextPaint)
            canvas.drawText("音量", screenRect.right - screenRect.width() * 0.18f, cy + 3f * density, hintTextPaint)
        } else {
            canvas.drawText("亮", screenRect.left + screenRect.width() * 0.22f, cy + 28f * density, hintTextPaint)
            canvas.drawText("音", screenRect.right - screenRect.width() * 0.22f, cy + 28f * density, hintTextPaint)
        }

        // Compute EXACT real-device proportional zones using GuardGeometry
        val virtualW = if (previewLandscape) 2400 else 1080
        val virtualH = if (previewLandscape) 1080 else 2400
        val virtualDensity = 3.0f
        val zones = GuardGeometry.computeZones(virtualW, virtualH, virtualDensity, previewLandscape, config)

        val scaleX = screenRect.width() / virtualW.toFloat()
        val scaleY = screenRect.height() / virtualH.toFloat()

        val activeAlpha = if (config.overlayEnabled) 1f else 0.42f
        topZoneFillPaint.color = withAlpha(0x6366F1, (0x88 * activeAlpha).toInt())
        topZoneStrokePaint.color = withAlpha(0xA5B4FC, (0xE6 * activeAlpha).toInt())
        sideZoneFillPaint.color = withAlpha(0x38BDF8, (0x77 * activeAlpha).toInt())
        sideZoneStrokePaint.color = withAlpha(0x7DD3FC, (0xDD * activeAlpha).toInt())

        for (zone in zones) {
            tmpRect.set(
                screenRect.left + zone.x * scaleX,
                screenRect.top + zone.y * scaleY,
                screenRect.left + zone.right * scaleX,
                screenRect.top + zone.bottom * scaleY
            )
            val r = if (zone.isTopZone) 3f * density else 2f * density
            if (zone.isTopZone) {
                canvas.drawRoundRect(tmpRect, r, r, topZoneFillPaint)
                canvas.drawRoundRect(tmpRect, r, r, topZoneStrokePaint)
            } else {
                canvas.drawRoundRect(tmpRect, r, r, sideZoneFillPaint)
                canvas.drawRoundRect(tmpRect, r, r, sideZoneStrokePaint)
            }
        }

        // Indicate safe back-gesture area when side shields are enabled & avoiding back zone
        if (config.sideShieldEnabled && config.avoidBackGesture) {
            val fraction = if (previewLandscape) 0.42f else 0.50f
            val safeTop = screenRect.bottom - screenRect.height() * fraction + 4f * density
            val safeBottom = screenRect.bottom - 14f * density
            val insetX = 3f * density
            canvas.drawLine(
                screenRect.left + insetX,
                safeTop,
                screenRect.left + insetX,
                safeBottom,
                backSafePaint
            )
            canvas.drawLine(
                screenRect.right - insetX,
                safeTop,
                screenRect.right - insetX,
                safeBottom,
                backSafePaint
            )
        }

        // Home gesture pill
        val pillW = screenRect.width() * 0.28f
        val pillH = 2.5f * density
        tmpRect.set(
            cx - pillW * 0.5f,
            screenRect.bottom - 6f * density,
            cx + pillW * 0.5f,
            screenRect.bottom - 6f * density + pillH
        )
        canvas.drawRoundRect(tmpRect, pillH, pillH, homeBarPaint)

        // Camera punch-hole
        if (previewLandscape) {
            canvas.drawCircle(screenRect.left + 8f * density, cy, 3f * density, notchPaint)
        } else {
            canvas.drawCircle(cx, screenRect.top + 7f * density, 3f * density, notchPaint)
        }

        canvas.restore()
    }

    private fun withAlpha(rgb: Int, alpha: Int): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or (rgb and 0x00FFFFFF)
}
