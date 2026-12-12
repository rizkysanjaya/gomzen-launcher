/*
 * Header Doc:
 * - Purpose: Caches and transforms app icons with icon pack overrides, Material You themed monochrome rendering, custom anti-aliased adaptive shapes, dynamic display density tracking, cloned mutable Drawables, and background prewarming.
 * - Used by: LauncherApp (Koin), AppRepository, HomeActivity, HomeAdapter, SearchOverlayView, AppPopupView, SpacePageView, SettingsSheetView, IconStyleSheetView.
 * - Dependencies: android.content.pm.LauncherApps, android.graphics.Bitmap/Canvas/Path/BitmapShader, android.graphics.drawable.AdaptiveIconDrawable, android.util.LruCache, LauncherPrefs, IconPackManager, IconStyleConfig, UiTheme, kotlinx.coroutines.
 * - Public entries: IconLoader (iconFor, prewarm, invalidate, invalidatePackage, invalidateAll, setThemedPalette).
 * - Side effects: Queries IconPackManager and LauncherApps for icons; renders shaped/themed bitmaps and caches Drawables in memory; runs optional prewarm work on Dispatchers.IO.
 */
package com.gomzen.launcher.data

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import com.gomzen.launcher.model.IconShape
import com.gomzen.launcher.model.IconStyleConfig
import com.gomzen.launcher.ui.UiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Icon cache. getBadgedIcon() is the only call that gives you the adaptive icon
 * *and* the work-profile badge, and it is far too slow for onBindViewHolder —
 * so it runs once per key and lives here until the package or icon style changes.
 */
class IconLoader(
    context: Context,
    private val prefs: LauncherPrefs? = null,
    private val iconPackManager: IconPackManager? = null,
) {

    private val appContext: Context = context.applicationContext ?: context
    private val launcherApps: LauncherApps? = appContext.getSystemService(LauncherApps::class.java)
    private val cache = LruCache<String, Drawable>(512)
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prewarmLock = Any()
    private val stateLock = Any()
    private var prewarmJob: Job? = null

    private var cachedDensityDpi: Int = currentDensityDpi()
    private var cachedStyle: IconStyleConfig = currentStyle()
    private var cachedNightMode: Boolean = UiTheme.isNightMode(appContext)
    private var customPaletteSet: Boolean = false
    private var themedBgColor: Int = UiTheme.of(appContext).accentContainer
    private var themedFgColor: Int = UiTheme.of(appContext).accent

    fun iconFor(app: AppRepository.InstalledApp): Drawable? {
        ensureCacheUpToDate()
        cache.get(app.key)?.let { return cloneDrawable(it) }

        val drawable = loadIntoCache(app) ?: return null
        return cloneDrawable(drawable)
    }

    fun prewarm(apps: List<AppRepository.InstalledApp>) {
        if (apps.isEmpty()) return
        val snapshot = apps.toList()
        synchronized(prewarmLock) {
            prewarmJob?.cancel()
            prewarmJob = prewarmScope.launch {
                ensureCacheUpToDate()
                for (app in snapshot) {
                    if (!isActive) break
                    if (cache.get(app.key) == null) {
                        loadIntoCache(app)
                    }
                }
            }
        }
    }

    fun invalidate(key: String) {
        cache.remove(key)
    }

    fun invalidatePackage(packageName: String) {
        if (packageName.isEmpty()) return
        val prefix = "a:$packageName/"
        for (key in cache.snapshot().keys) {
            if (key.startsWith(prefix)) {
                cache.remove(key)
            }
        }
    }

    fun invalidateAll() {
        cancelPrewarm()
        synchronized(stateLock) {
            cachedDensityDpi = currentDensityDpi()
            cachedStyle = currentStyle()
            cachedNightMode = UiTheme.isNightMode(appContext)
        }
        cache.evictAll()
        iconPackManager?.clearCache()
    }

    fun setThemedPalette(bgColor: Int, fgColor: Int) {
        val shouldEvict = synchronized(stateLock) {
            val changed = !customPaletteSet || themedBgColor != bgColor || themedFgColor != fgColor
            customPaletteSet = true
            themedBgColor = bgColor
            themedFgColor = fgColor
            changed && currentStyle().themedIcons
        }
        if (shouldEvict) {
            cancelPrewarm()
            cache.evictAll()
        }
    }

    private fun loadIntoCache(app: AppRepository.InstalledApp): Drawable? {
        val style = currentStyle()
        val raw = loadRawIcon(app, style) ?: return null
        val styled = applyStyle(raw, style)
        cache.put(app.key, styled)
        return styled
    }

    private fun loadRawIcon(app: AppRepository.InstalledApp, style: IconStyleConfig): Drawable? {
        val packPkg = style.iconPackPackage
        if (!packPkg.isNullOrBlank()) {
            val packIcon = runCatching {
                iconPackManager?.loadIcon(packPkg, app.component)
            }.getOrNull()
            if (packIcon != null) return packIcon
        }

        val density = currentDensityDpi()
        return runCatching {
            launcherApps?.getActivityList(app.component.packageName, app.user)
                ?.firstOrNull { it.componentName == app.component }
                ?.getBadgedIcon(density)
        }.getOrNull()
    }

    private fun applyStyle(raw: Drawable, style: IconStyleConfig): Drawable {
        if (!style.themedIcons && style.shape == IconShape.SYSTEM) {
            return raw
        }

        val sizePx = targetIconSizePx()
        return if (style.themedIcons) {
            renderThemedIcon(raw, style.shape, sizePx)
        } else {
            renderShapedIcon(raw, style.shape, sizePx)
        }
    }

    private fun renderThemedIcon(raw: Drawable, shape: IconShape, sizePx: Int): Drawable {
        val (bgColor, fgColor) = resolveThemedColors()
        val shapePath = resolveShapePath(shape, raw, sizePx)

        val monochrome = extractMonochromeLayer(raw)
        if (monochrome != null) {
            return renderMaskedBitmap(sizePx, shapePath) { canvas ->
                canvas.drawColor(bgColor)
                val tinted = cloneDrawable(monochrome)
                tinted.colorFilter = PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN)
                val inset = (sizePx * ADAPTIVE_FOREGROUND_INSET_RATIO).toInt()
                tinted.setBounds(-inset, -inset, sizePx + inset, sizePx + inset)
                tinted.draw(canvas)
            }
        }

        // Graceful fallback for icons without a monochrome layer: keep the crisp icon
        // framed inside the themed container & chosen shape so no app ever turns blank.
        return renderMaskedBitmap(sizePx, shapePath) { canvas ->
            canvas.drawColor(bgColor)
            if (raw is AdaptiveIconDrawable) {
                drawAdaptiveLayers(canvas, raw, sizePx)
            } else {
                val pad = (sizePx * LEGACY_THEMED_PADDING_RATIO).toInt()
                val copy = cloneDrawable(raw)
                copy.setBounds(pad, pad, sizePx - pad, sizePx - pad)
                copy.draw(canvas)
            }
        }
    }

    private fun renderShapedIcon(raw: Drawable, shape: IconShape, sizePx: Int): Drawable {
        val shapePath = buildShapePath(shape, sizePx)
        return renderMaskedBitmap(sizePx, shapePath) { canvas ->
            if (raw is AdaptiveIconDrawable) {
                drawAdaptiveLayers(canvas, raw, sizePx)
            } else {
                val copy = cloneDrawable(raw)
                copy.setBounds(0, 0, sizePx, sizePx)
                copy.draw(canvas)
            }
        }
    }

    private fun drawAdaptiveLayers(canvas: Canvas, adaptive: AdaptiveIconDrawable, sizePx: Int) {
        val bgInset = (sizePx * ADAPTIVE_BACKGROUND_INSET_RATIO).toInt()
        val fgInset = (sizePx * ADAPTIVE_FOREGROUND_INSET_RATIO).toInt()

        adaptive.background?.let { bg ->
            val bgCopy = cloneDrawable(bg)
            bgCopy.setBounds(-bgInset, -bgInset, sizePx + bgInset, sizePx + bgInset)
            bgCopy.draw(canvas)
        }
        adaptive.foreground?.let { fg ->
            val fgCopy = cloneDrawable(fg)
            fgCopy.setBounds(-fgInset, -fgInset, sizePx + fgInset, sizePx + fgInset)
            fgCopy.draw(canvas)
        }
    }

    private fun renderMaskedBitmap(
        sizePx: Int,
        shapePath: Path,
        drawContent: (Canvas) -> Unit,
    ): Drawable {
        val content = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        try {
            val contentCanvas = Canvas(content)
            drawContent(contentCanvas)

            val outputCanvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(content, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            outputCanvas.drawPath(shapePath, paint)
        } finally {
            content.recycle()
        }
        return BitmapDrawable(appContext.resources, output)
    }

    private fun extractMonochromeLayer(raw: Drawable): Drawable? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (raw !is AdaptiveIconDrawable) return null
        return raw.monochrome
    }

    private fun resolveShapePath(shape: IconShape, raw: Drawable, sizePx: Int): Path {
        if (shape != IconShape.SYSTEM) {
            return buildShapePath(shape, sizePx)
        }
        if (raw is AdaptiveIconDrawable) {
            val systemMask = runCatching {
                val copy = cloneDrawable(raw)
                if (copy is AdaptiveIconDrawable) {
                    copy.setBounds(0, 0, sizePx, sizePx)
                    Path(copy.iconMask)
                } else {
                    null
                }
            }.getOrNull()
            if (systemMask != null && !systemMask.isEmpty) {
                val bounds = RectF()
                systemMask.computeBounds(bounds, true)
                if (bounds.width() >= sizePx * 0.5f && bounds.height() >= sizePx * 0.5f) {
                    return systemMask
                }
            }
        }
        return buildShapePath(IconShape.CIRCLE, sizePx)
    }

    private fun buildShapePath(shape: IconShape, sizePx: Int): Path {
        val s = sizePx.toFloat()
        val r = s / 2f
        val path = Path()
        when (shape) {
            IconShape.SYSTEM,
            IconShape.CIRCLE,
            -> path.addCircle(r, r, r, Path.Direction.CW)

            IconShape.ROUNDED_SQUARE -> {
                val corner = s * 0.24f
                path.addRoundRect(RectF(0f, 0f, s, s), corner, corner, Path.Direction.CW)
            }

            IconShape.SQUIRCLE -> {
                val c = s * 0.07f
                path.moveTo(r, 0f)
                path.cubicTo(s - c, 0f, s, c, s, r)
                path.cubicTo(s, s - c, s - c, s, r, s)
                path.cubicTo(c, s, 0f, s - c, 0f, r)
                path.cubicTo(0f, c, c, 0f, r, 0f)
                path.close()
            }

            IconShape.TEARDROP -> {
                val smallCorner = s * 0.14f
                val radii = floatArrayOf(
                    r, r,
                    r, r,
                    smallCorner, smallCorner,
                    r, r,
                )
                path.addRoundRect(RectF(0f, 0f, s, s), radii, Path.Direction.CW)
            }
        }
        return path
    }

    private fun resolveThemedColors(): Pair<Int, Int> = synchronized(stateLock) {
        if (customPaletteSet) {
            themedBgColor to themedFgColor
        } else {
            val palette = UiTheme.of(appContext)
            palette.accentContainer to palette.accent
        }
    }

    private fun currentStyle(): IconStyleConfig = prefs?.iconStyle() ?: IconStyleConfig()

    private fun currentDensityDpi(): Int = appContext.resources.displayMetrics.densityDpi

    private fun targetIconSizePx(): Int {
        val density = appContext.resources.displayMetrics.density
        return maxOf(MIN_RENDER_SIZE_PX, (MAX_ICON_SIZE_DP * density).toInt())
    }

    private fun ensureCacheUpToDate() {
        val density = currentDensityDpi()
        val style = currentStyle()
        val nightMode = UiTheme.isNightMode(appContext)
        val shouldEvict = synchronized(stateLock) {
            val densityChanged = density != cachedDensityDpi
            val styleChanged = style != cachedStyle
            val autoPaletteChanged = !customPaletteSet && style.themedIcons && nightMode != cachedNightMode
            if (densityChanged || styleChanged || autoPaletteChanged) {
                cachedDensityDpi = density
                cachedStyle = style
                cachedNightMode = nightMode
                true
            } else {
                false
            }
        }
        if (shouldEvict) {
            cache.evictAll()
        }
    }

    private fun cancelPrewarm() {
        synchronized(prewarmLock) {
            prewarmJob?.cancel()
            prewarmJob = null
        }
    }

    private fun cloneDrawable(drawable: Drawable): Drawable =
        drawable.constantState?.newDrawable(appContext.resources)?.mutate() ?: drawable

    private companion object {
        const val MIN_RENDER_SIZE_PX = 192
        const val MAX_ICON_SIZE_DP = 64f
        const val ADAPTIVE_BACKGROUND_INSET_RATIO = 0.25f
        const val ADAPTIVE_FOREGROUND_INSET_RATIO = 0.22f
        const val LEGACY_THEMED_PADDING_RATIO = 0.10f
    }
}
