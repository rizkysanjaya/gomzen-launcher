/*
 * Header Doc:
 * - Purpose: Custom Paint-drawn clock matching Niagara BasicClockView cap-to-baseline height with dynamic text sizing.
 * - Used by: HomeAdapter.
 * - Dependencies: Tokens, WallpaperTheme.
 * - Public entries: ClockView (setTime, setTextSizeDp, applyPalette).
 * - Side effects: Triggers requestLayout()/invalidate() when time string, size, or palette changes.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import kotlin.math.ceil

/**
 * Custom clock view matching Niagara's `BasicClockView` bounds (`res/Br.xml`):
 * 48dp medium text with `smallMargin` (6dp) padding on all sides and tight
 * cap-to-baseline vertical bounds (~125px at 420dpi instead of a 148px TextView).
 */
class ClockView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val heightBounds = Rect()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Tokens.CLOCK_TEXT_DP * density
        typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
        color = Tokens.TEXT_LIGHT
    }

    private var timeText: String = ""

    init {
        val padH = (Tokens.CLOCK_PAD_H * density + 0.5f).toInt()
        val padV = (Tokens.CLOCK_PAD_V * density + 0.5f).toInt()
        setPadding(padH, padV, padH, padV)
        paint.getTextBounds("00:00", 0, 5, heightBounds)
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
        paint.getTextBounds("00:00", 0, 5, heightBounds)
        requestLayout()
        invalidate()
    }

    fun applyPalette(palette: WallpaperTheme.Palette) {
        paint.color = palette.primary
        paint.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, palette.shadowColor)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.getTextBounds("00:00", 0, 5, heightBounds)
        val textWidth = if (timeText.isEmpty()) 0 else ceil(paint.measureText(timeText).toDouble()).toInt()
        val desiredWidth = textWidth + paddingLeft + paddingRight
        val desiredHeight = heightBounds.height() + paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (timeText.isEmpty()) return
        val x = paddingLeft.toFloat()
        val y = (paddingTop - heightBounds.top).toFloat()
        canvas.drawText(timeText, x, y, paint)
    }
}
