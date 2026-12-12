/*
 * Header Doc:
 * - Purpose: System Light/Dark UI theme palette modeled after Niagara 1.16.40 tonal tokens with high-opacity modal surfaces.
 * - Used by: WallpaperTheme, HomeActivity, sheets, popups, dialogs, search, and overview chrome.
 * - Dependencies: android.content.Context, android.content.res.Configuration, android.graphics.Color.
 * - Public entries: UiTheme.Palette, UiTheme.DARK, UiTheme.LIGHT, UiTheme.of, UiTheme.isNightMode.
 * - Side effects: None (pure palette lookup from Android Configuration uiMode).
 */
package com.gomzen.launcher.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

object UiTheme {

    data class Palette(
        val isDark: Boolean,
        val surface: Int,
        val surfaceElevated: Int,
        val surfaceChip: Int,
        val surfaceStroke: Int,
        val divider: Int,
        val scrim: Int,
        val onSurface: Int,
        val onSurfaceMuted: Int,
        val accent: Int,
        val accentContainer: Int,
        val onAccent: Int,
        val danger: Int,
        val dangerContainer: Int,
        val ripple: Int,
    )

    // Niagara 1.16.40 neutral2_niagara_blue + accent1_niagara_blue Dark tonal ramp
    val DARK = Palette(
        isDark = true,
        surface = Color.parseColor("#FC191B23"),          // neutral2_900 @ 99% (blocks underlying labels)
        surfaceElevated = Color.parseColor("#FF2E3038"),  // neutral2_800
        surfaceChip = Color.parseColor("#24B2C5FF"),      // accent1_200 tint chip
        surfaceStroke = Color.parseColor("#24E2E1EC"),    // subtle hairline border
        divider = Color.parseColor("#1CE2E1EC"),
        scrim = Color.parseColor("#880C0E14"),
        onSurface = Color.parseColor("#FFF0EFFB"),        // neutral2_050
        onSurfaceMuted = Color.parseColor("#FFC6C5D0"),   // neutral2_200 (AA+ on #191B23)
        accent = Color.parseColor("#FFB2C5FF"),           // accent1_200
        accentContainer = Color.parseColor("#FF1D4198"),  // accent1_700
        onAccent = Color.parseColor("#FF001A4A"),         // accent1_900
        danger = Color.parseColor("#FFFFB4AB"),
        dangerContainer = Color.parseColor("#38FF6B6B"),
        ripple = Color.parseColor("#28B2C5FF"),
    )

    // Niagara 1.16.40 neutral2_niagara_blue + accent1_niagara_blue Light tonal ramp
    val LIGHT = Palette(
        isDark = false,
        surface = Color.parseColor("#FCFDFBFF"),          // neutral2_010 @ 99% (blocks underlying labels)
        surfaceElevated = Color.parseColor("#FFF0EFFB"),  // neutral2_050
        surfaceChip = Color.parseColor("#FFE2E1EC"),      // neutral2_100
        surfaceStroke = Color.parseColor("#1F191B23"),
        divider = Color.parseColor("#17191B23"),
        scrim = Color.parseColor("#540C0E14"),
        onSurface = Color.parseColor("#FF191B23"),        // neutral2_900
        onSurfaceMuted = Color.parseColor("#FF5C5E67"),   // neutral2_600 (AA+ on #FDFBFF)
        accent = Color.parseColor("#FF3859B4"),           // accent1_600
        accentContainer = Color.parseColor("#FFDAE1FF"),  // accent1_100
        onAccent = Color.parseColor("#FFFDFBFF"),
        danger = Color.parseColor("#FFBA1A1A"),
        dangerContainer = Color.parseColor("#24BA1A1A"),
        ripple = Color.parseColor("#1E3859B4"),
    )

    fun isNightMode(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    fun of(context: Context): Palette = if (isNightMode(context)) DARK else LIGHT
}
