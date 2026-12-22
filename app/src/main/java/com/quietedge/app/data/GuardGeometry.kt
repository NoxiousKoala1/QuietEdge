package com.quietedge.app.data

import kotlin.math.roundToInt

/**
 * Axis-aligned screen-space rectangle shared by real overlay windows and the UI preview canvas.
 */
data class ZoneRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val isTopZone: Boolean
) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/**
 * Pure geometry calculator (zero Android framework dependency, fully unit-testable).
 */
object GuardGeometry {

    /**
     * Computes exact overlay rectangles in pixels for the given viewport and configuration.
     *
     * @param screenWidth   Viewport width in px
     * @param screenHeight  Viewport height in px
     * @param density       Screen density factor (px per dp)
     * @param isLandscape   Whether viewport is landscape (adjusts side safe zone for back gesture)
     * @param config        Sanitized guard configuration
     */
    fun computeZones(
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        isLandscape: Boolean,
        config: GuardConfig
    ): List<ZoneRect> {
        if (screenWidth <= 0 || screenHeight <= 0 || density <= 0f) {
            return emptyList()
        }

        val c = config.sanitized()
        val zones = ArrayList<ZoneRect>(4)

        val topHeightPx = (c.topHeightDp * density).roundToInt().coerceIn(1, screenHeight / 2)
        val sideCornerWidthPx = ((screenWidth * c.topWidthPercent) / 100f)
            .roundToInt()
            .coerceIn(1, screenWidth / 2)

        // 1. Top swipe-down guard zone(s)
        when (c.topZoneMode) {
            TopZoneMode.CORNERS -> {
                zones.add(
                    ZoneRect(
                        x = 0,
                        y = 0,
                        width = sideCornerWidthPx,
                        height = topHeightPx,
                        isTopZone = true
                    )
                )
                zones.add(
                    ZoneRect(
                        x = screenWidth - sideCornerWidthPx,
                        y = 0,
                        width = sideCornerWidthPx,
                        height = topHeightPx,
                        isTopZone = true
                    )
                )
            }

            TopZoneMode.FULL_TOP -> {
                zones.add(
                    ZoneRect(
                        x = 0,
                        y = 0,
                        width = screenWidth,
                        height = topHeightPx,
                        isTopZone = true
                    )
                )
            }

            TopZoneMode.LEFT_ONLY -> {
                zones.add(
                    ZoneRect(
                        x = 0,
                        y = 0,
                        width = sideCornerWidthPx,
                        height = topHeightPx,
                        isTopZone = true
                    )
                )
            }

            TopZoneMode.RIGHT_ONLY -> {
                zones.add(
                    ZoneRect(
                        x = screenWidth - sideCornerWidthPx,
                        y = 0,
                        width = sideCornerWidthPx,
                        height = topHeightPx,
                        isTopZone = true
                    )
                )
            }
        }

        // 2. Side edge shield strips (optional — narrows the video app's edge gesture hitbox)
        if (c.sideShieldEnabled) {
            val sideWidthPx = (c.sideWidthDp * density).roundToInt().coerceIn(1, screenWidth / 4)
            val startY = if (c.topZoneMode == TopZoneMode.FULL_TOP || c.topZoneMode == TopZoneMode.CORNERS) {
                topHeightPx
            } else {
                0
            }

            val bottomReservedPx = if (c.avoidBackGesture) {
                val fraction = if (isLandscape) 0.42f else 0.50f
                (screenHeight * fraction).roundToInt()
            } else {
                (20f * density).roundToInt() // Keep tiny clearance for home gesture bar
            }

            val leftStartY = if (c.topZoneMode == TopZoneMode.LEFT_ONLY) topHeightPx else startY
            val rightStartY = if (c.topZoneMode == TopZoneMode.RIGHT_ONLY) topHeightPx else startY

            val endY = (screenHeight - bottomReservedPx).coerceAtLeast(0)

            val leftHeight = endY - leftStartY
            if (leftHeight > 0) {
                zones.add(
                    ZoneRect(
                        x = 0,
                        y = leftStartY,
                        width = sideWidthPx,
                        height = leftHeight,
                        isTopZone = false
                    )
                )
            }

            val rightHeight = endY - rightStartY
            if (rightHeight > 0) {
                zones.add(
                    ZoneRect(
                        x = screenWidth - sideWidthPx,
                        y = rightStartY,
                        width = sideWidthPx,
                        height = rightHeight,
                        isTopZone = false
                    )
                )
            }
        }

        return zones
    }
}
