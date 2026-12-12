/*
 * Header Doc:
 * - Purpose: Unit tests for HomeLayoutConfig JSON serialization, sanitization clamping, top padding defaults, and malformed input resilience.
 * - Used by: Gradle testDebugUnitTest CI suite.
 * - Dependencies: junit:junit, org.json:json, HomeLayoutConfig, HomeAlign, ClockStyle, android.view.Gravity.
 * - Public entries: HomeLayoutConfigTest.
 * - Side effects: None (pure in-memory unit tests).
 */
package com.gomzen.launcher.model

import android.view.Gravity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutConfigTest {

    @Test
    fun jsonRoundTripPreservesAllFields() {
        val original = HomeLayoutConfig(
            topPaddingDp = 240,
            widgetBottomGapDp = 36,
            clockAlign = HomeAlign.CENTER,
            appsAlign = HomeAlign.END,
            clockTextDp = 64f,
            clockStyle = ClockStyle.STACKED,
            rowHeightDp = 62,
            horizontalMarginDp = 28,
            iconSizeDp = 52,
        )

        val encoded = original.toJson().toString()
        val decoded = HomeLayoutConfig.fromJson(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun jsonRoundTripWithNullTopPaddingOmitsKeyAndRestoresNull() {
        val original = HomeLayoutConfig(
            topPaddingDp = null,
            clockStyle = ClockStyle.INLINE,
            iconSizeDp = 40,
        )

        val json = original.toJson()
        assertFalse(json.has("topPaddingDp"))

        val decoded = HomeLayoutConfig.fromJson(json.toString())
        assertNull(decoded.topPaddingDp)
        assertEquals(original, decoded)
    }

    @Test
    fun sanitizedClampsBelowMinimumsAndNormalizesAppsAlignCenterToStart() {
        val raw = HomeLayoutConfig(
            topPaddingDp = -50,
            widgetBottomGapDp = 0,
            clockAlign = HomeAlign.CENTER,
            appsAlign = HomeAlign.CENTER,
            clockTextDp = 10f,
            clockStyle = ClockStyle.STACKED,
            rowHeightDp = 12,
            horizontalMarginDp = -8,
            iconSizeDp = 4,
        )

        val sanitized = raw.sanitized()

        assertEquals(HomeLayoutConfig.MIN_TOP_PADDING_DP, sanitized.topPaddingDp)
        assertEquals(HomeLayoutConfig.MIN_WIDGET_GAP_DP, sanitized.widgetBottomGapDp)
        assertEquals(HomeAlign.CENTER, sanitized.clockAlign)
        assertEquals(HomeAlign.START, sanitized.appsAlign)
        assertEquals(HomeLayoutConfig.MIN_CLOCK_TEXT_DP, sanitized.clockTextDp, 0.0001f)
        assertEquals(ClockStyle.STACKED, sanitized.clockStyle)
        assertEquals(HomeLayoutConfig.MIN_ROW_HEIGHT_DP, sanitized.rowHeightDp)
        assertEquals(HomeLayoutConfig.MIN_HORIZONTAL_MARGIN_DP, sanitized.horizontalMarginDp)
        assertEquals(HomeLayoutConfig.MIN_ICON_SIZE_DP, sanitized.iconSizeDp)
    }

    @Test
    fun sanitizedClampsAboveMaximumsAndPreservesAppsAlignEnd() {
        val raw = HomeLayoutConfig(
            topPaddingDp = 9999,
            widgetBottomGapDp = 9999,
            clockAlign = HomeAlign.END,
            appsAlign = HomeAlign.END,
            clockTextDp = 200f,
            clockStyle = ClockStyle.INLINE,
            rowHeightDp = 500,
            horizontalMarginDp = 400,
            iconSizeDp = 200,
        )

        val sanitized = raw.sanitized()

        assertEquals(HomeLayoutConfig.MAX_TOP_PADDING_DP, sanitized.topPaddingDp)
        assertEquals(HomeLayoutConfig.MAX_WIDGET_GAP_DP, sanitized.widgetBottomGapDp)
        assertEquals(HomeAlign.END, sanitized.clockAlign)
        assertEquals(HomeAlign.END, sanitized.appsAlign)
        assertEquals(HomeLayoutConfig.MAX_CLOCK_TEXT_DP, sanitized.clockTextDp, 0.0001f)
        assertEquals(HomeLayoutConfig.MAX_ROW_HEIGHT_DP, sanitized.rowHeightDp)
        assertEquals(HomeLayoutConfig.MAX_HORIZONTAL_MARGIN_DP, sanitized.horizontalMarginDp)
        assertEquals(HomeLayoutConfig.MAX_ICON_SIZE_DP, sanitized.iconSizeDp)
    }

    @Test
    fun sanitizedAndToJsonFallbackForNonFiniteClockTextDp() {
        val nonFiniteValues = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)

        for (bad in nonFiniteValues) {
            val config = HomeLayoutConfig(clockTextDp = bad)
            assertEquals(
                HomeLayoutConfig.DEFAULT_CLOCK_TEXT_DP,
                config.sanitized().clockTextDp,
                0.0001f,
            )

            val roundTripped = HomeLayoutConfig.fromJson(config.toJson().toString())
            assertTrue(roundTripped.clockTextDp.isFinite())
            assertEquals(
                HomeLayoutConfig.DEFAULT_CLOCK_TEXT_DP,
                roundTripped.clockTextDp,
                0.0001f,
            )
        }
    }

    @Test
    fun effectiveTopPaddingDpSwitchesOnMediaPlayerAndClampsCustomValues() {
        val unset = HomeLayoutConfig(topPaddingDp = null)
        assertEquals(
            HomeLayoutConfig.DEFAULT_TOP_PADDING_DP,
            unset.effectiveTopPaddingDp(hasMediaPlayer = false),
        )
        assertEquals(
            HomeLayoutConfig.DEFAULT_TOP_PADDING_COMPACT_DP,
            unset.effectiveTopPaddingDp(hasMediaPlayer = true),
        )

        val custom = HomeLayoutConfig(topPaddingDp = 210)
        assertEquals(210, custom.effectiveTopPaddingDp(hasMediaPlayer = false))
        assertEquals(210, custom.effectiveTopPaddingDp(hasMediaPlayer = true))

        val tooSmall = HomeLayoutConfig(topPaddingDp = -20)
        assertEquals(
            HomeLayoutConfig.MIN_TOP_PADDING_DP,
            tooSmall.effectiveTopPaddingDp(hasMediaPlayer = false),
        )

        val tooLarge = HomeLayoutConfig(topPaddingDp = 1200)
        assertEquals(
            HomeLayoutConfig.MAX_TOP_PADDING_DP,
            tooLarge.effectiveTopPaddingDp(hasMediaPlayer = true),
        )
    }

    @Test
    fun fromJsonMalformedTopPaddingPreservesSiblingFields() {
        val payloads = listOf(
            """{"topPaddingDp":"not-a-number","widgetBottomGapDp":48,"clockAlign":"END","appsAlign":"END","clockTextDp":56,"clockStyle":"STACKED","rowHeightDp":60,"horizontalMarginDp":32,"iconSizeDp":48}""",
            """{"topPaddingDp":null,"widgetBottomGapDp":48,"clockAlign":"END","appsAlign":"END","clockTextDp":56,"clockStyle":"STACKED","rowHeightDp":60,"horizontalMarginDp":32,"iconSizeDp":48}""",
            """{"topPaddingDp":[10,20],"widgetBottomGapDp":48,"clockAlign":"END","appsAlign":"END","clockTextDp":56,"clockStyle":"STACKED","rowHeightDp":60,"horizontalMarginDp":32,"iconSizeDp":48}""",
        )

        for (raw in payloads) {
            val decoded = HomeLayoutConfig.fromJson(raw)
            assertNull(decoded.topPaddingDp)
            assertEquals(48, decoded.widgetBottomGapDp)
            assertEquals(HomeAlign.END, decoded.clockAlign)
            assertEquals(HomeAlign.END, decoded.appsAlign)
            assertEquals(56f, decoded.clockTextDp, 0.0001f)
            assertEquals(ClockStyle.STACKED, decoded.clockStyle)
            assertEquals(60, decoded.rowHeightDp)
            assertEquals(32, decoded.horizontalMarginDp)
            assertEquals(48, decoded.iconSizeDp)
        }
    }

    @Test
    fun fromJsonNonFiniteClockTextStringsFallBackSafelyAndPreserveSiblings() {
        val payloads = listOf(
            """{"clockTextDp":"NaN","iconSizeDp":50,"clockStyle":"STACKED"}""",
            """{"clockTextDp":"Infinity","iconSizeDp":50,"clockStyle":"STACKED"}""",
            """{"clockTextDp":"-Infinity","iconSizeDp":50,"clockStyle":"STACKED"}""",
        )

        for (raw in payloads) {
            val decoded = HomeLayoutConfig.fromJson(raw)
            assertTrue(decoded.clockTextDp.isFinite())
            assertEquals(HomeLayoutConfig.DEFAULT_CLOCK_TEXT_DP, decoded.clockTextDp, 0.0001f)
            assertEquals(50, decoded.iconSizeDp)
            assertEquals(ClockStyle.STACKED, decoded.clockStyle)
        }
    }

    @Test
    fun fromJsonInvalidOrBlankReturnsDefaults() {
        val defaults = HomeLayoutConfig()
        assertEquals(defaults, HomeLayoutConfig.fromJson(null))
        assertEquals(defaults, HomeLayoutConfig.fromJson(""))
        assertEquals(defaults, HomeLayoutConfig.fromJson("   "))
        assertEquals(defaults, HomeLayoutConfig.fromJson("{broken json"))
        assertEquals(defaults, HomeLayoutConfig.fromJson("[]"))
    }

    @Test
    fun enumParsingAndHorizontalGravityMapping() {
        val parsed = HomeLayoutConfig.fromJson(
            """{"clockAlign":"center","appsAlign":"center","clockStyle":"stacked"}""",
        )
        assertEquals(HomeAlign.CENTER, parsed.clockAlign)
        assertEquals(HomeAlign.START, parsed.appsAlign)
        assertEquals(ClockStyle.STACKED, parsed.clockStyle)

        assertEquals(HomeAlign.START, HomeAlign.fromName("UNKNOWN"))
        assertEquals(HomeAlign.START, HomeAlign.fromName(null))
        assertEquals(ClockStyle.INLINE, ClockStyle.fromName("UNKNOWN"))
        assertEquals(ClockStyle.INLINE, ClockStyle.fromName(null))

        assertEquals(Gravity.START, HomeAlign.START.horizontalGravity())
        assertEquals(Gravity.CENTER_HORIZONTAL, HomeAlign.CENTER.horizontalGravity())
        assertEquals(Gravity.END, HomeAlign.END.horizontalGravity())
    }
}
