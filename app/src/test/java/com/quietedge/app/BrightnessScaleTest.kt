package com.quietedge.app

import com.quietedge.app.data.BrightnessCurve
import com.quietedge.app.data.BrightnessRange
import com.quietedge.app.data.BrightnessScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BrightnessScaleTest {

    @Test
    fun aospCurve_roundTripsAccurately() {
        for (i in 0..100) {
            val gamma = i / 100f
            val linear = BrightnessScale.gammaToLinear(gamma)
            val recovered = BrightnessScale.linearToGamma(linear)
            assertTrue("Mismatch at $i%: $recovered vs $gamma", abs(recovered - gamma) < 0.002f)
        }
    }

    @Test
    fun aospHalfSlider_matchesExpectedLowLinearValue() {
        val range255 = BrightnessRange(1, 255)
        val raw255 = BrightnessScale.percentToRaw(50, range255, BrightnessCurve.AOSP_LOG)
        // 50% on AOSP slider is 1/12 linear (~22/255), NOT 128/255!
        assertTrue("Expected ~22/255 at 50% AOSP curve, got $raw255", raw255 in 20..24)

        val range4095 = BrightnessRange(1, 4095)
        val raw4095 = BrightnessScale.percentToRaw(50, range4095, BrightnessCurve.AOSP_LOG)
        assertTrue("Expected ~342/4095 at 50% AOSP curve, got $raw4095", raw4095 in 335..350)
        assertEquals(50, BrightnessScale.rawToPercent(raw4095, range4095, BrightnessCurve.AOSP_LOG))
    }

    @Test
    fun linearCurve_mapsProportionally() {
        val range = BrightnessRange(1, 255)
        assertEquals(128, BrightnessScale.percentToRaw(50, range, BrightnessCurve.LINEAR))
        assertEquals(50, BrightnessScale.rawToPercent(128, range, BrightnessCurve.LINEAR))
    }

    @Test
    fun inferCeiling_expandsForExtendedOemRanges() {
        assertEquals(255, BrightnessScale.inferCeiling(200, 255))
        assertEquals(511, BrightnessScale.inferCeiling(300, 255))
        assertEquals(1023, BrightnessScale.inferCeiling(800, 255))
        assertEquals(2047, BrightnessScale.inferCeiling(1500, 255))
        assertEquals(4095, BrightnessScale.inferCeiling(3200, 255))
    }

    @Test
    fun percentToRaw_clampsOutOfRangePercent() {
        val range = BrightnessRange(1, 4095)
        assertEquals(1, BrightnessScale.percentToRaw(-20, range, BrightnessCurve.AOSP_LOG))
        assertEquals(4095, BrightnessScale.percentToRaw(150, range, BrightnessCurve.AOSP_LOG))
    }
}
