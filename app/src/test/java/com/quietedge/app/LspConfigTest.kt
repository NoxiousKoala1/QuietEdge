package com.quietedge.app

import com.quietedge.app.data.LspConfig
import com.quietedge.app.data.LspMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LspConfigTest {

    @Test
    fun shouldSuppressFocusLoss_respectsMultiWindowAndAlwaysFlags() {
        assertFalse(LspMath.shouldSuppressFocusLoss(false, true, false, false))
        assertTrue(LspMath.shouldSuppressFocusLoss(false, true, true, false))
        assertTrue(LspMath.shouldSuppressFocusLoss(false, true, false, true))
        assertTrue(LspMath.shouldSuppressFocusLoss(true, false, false, false))
        assertFalse(LspMath.shouldSuppressFocusLoss(false, false, true, true))
    }

    @Test
    fun isAudioFocusLoss_matchesAllLossTypesAndIgnoresGain() {
        assertTrue(LspMath.isAudioFocusLoss(LspMath.AUDIOFOCUS_LOSS))
        assertTrue(LspMath.isAudioFocusLoss(LspMath.AUDIOFOCUS_LOSS_TRANSIENT))
        assertTrue(LspMath.isAudioFocusLoss(LspMath.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertFalse(LspMath.isAudioFocusLoss(1)) // AUDIOFOCUS_GAIN
    }

    @Test
    fun scaleVolume_preservesMuteAndClampsSafely() {
        assertEquals(0f, LspMath.scaleVolume(0f, 200), 0.0001f)
        assertEquals(0.8f, LspMath.scaleVolume(0.4f, 200), 0.0001f)
        assertEquals(1f, LspMath.scaleVolume(0.8f, 200), 0.0001f)
    }

    @Test
    fun effectiveGainMb_combinesExplicitDbAndOverflowHeadroom() {
        assertEquals(0, LspMath.effectiveGainMb(0, 100))
        // 200% overflow is ~+6.02 dB -> 602 mB
        val overflowOnly = LspMath.effectiveGainMb(0, 200)
        assertTrue("Expected ~602 mB, got $overflowOnly", overflowOnly in 595..610)
        // Clamped hard ceiling at +18 dB (1800 mB)
        assertEquals(LspConfig.MAX_TOTAL_GAIN_MB, LspMath.effectiveGainMb(15, 250))
    }
}
