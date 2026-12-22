package com.quietedge.app

import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.GuardGeometry
import com.quietedge.app.data.TopZoneMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardGeometryTest {

    @Test
    fun cornersMode_producesTwoSymmetricTopZones() {
        val cfg = GuardConfig(
            overlayEnabled = true,
            topZoneMode = TopZoneMode.CORNERS,
            topHeightDp = 48,
            topWidthPercent = 38,
            sideShieldEnabled = false
        )
        val zones = GuardGeometry.computeZones(
            screenWidth = 2400,
            screenHeight = 1080,
            density = 3f,
            isLandscape = true,
            config = cfg
        )
        assertEquals(2, zones.size)
        val left = zones[0]
        val right = zones[1]
        assertTrue(left.isTopZone && right.isTopZone)
        assertEquals(0, left.x)
        assertEquals(0, left.y)
        assertEquals(144, left.height) // 48 * 3
        assertEquals(912, left.width)  // 2400 * 38%
        assertEquals(2400, right.right)
        assertEquals(left.width, right.width)
        assertEquals(left.height, right.height)
    }

    @Test
    fun fullTopMode_spansEntireScreenWidth() {
        val cfg = GuardConfig(
            topZoneMode = TopZoneMode.FULL_TOP,
            topHeightDp = 40,
            sideShieldEnabled = false
        )
        val zones = GuardGeometry.computeZones(1080, 2400, 3f, false, cfg)
        assertEquals(1, zones.size)
        assertEquals(0, zones[0].x)
        assertEquals(0, zones[0].y)
        assertEquals(1080, zones[0].width)
        assertEquals(120, zones[0].height)
    }

    @Test
    fun leftAndRightOnlyModes_produceSingleCornerZone() {
        val leftOnly = GuardGeometry.computeZones(
            2000, 1000, 2f, true,
            GuardConfig(topZoneMode = TopZoneMode.LEFT_ONLY, topWidthPercent = 30)
        )
        assertEquals(1, leftOnly.size)
        assertEquals(0, leftOnly[0].x)
        assertEquals(600, leftOnly[0].width)

        val rightOnly = GuardGeometry.computeZones(
            2000, 1000, 2f, true,
            GuardConfig(topZoneMode = TopZoneMode.RIGHT_ONLY, topWidthPercent = 30)
        )
        assertEquals(1, rightOnly.size)
        assertEquals(1400, rightOnly[0].x)
        assertEquals(2000, rightOnly[0].right)
    }

    @Test
    fun sideShields_respectAvoidBackGestureFraction() {
        val cfg = GuardConfig(
            topZoneMode = TopZoneMode.CORNERS,
            topHeightDp = 40,
            sideShieldEnabled = true,
            sideWidthDp = 20,
            avoidBackGesture = true
        )
        val landscapeZones = GuardGeometry.computeZones(2400, 1080, 3f, true, cfg)
        assertEquals(4, landscapeZones.size)
        val leftSide = landscapeZones[2]
        val rightSide = landscapeZones[3]
        assertTrue(!leftSide.isTopZone && !rightSide.isTopZone)
        assertEquals(120, leftSide.y) // starts cleanly beneath top corner zone
        assertEquals(60, leftSide.width)
        // Leaves lower 42% clear for system back gesture
        assertTrue(leftSide.bottom <= 1080 - (1080 * 0.42f).toInt() + 1)
        assertEquals(2400, rightSide.right)
    }

    @Test
    fun invalidViewport_returnsEmptyList() {
        assertTrue(GuardGeometry.computeZones(0, 1080, 3f, true, GuardConfig()).isEmpty())
        assertTrue(GuardGeometry.computeZones(1080, 0, 3f, false, GuardConfig()).isEmpty())
        assertTrue(GuardGeometry.computeZones(1080, 2400, 0f, false, GuardConfig()).isEmpty())
    }

    @Test
    fun sanitizedConfig_clampsOutOfBoundsValues() {
        val raw = GuardConfig(
            topHeightDp = 999,
            topWidthPercent = 2,
            sideWidthDp = 500,
            lockedBrightness = -10
        ).sanitized()
        assertEquals(GuardConfig.MAX_TOP_HEIGHT_DP, raw.topHeightDp)
        assertEquals(GuardConfig.MIN_TOP_WIDTH_PERCENT, raw.topWidthPercent)
        assertEquals(GuardConfig.MAX_SIDE_WIDTH_DP, raw.sideWidthDp)
        assertEquals(GuardConfig.MIN_BRIGHTNESS, raw.lockedBrightness)
    }
}
