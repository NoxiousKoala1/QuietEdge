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
    fun isMultiWindowConfigString_detectsOemFreeformModes() {
        assertTrue(LspMath.isMultiWindowConfigString("{1.0 460mcc mWindowingMode=freeform}"))
        assertTrue(LspMath.isMultiWindowConfigString("{mWindowingMode=5}"))
        assertTrue(LspMath.isMultiWindowConfigString("{mWindowingMode=6 multi-window}"))
        assertTrue(LspMath.isMultiWindowConfigString("{mWindowingMode=2 pinned}"))
        assertFalse(LspMath.isMultiWindowConfigString("{1.0 460mcc mWindowingMode=fullscreen}"))
    }

    @Test
    fun shouldBlockPlayerPause_blocksLifecycleAndWindowOnly() {
        // Inside 1200ms auto-pause window -> blocked
        assertTrue(
            LspMath.shouldBlockPlayerPause(
                blockAutoPause = true,
                focusProtectionActive = true,
                nowMs = 5000L,
                lastAutoPauseEventMs = 4200L,
                stackMethodNames = listOf("onClick", "togglePlay")
            )
        )
        // Manual tap outside window -> allowed!
        assertFalse(
            LspMath.shouldBlockPlayerPause(
                blockAutoPause = true,
                focusProtectionActive = true,
                nowMs = 8000L,
                lastAutoPauseEventMs = 4200L,
                stackMethodNames = listOf("onClick", "togglePlay")
            )
        )
        // Call stack contains lifecycle callback even outside window -> blocked
        assertTrue(
            LspMath.shouldBlockPlayerPause(
                blockAutoPause = true,
                focusProtectionActive = true,
                nowMs = 9000L,
                lastAutoPauseEventMs = 0L,
                stackMethodNames = listOf("pause", "onPause", "performPause")
            )
        )
        // Disabled toggle -> allowed
        assertFalse(
            LspMath.shouldBlockPlayerPause(
                blockAutoPause = false,
                focusProtectionActive = true,
                nowMs = 5000L,
                lastAutoPauseEventMs = 4900L,
                stackMethodNames = listOf("onPause")
            )
        )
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
        val overflowOnly = LspMath.effectiveGainMb(0, 200)
        assertTrue("Expected ~602 mB, got $overflowOnly", overflowOnly in 595..610)
        assertEquals(LspConfig.MAX_TOTAL_GAIN_MB, LspMath.effectiveGainMb(15, 250))
    }
}
