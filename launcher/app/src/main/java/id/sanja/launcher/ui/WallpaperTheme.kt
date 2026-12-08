package id.sanja.launcher.ui

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color

/**
 * Chooses text colour the way Niagara does: read WallpaperColors, decide whether
 * the wallpaper is dark, and pick text + shadow accordingly.
 *
 * Measured on the reference device: Niagara's home background sampled as
 * (213,213,219) — a LIGHT wallpaper — and its text rendered dark. So this is a
 * luminance decision, not a fixed dark theme.
 */
class WallpaperTheme(private val ctx: Context) {

    data class Palette(
        val isDarkWallpaper: Boolean,
        val primary: Int,
        val muted: Int,
        val shadowColor: Int,
        val shadowDy: Float,
        val shadowRadius: Float,
    )

    var palette: Palette = DARK_WALLPAPER
        private set

    fun refresh(): Palette {
        val wm = ctx.getSystemService(WallpaperManager::class.java)
        val colors = runCatching { wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
        palette = if (colors == null) {
            DARK_WALLPAPER
        } else {
            val c: Int = colors.primaryColor.toArgb()
            val luminance = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
            if (luminance > 0.55) LIGHT_WALLPAPER else DARK_WALLPAPER
        }
        return palette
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
            shadowColor = Color.TRANSPARENT,
            shadowDy = 0f,
            shadowRadius = 0f,
        )
    }
}
