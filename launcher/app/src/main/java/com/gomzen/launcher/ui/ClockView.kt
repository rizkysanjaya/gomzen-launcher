/*
 * Header Doc:
 * - Purpose: Custom Paint-drawn clock supporting Inline and Stacked styles, custom project fonts (defaulting to archia-regular), dynamic text sizing, and cached glyph metrics for zero-allocation draws.
 * - Used by: HomeAdapter, StyleFontSheetView.
 * - Dependencies: Tokens, WallpaperTheme, LauncherFonts, ClockStyle, HomeAlign.
 * - Public entries: ClockView (setTime, setTextSizeDp, setClockTypeface, setClockStyle, applyPalette, applySolidColor).
 * - Side effects: Caches parsed stacked lines and text bounds when text/style/size/typeface change; triggers requestLayout()/invalidate() on state changes.
 */
package com.gomzen.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import com.gomzen.launcher.model.ClockStyle
import com.gomzen.launcher.model.HomeAlign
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

    private var metricsDirty = true
    private var cachedHourLine: String = "00"
    private var cachedMinuteLine: String = "00"
    private var cachedW1: Int = 0
    private var cachedW2: Int = 0
    private var cachedH1: Int = 1
    private var cachedH2: Int = 1
    private var cachedGap: Int = 0

    init {
        val padH = (Tokens.CLOCK_PAD_H * density + 0.5f).toInt()
        val padV = (Tokens.CLOCK_PAD_V * density + 0.5f).toInt()
        setPadding(padH, padV, padH, padV)
    }

    fun setTime(text: String) {
        if (timeText == text) return
        timeText = text
        contentDescription = text
        metricsDirty = true
        requestLayout()
        invalidate()
    }

    fun setTextSizeDp(sizeDp: Float) {
        val targetPx = sizeDp * density
        if (paint.textSize == targetPx) return
        paint.textSize = targetPx
        metricsDirty = true
        requestLayout()
        invalidate()
    }

    fun setClockTypeface(tf: Typeface) {
        if (paint.typeface === tf) return
        paint.typeface = tf
        metricsDirty = true
        requestLayout()
        invalidate()
    }

    fun setClockStyle(style: ClockStyle, align: HomeAlign = HomeAlign.START) {
        if (clockStyle == style && clockAlign == align) return
        val styleChanged = clockStyle != style
        clockStyle = style
        clockAlign = align
        if (styleChanged) {
            metricsDirty = true
        }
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

    private fun ensureMetrics() {
        if (!metricsDirty) return
        metricsDirty = false
        if (clockStyle == ClockStyle.STACKED) {
            val raw = timeText.ifEmpty { "00:00" }
            val colon = raw.indexOf(':')
            val hRaw = if (colon >= 0) raw.substring(0, colon).trim() else raw.trim()
            val mRaw = if (colon >= 0) raw.substring(colon + 1).trim() else ""
            cachedHourLine = hRaw.padStart(2, '0')
            cachedMinuteLine = mRaw.padStart(2, '0')
            cachedW1 = measureGlyphLine(cachedHourLine, line1Bounds)
            cachedW2 = measureGlyphLine(cachedMinuteLine, line2Bounds)
            cachedH1 = line1Bounds.height().coerceAtLeast(1)
            cachedH2 = line2Bounds.height().coerceAtLeast(1)
            cachedGap = (maxOf(cachedH1, cachedH2) * 0.14f).toInt().coerceAtLeast((3f * density).toInt())
        } else {
            if (timeText.isNotEmpty()) {
                cachedW1 = measureGlyphLine(timeText, line1Bounds)
            } else {
                paint.getTextBounds("00:00", 0, 5, line1Bounds)
                cachedW1 = 0
            }
            cachedH1 = line1Bounds.height().coerceAtLeast(1)
        }
    }

    private fun measureGlyphLine(text: String, outBounds: Rect): Int {
        paint.getTextBounds(text, 0, text.length, outBounds)
        val advance = ceil(paint.measureText(text).toDouble()).toInt()
        val overhang = (-outBounds.left).coerceAtLeast(0)
        val rightEdge = outBounds.right.coerceAtLeast(advance)
        return maxOf(advance, rightEdge + overhang) + overhang
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        ensureMetrics()
        if (clockStyle == ClockStyle.STACKED) {
            val desiredW = maxOf(cachedW1, cachedW2) + paddingLeft + paddingRight
            val desiredH = cachedH1 + cachedGap + cachedH2 + paddingTop + paddingBottom
            setMeasuredDimension(
                resolveSize(desiredW, widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec),
            )
            return
        }

        val desiredW = cachedW1 + paddingLeft + paddingRight
        val desiredH = cachedH1 + paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (timeText.isEmpty()) return
        ensureMetrics()

        if (clockStyle == ClockStyle.STACKED) {
            val contentW = (width - paddingLeft - paddingRight).coerceAtLeast(maxOf(cachedW1, cachedW2))

            val x1 = alignedX(contentW, cachedW1, line1Bounds)
            val y1 = (paddingTop - line1Bounds.top).toFloat()
            canvas.drawText(cachedHourLine, x1, y1, paint)

            val x2 = alignedX(contentW, cachedW2, line2Bounds)
            val y2 = (paddingTop + cachedH1 + cachedGap - line2Bounds.top).toFloat()
            canvas.drawText(cachedMinuteLine, x2, y2, paint)
            return
        }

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
