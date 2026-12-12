/*
 * Header Doc:
 * - Purpose: Minimalist vector-style Canvas drawable rendering crisp weather glyphs for WMO weather codes with zero per-frame allocations.
 * - Used by: HomeAdapter (beside date), StyleFontSheetView, WeatherDialog.
 * - Dependencies: android.graphics (Canvas, Paint, Path, RectF, Drawable).
 * - Public entries: WeatherIconDrawable (update).
 * - Side effects: Invalidates drawable on update, setAlpha, and setColorFilter; pure Canvas drawing with pre-allocated trig/point tables.
 */
package com.gomzen.launcher.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class WeatherIconDrawable : Drawable() {

    private var weatherCode: Int = 0
    private var isDay: Boolean = true

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Tokens.TEXT_LIGHT
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Tokens.TEXT_LIGHT
    }

    private val cloudPath = Path()
    private val boltPath = Path()
    private val moonPath = Path()
    private val ovalRect = RectF()

    fun update(
        weatherCode: Int,
        isDay: Boolean,
        color: Int,
        shadowColor: Int = Color.TRANSPARENT,
        shadowRadius: Float = 0f,
        shadowDy: Float = 0f,
    ) {
        this.weatherCode = weatherCode
        this.isDay = isDay
        strokePaint.color = color
        fillPaint.color = color
        if (shadowRadius > 0f && shadowColor != Color.TRANSPARENT) {
            strokePaint.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
            fillPaint.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
        } else {
            strokePaint.clearShadowLayer()
            fillPaint.clearShadowLayer()
        }
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val size = minOf(b.width(), b.height()).toFloat()
        val unit = size / 24f
        strokePaint.strokeWidth = (1.85f * unit).coerceAtLeast(1.5f)

        canvas.save()
        canvas.translate(b.left + (b.width() - size) * 0.5f, b.top + (b.height() - size) * 0.5f)

        when {
            weatherCode == 0 && isDay -> drawSun(canvas, unit, 12f, 12f, 4.4f, 7.6f, 9.4f)
            weatherCode == 0 && !isDay -> drawCrescentMoon(canvas, unit, 12f, 12f, 6.2f)
            weatherCode == 1 || weatherCode == 2 -> {
                if (isDay) {
                    drawSun(canvas, unit, 8.2f, 8.6f, 2.6f, 4.7f, 6.0f)
                } else {
                    drawCrescentMoon(canvas, unit, 7.8f, 8.2f, 3.8f)
                }
                drawCloud(canvas, unit, shiftY = 1.6f, scale = 0.88f, shiftX = 2.0f)
            }
            weatherCode == 45 || weatherCode == 48 -> {
                drawCloud(canvas, unit, shiftY = -1.6f, scale = 0.88f, shiftX = 1.4f)
                canvas.drawLine(5.5f * unit, 17.5f * unit, 18.5f * unit, 17.5f * unit, strokePaint)
                canvas.drawLine(7.5f * unit, 20.5f * unit, 16.5f * unit, 20.5f * unit, strokePaint)
            }
            weatherCode in 51..67 || weatherCode in 80..82 -> {
                drawCloud(canvas, unit, shiftY = -2.0f, scale = 0.88f, shiftX = 1.4f)
                for (i in RAIN_XS.indices) {
                    val rx = RAIN_XS[i]
                    canvas.drawLine(rx * unit, 16.5f * unit, (rx - 1.3f) * unit, 20.2f * unit, strokePaint)
                }
            }
            weatherCode in 71..77 || weatherCode == 85 || weatherCode == 86 -> {
                drawCloud(canvas, unit, shiftY = -2.0f, scale = 0.88f, shiftX = 1.4f)
                val r = 1.25f * unit
                canvas.drawCircle(8.4f * unit, 17.8f * unit, r, fillPaint)
                canvas.drawCircle(12.2f * unit, 19.6f * unit, r, fillPaint)
                canvas.drawCircle(16.0f * unit, 17.8f * unit, r, fillPaint)
            }
            weatherCode in 95..99 -> {
                drawCloud(canvas, unit, shiftY = -2.2f, scale = 0.88f, shiftX = 1.4f)
                boltPath.reset()
                boltPath.moveTo(13.0f * unit, 14.8f * unit)
                boltPath.lineTo(10.0f * unit, 18.5f * unit)
                boltPath.lineTo(12.4f * unit, 18.5f * unit)
                boltPath.lineTo(10.8f * unit, 22.0f * unit)
                boltPath.lineTo(15.2f * unit, 17.5f * unit)
                boltPath.lineTo(12.6f * unit, 17.5f * unit)
                boltPath.close()
                canvas.drawPath(boltPath, fillPaint)
            }
            else -> drawCloud(canvas, unit, shiftY = 0.5f, scale = 1.0f, shiftX = 0f)
        }

        canvas.restore()
    }

    private fun drawSun(
        canvas: Canvas,
        u: Float,
        cx: Float,
        cy: Float,
        radius: Float,
        rayInner: Float,
        rayOuter: Float,
    ) {
        canvas.drawCircle(cx * u, cy * u, radius * u, strokePaint)
        for (i in 0 until 8) {
            val c = SUN_COS[i]
            val s = SUN_SIN[i]
            val sx = (cx + c * rayInner) * u
            val sy = (cy + s * rayInner) * u
            val ex = (cx + c * rayOuter) * u
            val ey = (cy + s * rayOuter) * u
            canvas.drawLine(sx, sy, ex, ey, strokePaint)
        }
    }

    private fun drawCrescentMoon(canvas: Canvas, u: Float, cx: Float, cy: Float, r: Float) {
        moonPath.reset()
        ovalRect.set((cx - r) * u, (cy - r) * u, (cx + r) * u, (cy + r) * u)
        moonPath.addArc(ovalRect, 50f, 235f)
        val innerR = r * 0.85f
        ovalRect.set(
            (cx + r * 0.35f - innerR) * u,
            (cy - r * 0.25f - innerR) * u,
            (cx + r * 0.35f + innerR) * u,
            (cy - r * 0.25f + innerR) * u,
        )
        moonPath.arcTo(ovalRect, 290f, -190f, false)
        moonPath.close()
        canvas.drawPath(moonPath, strokePaint)
    }

    private fun drawCloud(canvas: Canvas, u: Float, shiftY: Float, scale: Float, shiftX: Float) {
        val su = scale * u
        val ox = shiftX * u
        val oy = shiftY * u

        cloudPath.reset()
        cloudPath.moveTo(7.2f * su + ox, 16.5f * su + oy)
        cloudPath.lineTo(17.0f * su + ox, 16.5f * su + oy)
        cloudPath.cubicTo(
            19.6f * su + ox, 16.5f * su + oy,
            21.0f * su + ox, 14.7f * su + oy,
            21.0f * su + ox, 12.6f * su + oy,
        )
        cloudPath.cubicTo(
            21.0f * su + ox, 10.6f * su + oy,
            19.4f * su + ox, 9.1f * su + oy,
            17.3f * su + ox, 9.0f * su + oy,
        )
        cloudPath.cubicTo(
            16.6f * su + ox, 6.2f * su + oy,
            14.2f * su + ox, 4.6f * su + oy,
            11.6f * su + ox, 4.8f * su + oy,
        )
        cloudPath.cubicTo(
            8.7f * su + ox, 5.0f * su + oy,
            6.6f * su + ox, 7.2f * su + oy,
            6.5f * su + ox, 9.8f * su + oy,
        )
        cloudPath.cubicTo(
            4.5f * su + ox, 10.2f * su + oy,
            3.2f * su + ox, 11.8f * su + oy,
            3.2f * su + ox, 13.5f * su + oy,
        )
        cloudPath.cubicTo(
            3.2f * su + ox, 15.3f * su + oy,
            4.8f * su + ox, 16.5f * su + oy,
            7.2f * su + ox, 16.5f * su + oy,
        )
        cloudPath.close()
        canvas.drawPath(cloudPath, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        val RAIN_XS = floatArrayOf(8.5f, 12.2f, 15.9f)
        val SUN_COS = FloatArray(8) { i -> cos(i * PI / 4.0).toFloat() }
        val SUN_SIN = FloatArray(8) { i -> sin(i * PI / 4.0).toFloat() }
    }
}
