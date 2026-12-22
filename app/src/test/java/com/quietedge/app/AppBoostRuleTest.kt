package com.quietedge.app

import com.quietedge.app.data.AppBoostRule
import com.quietedge.app.data.AppBoostRuleCodec
import com.quietedge.app.data.GuardConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppBoostRuleTest {

    @Test
    fun codec_roundTripsRulesWithSpecialCharacters() {
        val input = listOf(
            AppBoostRule("tv.danmaku.bili", "哔哩\t哔哩", targetVolume = 12, loudnessGainMb = 600),
            AppBoostRule("com.mxtech.videoplayer.ad", "MX\\Player\nPro", targetVolume = -1, loudnessGainMb = 900)
        )
        val encoded = AppBoostRuleCodec.encode(input)
        val decoded = AppBoostRuleCodec.decode(encoded)
        assertEquals(input, decoded)
    }

    @Test
    fun codec_ignoresMalformedLinesAndClampsGain() {
        val malformed = "\nbadline\ncom.example.video\tVideo\t-5\t9999\n"
        val decoded = AppBoostRuleCodec.decode(malformed)
        assertEquals(1, decoded.size)
        assertEquals("com.example.video", decoded[0].packageName)
        assertEquals(-1, decoded[0].targetVolume)
        assertEquals(AppBoostRule.MAX_GAIN_MB, decoded[0].loudnessGainMb)
    }

    @Test
    fun transientPackageFilter_ignoresSystemUiAndSelfOnly() {
        val self = "com.quietedge.app"
        assertTrue(AppBoostRuleCodec.shouldIgnoreTransientPackage(self, self))
        assertTrue(AppBoostRuleCodec.shouldIgnoreTransientPackage("com.android.systemui", self))
        assertTrue(AppBoostRuleCodec.shouldIgnoreTransientPackage("android", self))
        assertTrue(AppBoostRuleCodec.shouldIgnoreTransientPackage("com.google.android.inputmethod.latin", self))
        assertFalse(AppBoostRuleCodec.shouldIgnoreTransientPackage("tv.danmaku.bili", self))
    }

    @Test
    fun config_anyFeatureEnabled_reflectsAppBoostOnlyWhenRulesExist() {
        assertFalse(GuardConfig(appBoostEnabled = true, appBoostRules = emptyList()).anyFeatureEnabled)
        assertTrue(
            GuardConfig(
                appBoostEnabled = true,
                appBoostRules = listOf(AppBoostRule("com.example.video", "Video", 10, 400))
            ).anyFeatureEnabled
        )
    }
}
