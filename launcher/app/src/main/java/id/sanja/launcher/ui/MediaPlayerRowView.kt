/*
 * Header Doc:
 * - Purpose: Frameless Niagara-style inline Home screen media player row with rounded artwork and Canvas transport buttons.
 * - Used by: HomeAdapter (TYPE_MEDIA view holder).
 * - Dependencies: MediaState, WallpaperTheme, Tokens, strings.xml, android.util.LruCache.
 * - Public entries: MediaPlayerRowView (bind).
 * - Side effects: Caches fallback app icons by package name, reuses RippleDrawables and press interpolator across binds, disables button container clipping for prevBtn ripple, and triggers media open/control/long-click callbacks.
 */
package id.sanja.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import id.sanja.launcher.R
import id.sanja.launcher.media.MediaState

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class MediaPlayerRowView(context: Context) : FrameLayout(context) {

    private val rowContainer: LinearLayout
    private val artFrame: FrameLayout
    private val artImage: ImageView
    private val fallbackIcon: ImageView
    private val titleView: TextView
    private val artistView: TextView
    private val prevBtn: ImageView
    private val playPauseBtn: ImageView
    private val nextBtn: ImageView

    private val prevDrawable = MediaGlyphDrawable(MediaGlyphDrawable.Kind.PREV)
    private val playPauseDrawable = MediaGlyphDrawable(MediaGlyphDrawable.Kind.PLAY)
    private val nextDrawable = MediaGlyphDrawable(MediaGlyphDrawable.Kind.NEXT)
    private val noteDrawable = MediaGlyphDrawable(MediaGlyphDrawable.Kind.NOTE)

    private val pressInterpolator = DecelerateInterpolator()
    private val rowRippleDrawable: RippleDrawable = rowRipple(isDark = true)
    private val prevRippleDrawable: RippleDrawable = circleRipple(isDark = true)
    private val playPauseRippleDrawable: RippleDrawable = circleRipple(isDark = true)
    private val nextRippleDrawable: RippleDrawable = circleRipple(isDark = true)
    private val fallbackArtBg: GradientDrawable = GradientDrawable().apply {
        cornerRadius = context.dpFloat(Tokens.MEDIA_ARTWORK_RADIUS_DP)
        setColor(0x26FFFFFF)
    }
    private val fallbackIconCache = object : LruCache<String, Drawable>(12) {}
    private val missingIconPackages = HashSet<String>()
    private var lastRippleDark: Boolean? = null

    init {
        isClickable = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

        val pad = context.dp(Tokens.MEDIA_PADDING_DP)
        rowContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            clipChildren = false
            clipToPadding = false
            background = rowRippleDrawable
            setPadding(pad, pad, pad, pad)
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(Tokens.MEDIA_TOP_GAP_DP)
                bottomMargin = context.dp(Tokens.MEDIA_BOTTOM_GAP_DP)
            }
        }

        val artSize = context.dp(Tokens.MEDIA_ARTWORK_SIZE_DP)
        val artRadius = context.dpFloat(Tokens.MEDIA_ARTWORK_RADIUS_DP)
        artFrame = FrameLayout(context).apply {
            elevation = context.dpFloat(2)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, artRadius)
                }
            }
            layoutParams = LinearLayout.LayoutParams(artSize, artSize)
        }

        artImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        fallbackIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val iconSize = context.dp(36)
            layoutParams = LayoutParams(iconSize, iconSize, Gravity.CENTER)
        }
        artFrame.addView(artImage)
        artFrame.addView(fallbackIcon)

        val textAndControls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(Tokens.MEDIA_CONTENT_GAP_DP)
            }
        }

        titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.LABEL_TEXT_SP)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

        artistView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(2)
            }
        }

        val btnSize = context.dp(Tokens.MEDIA_BUTTON_SIZE_DP)
        val iconPad = (btnSize - context.dp(Tokens.MEDIA_BUTTON_ICON_DP)) / 2
        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(4)
                marginStart = -iconPad
            }
        }

        prevBtn = buildControlButton(btnSize, iconPad, prevDrawable, prevRippleDrawable, context.getString(R.string.media_prev_desc))
        playPauseBtn = buildControlButton(btnSize, iconPad, playPauseDrawable, playPauseRippleDrawable, context.getString(R.string.media_play_desc))
        nextBtn = buildControlButton(btnSize, iconPad, nextDrawable, nextRippleDrawable, context.getString(R.string.media_next_desc))

        val gap = context.dp(Tokens.MEDIA_BUTTON_GAP_DP)
        controlsRow.addView(prevBtn)
        controlsRow.addView(
            playPauseBtn,
            LinearLayout.LayoutParams(btnSize, btnSize).apply {
                marginStart = gap
                marginEnd = gap
            },
        )
        controlsRow.addView(nextBtn)

        textAndControls.addView(titleView)
        textAndControls.addView(artistView)
        textAndControls.addView(controlsRow)

        rowContainer.addView(artFrame)
        rowContainer.addView(textAndControls)
        addView(rowContainer)
    }

    fun bind(
        state: MediaState,
        palette: WallpaperTheme.Palette,
        onOpen: () -> Unit,
        onPrev: () -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onLongClick: () -> Unit,
    ) {
        if (lastRippleDark != palette.isDarkWallpaper) {
            lastRippleDark = palette.isDarkWallpaper
            val rowCsl = ColorStateList.valueOf(if (palette.isDarkWallpaper) 0x29FFFFFF else 0x1A000000)
            val btnCsl = ColorStateList.valueOf(if (palette.isDarkWallpaper) 0x33FFFFFF else 0x22000000)
            rowRippleDrawable.setColor(rowCsl)
            prevRippleDrawable.setColor(btnCsl)
            playPauseRippleDrawable.setColor(btnCsl)
            nextRippleDrawable.setColor(btnCsl)
            fallbackArtBg.setColor(if (palette.isDarkWallpaper) 0x26FFFFFF else 0x16000000)
        }
        rowContainer.setOnClickListener { onOpen() }
        rowContainer.setOnLongClickListener {
            onLongClick()
            true
        }

        if (state.artwork != null && !state.artwork.isRecycled) {
            artFrame.background = null
            artImage.visibility = View.VISIBLE
            fallbackIcon.visibility = View.GONE
            artImage.setImageBitmap(state.artwork)
        } else {
            artImage.visibility = View.GONE
            artImage.setImageDrawable(null)
            fallbackIcon.visibility = View.VISIBLE
            if (artFrame.background !== fallbackArtBg) {
                artFrame.background = fallbackArtBg
            }
            val appIcon = resolveFallbackAppIcon(state.packageName)
            if (appIcon != null) {
                fallbackIcon.setImageDrawable(appIcon)
            } else {
                noteDrawable.setStyle(palette.primary, palette.shadowColor, palette.shadowRadius, palette.shadowDy)
                fallbackIcon.setImageDrawable(noteDrawable)
            }
        }

        titleView.text = state.title.ifBlank { context.getString(R.string.media_unknown_track) }
        titleView.setTextColor(palette.primary)
        titleView.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, palette.shadowColor)

        if (state.artist.isNotEmpty()) {
            artistView.visibility = View.VISIBLE
            artistView.text = state.artist
            artistView.setTextColor(palette.muted)
            artistView.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, palette.shadowColor)
        } else {
            artistView.visibility = View.GONE
        }

        prevDrawable.setStyle(palette.primary, palette.shadowColor, palette.shadowRadius, palette.shadowDy)
        playPauseDrawable.kind = if (state.isPlaying) MediaGlyphDrawable.Kind.PAUSE else MediaGlyphDrawable.Kind.PLAY
        playPauseDrawable.setStyle(palette.primary, palette.shadowColor, palette.shadowRadius, palette.shadowDy)
        nextDrawable.setStyle(palette.primary, palette.shadowColor, palette.shadowRadius, palette.shadowDy)

        prevBtn.isEnabled = state.canSkipPrev
        prevBtn.alpha = if (state.canSkipPrev) 1f else 0.34f
        prevBtn.setOnClickListener { if (state.canSkipPrev) onPrev() }

        playPauseBtn.isEnabled = state.canPlayPause
        playPauseBtn.alpha = if (state.canPlayPause) 1f else 0.34f
        playPauseBtn.contentDescription = context.getString(
            if (state.isPlaying) R.string.media_pause_desc else R.string.media_play_desc,
        )
        playPauseBtn.setOnClickListener { if (state.canPlayPause) onPlayPause() }

        nextBtn.isEnabled = state.canSkipNext
        nextBtn.alpha = if (state.canSkipNext) 1f else 0.34f
        nextBtn.setOnClickListener { if (state.canSkipNext) onNext() }
    }

    private fun resolveFallbackAppIcon(packageName: String): Drawable? {
        if (packageName.isBlank()) return null
        fallbackIconCache.get(packageName)?.let { return it }
        if (packageName in missingIconPackages) return null
        val loaded = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
        if (loaded != null) {
            fallbackIconCache.put(packageName, loaded)
        } else {
            missingIconPackages.add(packageName)
        }
        return loaded
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControlButton(
        sizePx: Int,
        padPx: Int,
        drawable: MediaGlyphDrawable,
        rippleBg: RippleDrawable,
        desc: String,
    ): ImageView = ImageView(context).apply {
        setImageDrawable(drawable)
        background = rippleBg
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = desc
        isClickable = true
        isFocusable = true
        setPadding(padPx, padPx, padPx, padPx)
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        setOnTouchListener { v, event ->
            val target = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> 0.88f
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
                else -> return@setOnTouchListener false
            }
            v.animate()
                .scaleX(target).scaleY(target)
                .setDuration(Tokens.PRESS_DURATION_MS.toLong())
                .setInterpolator(pressInterpolator)
                .start()
            false
        }
    }

    private fun rowRipple(isDark: Boolean): RippleDrawable {
        val color = if (isDark) 0x29FFFFFF else 0x1A000000
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dpFloat(Tokens.RIPPLE_CORNER_RADIUS_DP)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(color), null, mask)
    }

    private fun circleRipple(isDark: Boolean): RippleDrawable {
        val color = if (isDark) 0x33FFFFFF else 0x22000000
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(color), null, mask)
    }

    private class MediaGlyphDrawable(var kind: Kind) : Drawable() {

        enum class Kind { PREV, PLAY, PAUSE, NEXT, NOTE }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Tokens.TEXT_LIGHT
        }
        private val path = Path()

        fun setStyle(color: Int, shadowColor: Int, shadowRadius: Float, shadowDy: Float) {
            paint.color = color
            if (shadowRadius > 0f && shadowColor != Color.TRANSPARENT) {
                paint.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
            } else {
                paint.clearShadowLayer()
            }
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val s = minOf(b.width(), b.height()).toFloat()
            val u = s / 24f

            canvas.save()
            canvas.translate(b.left + (b.width() - s) * 0.5f, b.top + (b.height() - s) * 0.5f)
            paint.style = Paint.Style.FILL

            when (kind) {
                Kind.PREV -> {
                    canvas.drawRoundRect(5f * u, 6f * u, 7.2f * u, 18f * u, 1f * u, 1f * u, paint)
                    path.reset()
                    path.moveTo(9f * u, 12f * u)
                    path.lineTo(18.5f * u, 6.2f * u)
                    path.lineTo(18.5f * u, 17.8f * u)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                Kind.NEXT -> {
                    path.reset()
                    path.moveTo(5.5f * u, 6.2f * u)
                    path.lineTo(15f * u, 12f * u)
                    path.lineTo(5.5f * u, 17.8f * u)
                    path.close()
                    canvas.drawPath(path, paint)
                    canvas.drawRoundRect(16.8f * u, 6f * u, 19f * u, 18f * u, 1f * u, 1f * u, paint)
                }
                Kind.PLAY -> {
                    path.reset()
                    path.moveTo(7.5f * u, 5.2f * u)
                    path.lineTo(19f * u, 12f * u)
                    path.lineTo(7.5f * u, 18.8f * u)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                Kind.PAUSE -> {
                    canvas.drawRoundRect(6.5f * u, 5.5f * u, 10.2f * u, 18.5f * u, 1.2f * u, 1.2f * u, paint)
                    canvas.drawRoundRect(13.8f * u, 5.5f * u, 17.5f * u, 18.5f * u, 1.2f * u, 1.2f * u, paint)
                }
                Kind.NOTE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (2.1f * u).coerceAtLeast(1.5f)
                    canvas.drawLine(11f * u, 16.5f * u, 11f * u, 5.5f * u, paint)
                    canvas.drawLine(11f * u, 5.5f * u, 17.5f * u, 7f * u, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(8.6f * u, 16.8f * u, 3.0f * u, paint)
                }
            }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
