/*
 * Header Doc:
 * - Purpose: Customizable Home screen layout configuration model with hardened JSON codec (finite-float & safe per-field parsing).
 * - Used by: LauncherPrefs, HomeActivity, HomeAdapter, ClockView, MoveWidgetOverlayView, StyleFontSheetView, SettingsSheetView, SpacePageView, SearchOverlayView.
 * - Dependencies: org.json.JSONObject, android.view.Gravity.
 * - Public entries: HomeAlign, ClockStyle, HomeLayoutConfig (effectiveTopPaddingDp, sanitized, toJson, fromJson).
 * - Side effects: None (pure data & JSON serialization).
 */
package com.gomzen.launcher.model

import android.view.Gravity
import org.json.JSONObject

enum class HomeAlign {
    START,
    CENTER,
    END,
    ;

    fun horizontalGravity(): Int = when (this) {
        START -> Gravity.START
        CENTER -> Gravity.CENTER_HORIZONTAL
        END -> Gravity.END
    }

    companion object {
        fun fromName(name: String?): HomeAlign =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: START
    }
}

enum class ClockStyle {
    INLINE,
    STACKED,
    ;

    companion object {
        fun fromName(name: String?): ClockStyle =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: INLINE
    }
}

data class HomeLayoutConfig(
    val topPaddingDp: Int? = null,
    val widgetBottomGapDp: Int = DEFAULT_WIDGET_BOTTOM_GAP_DP,
    val clockAlign: HomeAlign = HomeAlign.START,
    val appsAlign: HomeAlign = HomeAlign.START,
    val clockTextDp: Float = DEFAULT_CLOCK_TEXT_DP,
    val clockStyle: ClockStyle = ClockStyle.INLINE,
    val rowHeightDp: Int = DEFAULT_ROW_HEIGHT_DP,
    val horizontalMarginDp: Int = DEFAULT_HORIZONTAL_MARGIN_DP,
    val iconSizeDp: Int = DEFAULT_ICON_SIZE_DP,
) {

    fun effectiveTopPaddingDp(hasMediaPlayer: Boolean): Int {
        val raw = topPaddingDp ?: if (hasMediaPlayer) DEFAULT_TOP_PADDING_COMPACT_DP else DEFAULT_TOP_PADDING_DP
        return raw.coerceIn(MIN_TOP_PADDING_DP, MAX_TOP_PADDING_DP)
    }

    fun sanitized(): HomeLayoutConfig {
        val safeClockTextDp = if (clockTextDp.isFinite()) {
            clockTextDp.coerceIn(MIN_CLOCK_TEXT_DP, MAX_CLOCK_TEXT_DP)
        } else {
            DEFAULT_CLOCK_TEXT_DP
        }
        return copy(
            topPaddingDp = topPaddingDp?.coerceIn(MIN_TOP_PADDING_DP, MAX_TOP_PADDING_DP),
            widgetBottomGapDp = widgetBottomGapDp.coerceIn(MIN_WIDGET_GAP_DP, MAX_WIDGET_GAP_DP),
            appsAlign = if (appsAlign == HomeAlign.CENTER) HomeAlign.START else appsAlign,
            clockTextDp = safeClockTextDp,
            rowHeightDp = rowHeightDp.coerceIn(MIN_ROW_HEIGHT_DP, MAX_ROW_HEIGHT_DP),
            horizontalMarginDp = horizontalMarginDp.coerceIn(MIN_HORIZONTAL_MARGIN_DP, MAX_HORIZONTAL_MARGIN_DP),
            iconSizeDp = iconSizeDp.coerceIn(MIN_ICON_SIZE_DP, MAX_ICON_SIZE_DP),
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        val safeClockTextDp = if (clockTextDp.isFinite()) clockTextDp else DEFAULT_CLOCK_TEXT_DP
        if (topPaddingDp != null) put("topPaddingDp", topPaddingDp)
        put("widgetBottomGapDp", widgetBottomGapDp)
        put("clockAlign", clockAlign.name)
        put("appsAlign", appsAlign.name)
        put("clockTextDp", safeClockTextDp.toDouble())
        put("clockStyle", clockStyle.name)
        put("rowHeightDp", rowHeightDp)
        put("horizontalMarginDp", horizontalMarginDp)
        put("iconSizeDp", iconSizeDp)
    }

    companion object {
        const val DEFAULT_TOP_PADDING_DP = 176
        const val DEFAULT_TOP_PADDING_COMPACT_DP = 120
        const val MIN_TOP_PADDING_DP = 8
        const val MAX_TOP_PADDING_DP = 520

        const val DEFAULT_WIDGET_BOTTOM_GAP_DP = 12
        const val MIN_WIDGET_GAP_DP = 4
        const val MAX_WIDGET_GAP_DP = 420

        const val DEFAULT_CLOCK_TEXT_DP = 48f
        const val MIN_CLOCK_TEXT_DP = 32f
        const val MAX_CLOCK_TEXT_DP = 72f

        const val DEFAULT_ROW_HEIGHT_DP = 56
        const val MIN_ROW_HEIGHT_DP = 44
        const val MAX_ROW_HEIGHT_DP = 72

        const val DEFAULT_HORIZONTAL_MARGIN_DP = 40
        const val MIN_HORIZONTAL_MARGIN_DP = 16
        const val MAX_HORIZONTAL_MARGIN_DP = 96

        const val DEFAULT_ICON_SIZE_DP = 44
        const val MIN_ICON_SIZE_DP = 28
        const val MAX_ICON_SIZE_DP = 64

        fun fromJson(raw: String?): HomeLayoutConfig {
            if (raw.isNullOrBlank()) return HomeLayoutConfig()
            return runCatching {
                val obj = JSONObject(raw)
                val parsedTopPadding = when (val rawTop = obj.opt("topPaddingDp")) {
                    is Number -> rawTop.toDouble().takeIf { it.isFinite() }?.toInt()
                    else -> null
                }
                val rawClockTextDp = obj.optDouble("clockTextDp", DEFAULT_CLOCK_TEXT_DP.toDouble()).toFloat()
                val safeClockTextDp = if (rawClockTextDp.isFinite()) rawClockTextDp else DEFAULT_CLOCK_TEXT_DP
                HomeLayoutConfig(
                    topPaddingDp = parsedTopPadding,
                    widgetBottomGapDp = obj.optInt("widgetBottomGapDp", DEFAULT_WIDGET_BOTTOM_GAP_DP),
                    clockAlign = HomeAlign.fromName(obj.optString("clockAlign", "")),
                    appsAlign = HomeAlign.fromName(obj.optString("appsAlign", "")),
                    clockTextDp = safeClockTextDp,
                    clockStyle = ClockStyle.fromName(obj.optString("clockStyle", "")),
                    rowHeightDp = obj.optInt("rowHeightDp", DEFAULT_ROW_HEIGHT_DP),
                    horizontalMarginDp = obj.optInt("horizontalMarginDp", DEFAULT_HORIZONTAL_MARGIN_DP),
                    iconSizeDp = obj.optInt("iconSizeDp", DEFAULT_ICON_SIZE_DP),
                ).sanitized()
            }.getOrDefault(HomeLayoutConfig())
        }
    }
}
