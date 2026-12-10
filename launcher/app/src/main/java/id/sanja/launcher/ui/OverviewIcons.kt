/*
 * Header Doc:
 * - Purpose: Vector Canvas-drawn Drawable factory for One UI Overview chrome and bottom dock icons.
 * - Used by: WorkspaceOverviewView.
 * - Dependencies: android.graphics.Canvas, Paint, Path, Drawable, PixelFormat.
 * - Public entries: OverviewIcons.Kind, OverviewIcons.create.
 * - Side effects: None (pure vector drawing).
 */
package id.sanja.launcher.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

object OverviewIcons {

    enum class Kind {
        HOME,
        TRASH,
        PLUS,
        APPS,
        WIDGETS,
        LAYOUT,
        SNAP_GRID,
        FREEFORM,
        GRID_SIZE,
        WALLPAPER,
        SETTINGS,
    }

    fun create(kind: Kind, color: Int): Drawable = IconDrawable(kind, color)

    private class IconDrawable(
        private val kind: Kind,
        color: Int,
    ) : Drawable() {

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }

        private val path = Path()
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h)
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val sw = (s * 0.085f).coerceAtLeast(1.8f)
            strokePaint.strokeWidth = sw

            fun u(frac: Float): Float = frac * s
            val ox = cx - s / 2f
            val oy = cy - s / 2f

            when (kind) {
                Kind.HOME -> {
                    path.reset()
                    path.moveTo(ox + u(0.16f), oy + u(0.48f))
                    path.lineTo(ox + u(0.50f), oy + u(0.16f))
                    path.lineTo(ox + u(0.84f), oy + u(0.48f))
                    canvas.drawPath(path, strokePaint)

                    path.reset()
                    path.moveTo(ox + u(0.24f), oy + u(0.44f))
                    path.lineTo(ox + u(0.24f), oy + u(0.82f))
                    path.lineTo(ox + u(0.76f), oy + u(0.82f))
                    path.lineTo(ox + u(0.76f), oy + u(0.44f))
                    canvas.drawPath(path, strokePaint)
                }

                Kind.TRASH -> {
                    canvas.drawLine(ox + u(0.22f), oy + u(0.28f), ox + u(0.78f), oy + u(0.28f), strokePaint)
                    canvas.drawLine(ox + u(0.38f), oy + u(0.18f), ox + u(0.62f), oy + u(0.18f), strokePaint)
                    path.reset()
                    path.moveTo(ox + u(0.28f), oy + u(0.28f))
                    path.lineTo(ox + u(0.32f), oy + u(0.82f))
                    path.lineTo(ox + u(0.68f), oy + u(0.82f))
                    path.lineTo(ox + u(0.72f), oy + u(0.28f))
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(ox + u(0.43f), oy + u(0.42f), ox + u(0.43f), oy + u(0.68f), strokePaint)
                    canvas.drawLine(ox + u(0.57f), oy + u(0.42f), ox + u(0.57f), oy + u(0.68f), strokePaint)
                }

                Kind.PLUS -> {
                    canvas.drawLine(cx - u(0.26f), cy, cx + u(0.26f), cy, strokePaint)
                    canvas.drawLine(cx, cy - u(0.26f), cx, cy + u(0.26f), strokePaint)
                }

                Kind.APPS -> {
                    val r = u(0.08f)
                    val positions = floatArrayOf(0.26f, 0.50f, 0.74f)
                    for (py in positions) {
                        for (px in positions) {
                            canvas.drawCircle(ox + u(px), oy + u(py), r, fillPaint)
                        }
                    }
                }

                Kind.WIDGETS -> {
                    val rr = u(0.06f)
                    rect.set(ox + u(0.18f), oy + u(0.18f), ox + u(0.46f), oy + u(0.46f))
                    canvas.drawRoundRect(rect, rr, rr, strokePaint)
                    rect.set(ox + u(0.54f), oy + u(0.18f), ox + u(0.82f), oy + u(0.46f))
                    canvas.drawRoundRect(rect, rr, rr, strokePaint)
                    rect.set(ox + u(0.18f), oy + u(0.54f), ox + u(0.82f), oy + u(0.82f))
                    canvas.drawRoundRect(rect, rr, rr, strokePaint)
                }

                Kind.LAYOUT -> {
                    canvas.drawLine(ox + u(0.22f), oy + u(0.28f), ox + u(0.78f), oy + u(0.28f), strokePaint)
                    canvas.drawLine(ox + u(0.22f), oy + u(0.50f), ox + u(0.78f), oy + u(0.50f), strokePaint)
                    canvas.drawLine(ox + u(0.22f), oy + u(0.72f), ox + u(0.78f), oy + u(0.72f), strokePaint)
                    canvas.drawCircle(ox + u(0.36f), oy + u(0.28f), u(0.07f), fillPaint)
                    canvas.drawCircle(ox + u(0.64f), oy + u(0.50f), u(0.07f), fillPaint)
                    canvas.drawCircle(ox + u(0.42f), oy + u(0.72f), u(0.07f), fillPaint)
                }

                Kind.SNAP_GRID -> {
                    val rr = u(0.08f)
                    rect.set(ox + u(0.18f), oy + u(0.18f), ox + u(0.82f), oy + u(0.82f))
                    canvas.drawRoundRect(rect, rr, rr, strokePaint)
                    canvas.drawLine(ox + u(0.50f), oy + u(0.18f), ox + u(0.50f), oy + u(0.82f), strokePaint)
                    canvas.drawLine(ox + u(0.18f), oy + u(0.50f), ox + u(0.82f), oy + u(0.50f), strokePaint)
                }

                Kind.FREEFORM -> {
                    val rr = u(0.08f)
                    rect.set(ox + u(0.18f), oy + u(0.20f), ox + u(0.60f), oy + u(0.60f))
                    canvas.drawRoundRect(rect, rr, rr, strokePaint)
                    rect.set(ox + u(0.44f), oy + u(0.44f), ox + u(0.82f), oy + u(0.82f))
                    canvas.drawRoundRect(rect, rr, rr, strokePaint)
                }

                Kind.GRID_SIZE -> {
                    rect.set(ox + u(0.20f), oy + u(0.20f), ox + u(0.80f), oy + u(0.80f))
                    canvas.drawRoundRect(rect, u(0.06f), u(0.06f), strokePaint)
                    canvas.drawLine(ox + u(0.40f), oy + u(0.20f), ox + u(0.40f), oy + u(0.80f), strokePaint)
                    canvas.drawLine(ox + u(0.60f), oy + u(0.20f), ox + u(0.60f), oy + u(0.80f), strokePaint)
                    canvas.drawLine(ox + u(0.20f), oy + u(0.50f), ox + u(0.80f), oy + u(0.50f), strokePaint)
                }

                Kind.WALLPAPER -> {
                    rect.set(ox + u(0.16f), oy + u(0.20f), ox + u(0.84f), oy + u(0.80f))
                    canvas.drawRoundRect(rect, u(0.10f), u(0.10f), strokePaint)
                    canvas.drawCircle(ox + u(0.36f), oy + u(0.38f), u(0.06f), strokePaint)
                    path.reset()
                    path.moveTo(ox + u(0.21f), oy + u(0.73f))
                    path.lineTo(ox + u(0.42f), oy + u(0.51f))
                    path.lineTo(ox + u(0.56f), oy + u(0.65f))
                    path.lineTo(ox + u(0.67f), oy + u(0.53f))
                    path.lineTo(ox + u(0.80f), oy + u(0.73f))
                    canvas.drawPath(path, strokePaint)
                }

                Kind.SETTINGS -> {
                    canvas.drawCircle(cx, cy, u(0.16f), strokePaint)
                    for (i in 0 until 8) {
                        val angle = i * (Math.PI / 4.0)
                        val r1 = u(0.25f)
                        val r2 = u(0.34f)
                        canvas.drawLine(
                            cx + (kotlin.math.cos(angle) * r1).toFloat(),
                            cy + (kotlin.math.sin(angle) * r1).toFloat(),
                            cx + (kotlin.math.cos(angle) * r2).toFloat(),
                            cy + (kotlin.math.sin(angle) * r2).toFloat(),
                            strokePaint,
                        )
                    }
                }
            }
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
    }
}
