/*
 * Header Doc:
 * - Purpose: Custom Paint-drawn clock supporting Inline and Stacked styles, custom project fonts (defaulting to archia-regular), and dynamic text sizing.
 * - Used by: HomeAdapter, StyleFontSheetView.
 * - Dependencies: Tokens, WallpaperTheme, LauncherFonts, ClockStyle, HomeAlign.
 * - Public entries: ClockView (setTime, setTextSizeDp, setClockTypeface, setClockStyle, applyPalette).
 * - Side effects: Triggers requestLayout()/invalidate() when time string, style, typeface, size, or palette changes.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import id.sanja.launcher.model.ClockStyle
import id.sanja.launcher.model.HomeAlign
import kotlin.math.ceil

class ClockView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val line1Bounds = Rect()
    private val line2Bounds = Rect()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Tokens.CLOCK_TEXT_DP * density
        typeface = LauncherFonts.ui(context)
        color = Tokens.TEXT_LIGHT
    }

    private var timeText: String = ""
    private var clockStyle: ClockStyle = ClockStyle.INLINE
    private var clockAlign: HomeAlign = HomeAlign.START

    init {
        val padH = (Tokens.CLOCK_PAD_H * density + 0.5f).toInt()
        val padV = (Tokens.CLOCK_PAD_V * density + 0.5f).toInt()
        setPadding(padH, padV, padH, padV)
    }

    fun setTime(text: String) {
        if (timeText == text) return
        timeText = text
        contentDescription = text
        requestLayout()
        invalidate()
    }

    fun setTextSizeDp(sizeDp: Float) {
        val targetPx = sizeDp * density
        if (paint.textSize == targetPx) return
        paint.textSize = targetPx
        requestLayout()
        invalidate()
    }

    fun setClockTypeface(tf: Typeface) {
        if (paint.typeface === tf) return
        paint.typeface = tf
        requestLayout()
        invalidate()
    }

    fun setClockStyle(style: ClockStyle, align: HomeAlign = HomeAlign.START) {
        if (clockStyle == style && clockAlign == align) return
        clockStyle = style
        clockAlign = align
        requestLayout()
        invalidate()
    }

    fun applyPalette(palette: WallpaperTheme.Palette) {
        paint.color = palette.primary
        paint.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, palette.shadowColor)
        invalidate()
    }

    fun applySolidColor(color: Int) {
        paint.color = color
        paint.clearShadowLayer()
        invalidate()
    }

    private fun stackedLines(): Pair<String, String> {
        val raw = timeText.ifEmpty { "00:00" }
        val parts = raw.split(":")
        val h = parts.getOrNull(0)?.trim().orEmpty().padStart(2, '0')
        val m = parts.getOrNull(1)?.trim().orEmpty().padStart(2, '0')
        return h to m
    }

    private fun measureGlyphLine(text: String, outBounds: Rect): Int {
        paint.getTextBounds(text, 0, text.length, outBounds)
        val advance = ceil(paint.measureText(text).toDouble()).toInt()
        val overhang = (-outBounds.left).coerceAtLeast(0)
        val rightEdge = outBounds.right.coerceAtLeast(advance)
        return maxOf(advance, rightEdge + overhang) + overhang
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (clockStyle == ClockStyle.STACKED) {
            val (h, m) = stackedLines()
            val w1 = measureGlyphLine(h, line1Bounds)
            val w2 = measureGlyphLine(m, line2Bounds)
            val h1 = line1Bounds.height().coerceAtLeast(1)
            val h2 = line2Bounds.height().coerceAtLeast(1)
            val gap = (maxOf(h1, h2) * 0.14f).toInt().coerceAtLeast((3f * density).toInt())
            val desiredW = maxOf(w1, w2) + paddingLeft + paddingRight
            val desiredH = h1 + gap + h2 + paddingTop + paddingBottom
            setMeasuredDimension(
                resolveSize(desiredW, widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec),
            )
            return
        }

        val sample = if (timeText.isNotEmpty()) timeText else "00:00"
        val textW = if (timeText.isEmpty()) 0 else measureGlyphLine(sample, line1Bounds)
        if (timeText.isEmpty()) paint.getTextBounds("00:00", 0, 5, line1Bounds)
        val desiredW = textW + paddingLeft + paddingRight
        val desiredH = line1Bounds.height().coerceAtLeast(1) + paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (timeText.isEmpty()) return

        if (clockStyle == ClockStyle.STACKED) {
            val (h, m) = stackedLines()
            val w1 = measureGlyphLine(h, line1Bounds)
            val w2 = measureGlyphLine(m, line2Bounds)
            val h1 = line1Bounds.height().coerceAtLeast(1)
            val h2 = line2Bounds.height().coerceAtLeast(1)
            val gap = (maxOf(h1, h2) * 0.14f).toInt().coerceAtLeast((3f * density).toInt())
            val contentW = (width - paddingLeft - paddingRight).coerceAtLeast(maxOf(w1, w2))

            val x1 = alignedX(contentW, w1, line1Bounds)
            val y1 = (paddingTop - line1Bounds.top).toFloat()
            canvas.drawText(h, x1, y1, paint)

            val x2 = alignedX(contentW, w2, line2Bounds)
            val y2 = (paddingTop + h1 + gap - line2Bounds.top).toFloat()
            canvas.drawText(m, x2, y2, paint)
            return
        }

        measureGlyphLine(timeText, line1Bounds)
        val x = paddingLeft.toFloat() + (-line1Bounds.left).coerceAtLeast(0)
        val y = (paddingTop - line1Bounds.top).toFloat()
        canvas.drawText(timeText, x, y, paint)
    }

    private fun alignedX(contentW: Int, lineW: Int, bounds: Rect): Float {
        val leftOverhang = (-bounds.left).coerceAtLeast(0).toFloat()
        val start = when (clockAlign) {
            HomeAlign.START -> paddingLeft.toFloat()
            HomeAlign.CENTER -> paddingLeft + (contentW - lineW) * 0.5f
            HomeAlign.END -> paddingLeft + (contentW - lineW).toFloat()
        }
        return start + leftOverhang
    }
}
