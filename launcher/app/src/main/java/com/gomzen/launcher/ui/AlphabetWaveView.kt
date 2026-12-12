/*
 * Header Doc:
 * - Purpose: Niagara-style ergonomic right-edge alphabet wave that stays hidden at rest, passes leftward horizontal swipes through to HomeWorkspacePager for Right Spaces, and appears on tap or vertical scroll with zero-allocation per-frame drawing and TalkBack accessibility support.
 * - Used by: HomeActivity.
 * - Dependencies: WaveEntry, WaveKind, SurfaceMode, WallpaperTheme, Tokens, ViewConfiguration, R.string.alphabet_wave_desc.
 * - Public entries: AlphabetWaveView (isActiveDrag, submit, setActiveMode, applyPalette, hideImmediately, performClick, callbacks).
 * - Side effects: Animates visibilityAlpha and waveProgress via ValueAnimator; caches label strings, band metrics, and shadow layers; defers touch claiming when hidden at rest so leftward swipes pass to parent; releases parent intercept on hide/release; triggers CLOCK_TICK haptics; opens All Apps at top on accessibility click.
 */
package com.gomzen.launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import com.gomzen.launcher.R
import com.gomzen.launcher.model.SurfaceMode
import com.gomzen.launcher.model.WaveEntry
import com.gomzen.launcher.model.WaveKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class AlphabetWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onSelectHome: (() -> Unit)? = null
    var onSelectLetter: ((Char, Int) -> Unit)? = null
    var onSelectSearch: (() -> Unit)? = null
    var onWaveActiveChanged: ((Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val handleTextSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        Tokens.WAVE_HANDLE_TEXT_SP,
        resources.displayMetrics,
    )
    private val decelerateInterpolator = DecelerateInterpolator()

    private var entries: List<WaveEntry> = emptyList()
    private var entryLabels: Array<String> = emptyArray()
    private var activeMode: SurfaceMode = SurfaceMode.HOME
    private var palette: WallpaperTheme.Palette = WallpaperTheme.DARK_WALLPAPER

    private var bandStartY = 0f
    private var bandStep = 1f
    private var bandTotalHeight = 0f
    private var lastBandHeight = -1
    private var lastBandPadTop = -1
    private var lastBandPadBottom = -1
    private var lastBandCount = -1

    private var lastGlyphShadowColor = 0
    private var lastGlyphShadowRadius = -1f
    private var lastGlyphShadowDy = -1f
    private var lastHandleShadowColor = 0
    private var handleShadowSet = false

    private var isDragging = false
    private var isPendingTouch = false
    private var downX = 0f
    private var downY = 0f
    private var handlingTouchUp = false
    private var activeIndex = -1
    private var touchY = 0f

    private var visibilityAlpha = 0f
    private var fadeTarget = 0f
    private var fadeAnimator: ValueAnimator? = null

    private var waveProgress = 0f
    private var waveAnimator: ValueAnimator? = null

    private val autoHideRunnable = Runnable {
        if (!isDragging) {
            animateVisibility(0f, Tokens.WAVE_FADE_OUT_MS)
        }
    }

    val isActiveDrag: Boolean
        get() = isDragging

    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = LauncherFonts.ui(context)
    }

    private val strokeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val handleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val handleGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = LauncherFonts.uiBold(context)
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val starPath = Path()

    init {
        isFocusable = true
        isClickable = true
        contentDescription = context.getString(R.string.alphabet_wave_desc)
        applyPalette(WallpaperTheme.DARK_WALLPAPER)
    }

    fun submit(newEntries: List<WaveEntry>) {
        entries = newEntries
        entryLabels = Array(newEntries.size) { i -> newEntries[i].symbol.toString() }
        lastBandCount = -1
        if (!isDragging) activeIndex = -1
        invalidate()
    }

    fun setActiveMode(mode: SurfaceMode) {
        if (activeMode == mode) return
        activeMode = mode
        invalidate()
    }

    fun applyPalette(newPalette: WallpaperTheme.Palette) {
        palette = newPalette
        handleGlyphPaint.color = newPalette.ui.onSurface
        handleStrokePaint.color = handleGlyphPaint.color
        invalidate()
    }

    fun hideImmediately() {
        removeCallbacks(autoHideRunnable)
        fadeAnimator?.cancel()
        waveAnimator?.cancel()
        isPendingTouch = false
        if (isDragging) {
            isDragging = false
            onWaveActiveChanged?.invoke(false)
        }
        parent?.requestDisallowInterceptTouchEvent(false)
        activeIndex = -1
        fadeTarget = 0f
        visibilityAlpha = 0f
        waveProgress = 0f
        invalidate()
    }

    private fun scheduleAutoHide() {
        removeCallbacks(autoHideRunnable)
        postDelayed(autoHideRunnable, RELEASE_HIDE_DELAY_MS)
    }

    private fun animateVisibility(target: Float, durationMs: Long) {
        if (fadeTarget == target &&
            (fadeAnimator?.isRunning == true || abs(visibilityAlpha - target) < 0.005f)
        ) {
            return
        }
        fadeAnimator?.cancel()
        fadeTarget = target
        if (abs(visibilityAlpha - target) < 0.005f) {
            visibilityAlpha = target
            invalidate()
            return
        }
        fadeAnimator = ValueAnimator.ofFloat(visibilityAlpha, target).apply {
            duration = durationMs
            interpolator = decelerateInterpolator
            addUpdateListener { anim ->
                visibilityAlpha = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun ensureBand() {
        val count = entries.size.coerceAtLeast(1)
        if (height == lastBandHeight &&
            paddingTop == lastBandPadTop &&
            paddingBottom == lastBandPadBottom &&
            count == lastBandCount
        ) {
            return
        }
        lastBandHeight = height
        lastBandPadTop = paddingTop
        lastBandPadBottom = paddingBottom
        lastBandCount = count
        val topPad = paddingTop + 16f * density
        val bottomPad = paddingBottom + Tokens.WAVE_BOTTOM_CUSHION_DP * density
        val usableHeight = (height - topPad - bottomPad).coerceAtLeast(1f)
        bandStep = (usableHeight / count).coerceAtMost(Tokens.WAVE_MAX_STEP_DP * density)
        bandTotalHeight = bandStep * count
        bandStartY = topPad + (usableHeight - bandTotalHeight) * 0.58f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty() || height <= 0 || visibilityAlpha <= 0.005f) return

        ensureBand()
        val idleX = width - Tokens.LIST_INSET_END * density * 0.42f
        val bulgePx = Tokens.WAVE_BULGE_OFFSET_DP * density
        val radiusPx = Tokens.WAVE_RADIUS_DP * density
        val baseTextSize = (bandStep * 0.58f).coerceIn(Tokens.RAIL_FONT_MIN * density, Tokens.RAIL_FONT_MAX * density)

        val fadedShadow = scaleAlpha(palette.shadowColor, visibilityAlpha)
        if (fadedShadow != lastGlyphShadowColor ||
            palette.shadowRadius != lastGlyphShadowRadius ||
            palette.shadowDy != lastGlyphShadowDy
        ) {
            lastGlyphShadowColor = fadedShadow
            lastGlyphShadowRadius = palette.shadowRadius
            lastGlyphShadowDy = palette.shadowDy
            glyphPaint.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, fadedShadow)
            strokeIconPaint.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, fadedShadow)
        }

        for (i in entries.indices) {
            val entry = entries[i]
            val cy = bandStartY + bandStep * i + bandStep / 2f

            val influence = if (waveProgress > 0.001f) {
                val norm = (abs(cy - touchY) / radiusPx).coerceIn(0f, 1f)
                val c = cos(norm * PI / 2.0).toFloat()
                c * c
            } else {
                0f
            }

            val cx = idleX - bulgePx * influence * waveProgress
            val scale = 1f + 0.35f * influence * waveProgress
            val isHighlighted = (i == activeIndex) || (activeMode == SurfaceMode.HOME && entry.kind == WaveKind.HOME)

            val baseColor = if (isHighlighted || influence > 0.35f) palette.primary else palette.muted
            val color = scaleAlpha(baseColor, visibilityAlpha)
            val itemTextSize = baseTextSize * scale

            when (entry.kind) {
                WaveKind.HOME -> {
                    glyphPaint.color = color
                    drawStar(canvas, cx, cy, itemTextSize * 0.45f, glyphPaint)
                }

                WaveKind.SEARCH -> {
                    strokeIconPaint.color = color
                    strokeIconPaint.strokeWidth = (itemTextSize * 0.14f).coerceAtLeast(1.4f * density)
                    drawSearchIcon(canvas, cx, cy, itemTextSize * 0.42f, strokeIconPaint)
                }

                WaveKind.LETTER -> {
                    glyphPaint.color = color
                    glyphPaint.textSize = itemTextSize
                    val baseline = cy - (glyphPaint.descent() + glyphPaint.ascent()) / 2f
                    canvas.drawText(entryLabels[i], cx, baseline, glyphPaint)
                }
            }
        }

        val handleFactor = visibilityAlpha * waveProgress
        if (handleFactor > 0.05f && activeIndex in entries.indices) {
            val active = entries[activeIndex]
            val handleRadius = Tokens.WAVE_HANDLE_DIAMETER_DP * density / 2f
            val handleCx = idleX - bulgePx * waveProgress - handleRadius - 16f * density
            val handleCy = touchY.coerceIn(bandStartY, bandStartY + bandTotalHeight)

            val surfaceBase = palette.ui.surfaceElevated
            handleBgPaint.color = scaleAlpha(surfaceBase, handleFactor)
            val handleShadow = scaleAlpha(0x44000000, handleFactor)
            if (!handleShadowSet || handleShadow != lastHandleShadowColor) {
                handleShadowSet = true
                lastHandleShadowColor = handleShadow
                handleBgPaint.setShadowLayer(4f * density, 0f, 2f * density, handleShadow)
            }
            canvas.drawCircle(handleCx, handleCy, handleRadius, handleBgPaint)

            val contentAlpha = (255 * handleFactor).roundToInt().coerceIn(0, 255)
            handleGlyphPaint.alpha = contentAlpha
            handleStrokePaint.alpha = contentAlpha

            when (active.kind) {
                WaveKind.HOME -> drawStar(canvas, handleCx, handleCy, handleRadius * 0.48f, handleGlyphPaint)
                WaveKind.SEARCH -> {
                    handleStrokePaint.strokeWidth = 2.2f * density
                    drawSearchIcon(canvas, handleCx, handleCy, handleRadius * 0.44f, handleStrokePaint)
                }

                WaveKind.LETTER -> {
                    handleGlyphPaint.textSize = handleTextSizePx
                    val baseline = handleCy - (handleGlyphPaint.descent() + handleGlyphPaint.ascent()) / 2f
                    canvas.drawText(entryLabels[activeIndex], handleCx, baseline, handleGlyphPaint)
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (entries.isEmpty() || height <= 0) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val touchStrip = Tokens.WAVE_TOUCH_STRIP_DP * density
                ensureBand()
                val vPad = 20f * density
                if (event.x < width - touchStrip ||
                    event.y < bandStartY - vPad ||
                    event.y > bandStartY + bandTotalHeight + vPad
                ) {
                    return false
                }

                if (!isDragging && visibilityAlpha < 0.05f) {
                    isPendingTouch = true
                    downX = event.rawX
                    downY = event.rawY
                    touchY = event.y
                    return true
                }

                isPendingTouch = false
                activateWaveDrag(event.y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isPendingTouch) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dx < -touchSlop && abs(dx) > abs(dy) * 1.4f) {
                        isPendingTouch = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (abs(dy) > touchSlop) {
                        isPendingTouch = false
                        activateWaveDrag(event.y)
                        return true
                    }
                    return true
                }
                if (!isDragging) return false
                touchY = event.y
                updateSelectionAt(event.y)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isPendingTouch) {
                    isPendingTouch = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        touchY = event.y
                        removeCallbacks(autoHideRunnable)
                        animateVisibility(1f, Tokens.WAVE_FADE_IN_MS)
                        updateSelectionAt(event.y)
                        val selected = activeIndex.takeIf { it in entries.indices }?.let { entries[it] }
                        activeIndex = -1
                        if (selected?.kind == WaveKind.SEARCH) {
                            hideImmediately()
                            onSelectSearch?.invoke()
                        } else {
                            scheduleAutoHide()
                        }
                        handlingTouchUp = true
                        performClick()
                        handlingTouchUp = false
                        return true
                    }
                    return false
                }
                if (!isDragging) return false
                parent?.requestDisallowInterceptTouchEvent(false)
                val selected = activeIndex.takeIf { it in entries.indices }?.let { entries[it] }
                isDragging = false
                activeIndex = -1
                animateWave(0f)
                onWaveActiveChanged?.invoke(false)
                if (event.actionMasked == MotionEvent.ACTION_UP && selected?.kind == WaveKind.SEARCH) {
                    hideImmediately()
                    onSelectSearch?.invoke()
                } else {
                    scheduleAutoHide()
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    handlingTouchUp = true
                    performClick()
                    handlingTouchUp = false
                }
                return true
            }
        }
        return false
    }

    private fun activateWaveDrag(y: Float) {
        parent?.requestDisallowInterceptTouchEvent(true)
        isDragging = true
        touchY = y
        removeCallbacks(autoHideRunnable)
        animateVisibility(1f, Tokens.WAVE_FADE_IN_MS)
        animateWave(1f)
        onWaveActiveChanged?.invoke(true)
        updateSelectionAt(y)
    }

    override fun onDetachedFromWindow() {
        isPendingTouch = false
        removeCallbacks(autoHideRunnable)
        fadeAnimator?.cancel()
        waveAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun updateSelectionAt(y: Float) {
        ensureBand()
        val idx = ((y - bandStartY) / bandStep).toInt().coerceIn(0, entries.lastIndex)
        if (idx != activeIndex) {
            activeIndex = idx
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val entry = entries[idx]
            when (entry.kind) {
                WaveKind.HOME -> onSelectHome?.invoke()
                WaveKind.LETTER -> onSelectLetter?.invoke(entry.symbol, entry.targetPosition)
                WaveKind.SEARCH -> Unit
            }
            invalidate()
        }
    }

    private fun animateWave(target: Float) {
        waveAnimator?.cancel()
        waveAnimator = ValueAnimator.ofFloat(waveProgress, target).apply {
            duration = 150L
            interpolator = decelerateInterpolator
            addUpdateListener { anim ->
                waveProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun scaleAlpha(argb: Int, factor: Float): Int {
        val baseAlpha = Color.alpha(argb)
        val scaled = (baseAlpha * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (scaled shl 24) or (argb and 0x00FFFFFF)
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, outerR: Float, paint: Paint) {
        val innerR = outerR * 0.44f
        starPath.reset()
        for (i in 0 until 10) {
            val angle = -PI / 2.0 + i * (PI / 5.0)
            val r = if (i % 2 == 0) outerR else innerR
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) starPath.moveTo(x, y) else starPath.lineTo(x, y)
        }
        starPath.close()
        canvas.drawPath(starPath, paint)
    }

    private fun drawSearchIcon(canvas: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint) {
        val circleR = radius * 0.56f
        val circleCx = cx - radius * 0.18f
        val circleCy = cy - radius * 0.18f
        canvas.drawCircle(circleCx, circleCy, circleR, paint)
        val startOffset = circleR * 0.71f
        canvas.drawLine(
            circleCx + startOffset,
            circleCy + startOffset,
            cx + radius * 0.78f,
            cy + radius * 0.78f,
            paint,
        )
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (!handlingTouchUp) {
            val firstLetter = entries.firstOrNull { it.kind == WaveKind.LETTER }
            if (firstLetter != null) {
                onSelectLetter?.invoke(firstLetter.symbol, firstLetter.targetPosition)
            }
        }
        return true
    }

    private companion object {
        const val RELEASE_HIDE_DELAY_MS = 550L
    }
}
