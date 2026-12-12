/*
 * Header Doc:
 * - Purpose: Computes wallpaper-aware text legibility colors (API-guarded WallpaperColors/hints, with subtle light halo shadow on light wallpapers) plus live system Light/Dark UI theme palette.
 * - Used by: HomeActivity, SpacePageView, SearchOverlayView, sheets, dialogs, and overview chrome.
 * - Dependencies: android.app.WallpaperColors, android.app.WallpaperManager, android.content.Context, android.content.res.Configuration, android.os.Build, UiTheme, Tokens.
 * - Public entries: WallpaperTheme, WallpaperTheme.Palette, WallpaperTheme.refresh.
 * - Side effects: Reads system wallpaper colors via WallpaperManager (API 27+) and uiMode from Configuration/UiTheme.
 */
package com.gomzen.launcher.ui

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build

/**
 * Chooses wallpaper foreground text colour via WallpaperColors hints/luminance (API 27+, dark
 * fallback on API 26), and binds the system Light/Dark surface palette via [UiTheme] or a freshly
 * delivered [Configuration] so all UI chrome follows the phone's theme setting immediately.
 */
class WallpaperTheme(private val ctx: Context) {

    data class Palette(
        val isDarkWallpaper: Boolean,
        val primary: Int,
        val muted: Int,
        val shadowColor: Int,
        val shadowDy: Float,
        val shadowRadius: Float,
        val ui: UiTheme.Palette = UiTheme.DARK,
    )

    var palette: Palette = DARK_WALLPAPER
        private set

    fun refresh(config: Configuration? = null): Palette {
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val wm = ctx.getSystemService(WallpaperManager::class.java)
            val colors = runCatching { wm?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
            if (colors == null) {
                DARK_WALLPAPER
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val supportsDarkText = (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
                if (supportsDarkText) LIGHT_WALLPAPER else DARK_WALLPAPER
            } else {
                val c: Int = colors.primaryColor.toArgb()
                val luminance = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
                if (luminance > 0.55) LIGHT_WALLPAPER else DARK_WALLPAPER
            }
        } else {
            DARK_WALLPAPER
        }
        palette = base.copy(ui = resolveUiPalette(config))
        return palette
    }

    private fun resolveUiPalette(config: Configuration?): UiTheme.Palette {
        val nightMask = (config?.uiMode ?: ctx.resources.configuration.uiMode) and Configuration.UI_MODE_NIGHT_MASK
        return when (nightMask) {
            Configuration.UI_MODE_NIGHT_YES -> UiTheme.DARK
            Configuration.UI_MODE_NIGHT_NO -> UiTheme.LIGHT
            else -> UiTheme.of(ctx)
        }
    }

    companion object {
        val DARK_WALLPAPER = Palette(
            isDarkWallpaper = true,
            primary = Tokens.TEXT_LIGHT,
            muted = Tokens.TEXT_LIGHT_MUTED,
            shadowColor = Tokens.SHADOW_FOR_LIGHT_TEXT,
            shadowDy = Tokens.SHADOW_DY,
            shadowRadius = Tokens.SHADOW_RADIUS,
        )

        val LIGHT_WALLPAPER = Palette(
            isDarkWallpaper = false,
            primary = Tokens.TEXT_DARK,
            muted = Tokens.TEXT_DARK_MUTED,
            shadowColor = 0x66FFFFFF,
            shadowDy = 1f,
            shadowRadius = 2.5f,
        )
    }
}
