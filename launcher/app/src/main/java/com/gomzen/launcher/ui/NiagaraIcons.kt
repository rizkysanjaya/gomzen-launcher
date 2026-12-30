/*
 * Header Doc:
 * - Purpose: Vector Canvas icon drawables replacing all Unicode glyphs across launcher chrome.
 * - Used by: HomeAdapter, AppPopupView, WidgetMenuView, WidgetPickerSheetView, AppPickerSheetView, FolderPickerSheetView, SettingsSheetView, OnboardingSheetView, SearchOverlayView, WorkspaceOverviewView, and dialogs.
 * - Dependencies: android.graphics.*, android.graphics.drawable.Drawable.
 * - Public entries: NiagaraIcons.Kind, NiagaraIcons.create.
 * - Side effects: None (renders self-contained procedural vector paths on Canvas).
 */
package com.gomzen.launcher.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

object NiagaraIcons {

    enum class Kind {
        SEARCH,
        CLOSE,
        MENU_DOTS,
        CHEVRON_DOWN,
        CHEVRON_RIGHT,
        STAR_FILLED,
        STAR_OUTLINE,
        ARROW_UP,
        ARROW_DOWN,
        EDIT,
        EYE_OFF,
        EYE_ON,
        INFO,
        TRASH,
        RESIZE,
        MOVE,
        PLUS,
        MINUS,
        WIDGET,
        APPS,
        SETTINGS,
        HOME,
        RESET,
        LOCATION,
        REFRESH,
        CHECK,
        SPACE_LEFT,
        SPACE_RIGHT,
        LABEL,
        LOCK,
        SWIPE_DOWN,
        SWIPE_UP,
        MEDIA,
        WEATHER,
        CLOCK,
        WALLPAPER,
        FONT,
        CALENDAR,
        FOLDER,
        EXPORT,
        IMPORT,
        LAYOUT,
        SNAP_GRID,
        FREEFORM,
        GRID_SIZE,
    }

    fun create(kind: Kind, color: Int): Drawable = VectorDrawable(kind, color)

    private class VectorDrawable(
        private val kind: Kind,
        private val color: Int,
    ) : Drawable() {

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@VectorDrawable.color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@VectorDrawable.color
            style = Paint.Style.FILL
        }
        private val path = Path()
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val s = minOf(w, h)
            val save = canvas.save()
            canvas.translate(b.left + (w - s) / 2f, b.top + (h - s) / 2f)
            canvas.scale(s / 24f, s / 24f)

            strokePaint.strokeWidth = 1.9f
            path.reset()

            when (kind) {
                Kind.SEARCH -> {
                    canvas.drawCircle(10.5f, 10.5f, 5.8f, strokePaint)
                    canvas.drawLine(14.8f, 14.8f, 19.5f, 19.5f, strokePaint)
                }
                Kind.CLOSE -> {
                    canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, strokePaint)
                    canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, strokePaint)
                }
                Kind.MENU_DOTS -> {
                    canvas.drawCircle(12f, 5.5f, 1.55f, fillPaint)
                    canvas.drawCircle(12f, 12f, 1.55f, fillPaint)
                    canvas.drawCircle(12f, 18.5f, 1.55f, fillPaint)
                }
                Kind.CHEVRON_DOWN -> {
                    path.moveTo(6.5f, 9.5f)
                    path.lineTo(12f, 15f)
                    path.lineTo(17.5f, 9.5f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.CHEVRON_RIGHT -> {
                    path.moveTo(9.5f, 6.5f)
                    path.lineTo(15f, 12f)
                    path.lineTo(9.5f, 17.5f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.STAR_FILLED, Kind.STAR_OUTLINE -> {
                    buildStarPath(path, 12f, 12f, 8.2f, 3.6f)
                    canvas.drawPath(path, if (kind == Kind.STAR_FILLED) fillPaint else strokePaint)
                }
                Kind.ARROW_UP -> {
                    canvas.drawLine(12f, 18.5f, 12f, 5.5f, strokePaint)
                    path.moveTo(7.2f, 10.2f)
                    path.lineTo(12f, 5.5f)
                    path.lineTo(16.8f, 10.2f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.ARROW_DOWN -> {
                    canvas.drawLine(12f, 5.5f, 12f, 18.5f, strokePaint)
                    path.moveTo(7.2f, 13.8f)
                    path.lineTo(12f, 18.5f)
                    path.lineTo(16.8f, 13.8f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.EDIT -> {
                    path.moveTo(4.5f, 19.5f)
                    path.lineTo(5.6f, 14.8f)
                    path.lineTo(16.2f, 4.2f)
                    path.lineTo(19.8f, 7.8f)
                    path.lineTo(9.2f, 18.4f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(14f, 6.4f, 17.6f, 10f, strokePaint)
                }
                Kind.EYE_OFF, Kind.EYE_ON -> {
                    path.moveTo(3f, 12f)
                    path.quadTo(12f, 4.5f, 21f, 12f)
                    path.quadTo(12f, 19.5f, 3f, 12f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(12f, 12f, 2.6f, strokePaint)
                    if (kind == Kind.EYE_OFF) {
                        canvas.drawLine(4.5f, 4.5f, 19.5f, 19.5f, strokePaint)
                    }
                }
                Kind.INFO -> {
                    canvas.drawCircle(12f, 12f, 8.2f, strokePaint)
                    canvas.drawCircle(12f, 8.3f, 1.05f, fillPaint)
                    canvas.drawLine(12f, 11.2f, 12f, 16.2f, strokePaint)
                }
                Kind.TRASH -> {
                    canvas.drawLine(5.5f, 7f, 18.5f, 7f, strokePaint)
                    canvas.drawLine(9.5f, 4.8f, 14.5f, 4.8f, strokePaint)
                    path.moveTo(7.2f, 7f)
                    path.lineTo(8.1f, 18.8f)
                    path.lineTo(15.9f, 18.8f)
                    path.lineTo(16.8f, 7f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(10.3f, 10.2f, 10.6f, 15.8f, strokePaint)
                    canvas.drawLine(13.7f, 10.2f, 13.4f, 15.8f, strokePaint)
                }
                Kind.RESIZE -> {
                    canvas.drawLine(5.5f, 18.5f, 18.5f, 5.5f, strokePaint)
                    path.moveTo(13.5f, 5.5f)
                    path.lineTo(18.5f, 5.5f)
                    path.lineTo(18.5f, 10.5f)
                    path.moveTo(10.5f, 18.5f)
                    path.lineTo(5.5f, 18.5f)
                    path.lineTo(5.5f, 13.5f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.MOVE -> {
                    canvas.drawLine(12f, 4.5f, 12f, 19.5f, strokePaint)
                    canvas.drawLine(4.5f, 12f, 19.5f, 12f, strokePaint)
                    path.moveTo(9.5f, 7f); path.lineTo(12f, 4.5f); path.lineTo(14.5f, 7f)
                    path.moveTo(9.5f, 17f); path.lineTo(12f, 19.5f); path.lineTo(14.5f, 17f)
                    path.moveTo(7f, 9.5f); path.lineTo(4.5f, 12f); path.lineTo(7f, 14.5f)
                    path.moveTo(17f, 9.5f); path.lineTo(19.5f, 12f); path.lineTo(17f, 14.5f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.PLUS -> {
                    canvas.drawLine(12f, 5.5f, 12f, 18.5f, strokePaint)
                    canvas.drawLine(5.5f, 12f, 18.5f, 12f, strokePaint)
                }
                Kind.MINUS -> {
                    canvas.drawLine(5.5f, 12f, 18.5f, 12f, strokePaint)
                }
                Kind.WIDGET -> {
                    rect.set(4.5f, 4.5f, 10.5f, 10.5f)
                    canvas.drawRoundRect(rect, 1.8f, 1.8f, strokePaint)
                    rect.set(13.5f, 4.5f, 19.5f, 10.5f)
                    canvas.drawRoundRect(rect, 1.8f, 1.8f, strokePaint)
                    rect.set(4.5f, 13.5f, 10.5f, 19.5f)
                    canvas.drawRoundRect(rect, 1.8f, 1.8f, strokePaint)
                    canvas.drawLine(16.5f, 13.8f, 16.5f, 19.2f, strokePaint)
                    canvas.drawLine(13.8f, 16.5f, 19.2f, 16.5f, strokePaint)
                }
                Kind.APPS -> {
                    val coords = floatArrayOf(6.5f, 12f, 17.5f)
                    for (cy in coords) {
                        for (cx in coords) {
                            canvas.drawCircle(cx, cy, 1.45f, fillPaint)
                        }
                    }
                }
                Kind.SETTINGS -> {
                    canvas.drawCircle(12f, 12f, 3.2f, strokePaint)
                    canvas.drawCircle(12f, 12f, 7.6f, strokePaint)
                }
                Kind.HOME -> {
                    path.moveTo(4.5f, 11.2f)
                    path.lineTo(12f, 4.8f)
                    path.lineTo(19.5f, 11.2f)
                    path.lineTo(19.5f, 19f)
                    path.lineTo(14.5f, 19f)
                    path.lineTo(14.5f, 13.8f)
                    path.lineTo(9.5f, 13.8f)
                    path.lineTo(9.5f, 19f)
                    path.lineTo(4.5f, 19f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                }
                Kind.RESET -> {
                    // Counter-clockwise rotate-ccw arc; tip sits precisely at arc start (-148 deg)
                    rect.set(5.2f, 5.2f, 18.8f, 18.8f)
                    canvas.drawArc(rect, -148f, 308f, false, strokePaint)
                    path.moveTo(6.23f, 4.8f)
                    path.lineTo(6.23f, 8.39f)
                    path.lineTo(9.8f, 8.39f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.LOCATION -> {
                    path.moveTo(12f, 20f)
                    path.quadTo(17.5f, 13.8f, 17.5f, 9.8f)
                    path.cubicTo(17.5f, 6.4f, 15f, 4.2f, 12f, 4.2f)
                    path.cubicTo(9f, 4.2f, 6.5f, 6.4f, 6.5f, 9.8f)
                    path.quadTo(6.5f, 13.8f, 12f, 20f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(12f, 9.8f, 2.1f, strokePaint)
                }
                Kind.REFRESH -> {
                    rect.set(5.2f, 5.2f, 18.8f, 18.8f)
                    canvas.drawArc(rect, -65f, 290f, false, strokePaint)
                    path.moveTo(14.6f, 4.4f)
                    path.lineTo(18.6f, 6.6f)
                    path.lineTo(15.2f, 9.6f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.CHECK -> {
                    path.moveTo(5.5f, 12.5f)
                    path.lineTo(10f, 17f)
                    path.lineTo(18.8f, 7.5f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.SPACE_LEFT -> {
                    rect.set(4.5f, 5.5f, 19.5f, 18.5f)
                    canvas.drawRoundRect(rect, 2.5f, 2.5f, strokePaint)
                    canvas.drawLine(9.5f, 5.5f, 9.5f, 18.5f, strokePaint)
                }
                Kind.SPACE_RIGHT -> {
                    rect.set(4.5f, 5.5f, 19.5f, 18.5f)
                    canvas.drawRoundRect(rect, 2.5f, 2.5f, strokePaint)
                    canvas.drawLine(14.5f, 5.5f, 14.5f, 18.5f, strokePaint)
                }
                Kind.LABEL -> {
                    path.moveTo(4.8f, 11.8f)
                    path.lineTo(12.2f, 4.5f)
                    path.lineTo(19f, 4.5f)
                    path.lineTo(19f, 11.3f)
                    path.lineTo(11.6f, 18.7f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(15.6f, 7.9f, 1.1f, fillPaint)
                }
                Kind.LOCK -> {
                    rect.set(6f, 10.5f, 18f, 19.2f)
                    canvas.drawRoundRect(rect, 2.2f, 2.2f, strokePaint)
                    rect.set(8.5f, 5.2f, 15.5f, 13.5f)
                    canvas.drawArc(rect, 180f, 180f, false, strokePaint)
                }
                Kind.SWIPE_DOWN -> {
                    canvas.drawLine(12f, 5f, 12f, 15.5f, strokePaint)
                    path.moveTo(7.5f, 11.5f); path.lineTo(12f, 16f); path.lineTo(16.5f, 11.5f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(6.5f, 19.2f, 17.5f, 19.2f, strokePaint)
                }
                Kind.SWIPE_UP -> {
                    canvas.drawLine(12f, 19f, 12f, 8.5f, strokePaint)
                    path.moveTo(7.5f, 12.5f); path.lineTo(12f, 8f); path.lineTo(16.5f, 12.5f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(6.5f, 4.8f, 17.5f, 4.8f, strokePaint)
                }
                Kind.MEDIA -> {
                    path.moveTo(9f, 16.5f)
                    path.lineTo(9f, 6.2f)
                    path.lineTo(18f, 4.8f)
                    path.lineTo(18f, 14.8f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(7.2f, 17.2f, 2.2f, strokePaint)
                    canvas.drawCircle(16.2f, 15.6f, 2.2f, strokePaint)
                }
                Kind.WEATHER -> {
                    canvas.drawCircle(10f, 9.5f, 3.2f, strokePaint)
                    path.moveTo(7f, 17.5f)
                    path.lineTo(17.2f, 17.5f)
                    path.cubicTo(19.5f, 17.5f, 20f, 14f, 17.5f, 13.4f)
                    path.cubicTo(17f, 10.5f, 13f, 10.2f, 12f, 12.8f)
                    path.cubicTo(9.5f, 12.6f, 8.2f, 15.8f, 7f, 17.5f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.CLOCK -> {
                    canvas.drawCircle(12f, 12f, 8f, strokePaint)
                    canvas.drawLine(12f, 7.8f, 12f, 12.2f, strokePaint)
                    canvas.drawLine(12f, 12.2f, 15.5f, 14f, strokePaint)
                }
                Kind.WALLPAPER -> {
                    rect.set(4.5f, 5.5f, 19.5f, 18.5f)
                    canvas.drawRoundRect(rect, 2.5f, 2.5f, strokePaint)
                    canvas.drawCircle(9.2f, 9.8f, 1.4f, strokePaint)
                    path.moveTo(5.5f, 16.8f)
                    path.lineTo(10.5f, 12.2f)
                    path.lineTo(13.6f, 15.2f)
                    path.lineTo(16f, 12.8f)
                    path.lineTo(18.8f, 16.8f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.FONT -> {
                    // Clean geometric "Aa" typography glyph
                    path.moveTo(4.2f, 18.2f)
                    path.lineTo(8.4f, 6.2f)
                    path.lineTo(12.6f, 18.2f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(5.8f, 14.2f, 11.0f, 14.2f, strokePaint)
                    canvas.drawCircle(17.0f, 14.8f, 2.8f, strokePaint)
                    canvas.drawLine(19.8f, 11.6f, 19.8f, 18.2f, strokePaint)
                }
                Kind.CALENDAR -> {
                    rect.set(4.5f, 5.8f, 19.5f, 19.5f)
                    canvas.drawRoundRect(rect, 2.4f, 2.4f, strokePaint)
                    canvas.drawLine(8.5f, 3.8f, 8.5f, 7.2f, strokePaint)
                    canvas.drawLine(15.5f, 3.8f, 15.5f, 7.2f, strokePaint)
                    canvas.drawLine(4.5f, 10.2f, 19.5f, 10.2f, strokePaint)
                    canvas.drawCircle(9.0f, 14.4f, 1.15f, fillPaint)
                }
                Kind.FOLDER -> {
                    path.moveTo(4.5f, 7.8f)
                    path.quadTo(4.5f, 5.8f, 6.5f, 5.8f)
                    path.lineTo(10.0f, 5.8f)
                    path.lineTo(11.8f, 8.0f)
                    path.lineTo(17.5f, 8.0f)
                    path.quadTo(19.5f, 8.0f, 19.5f, 10.0f)
                    path.lineTo(19.5f, 16.8f)
                    path.quadTo(19.5f, 18.8f, 17.5f, 18.8f)
                    path.lineTo(6.5f, 18.8f)
                    path.quadTo(4.5f, 18.8f, 4.5f, 16.8f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                }
                Kind.EXPORT -> {
                    // Tray
                    path.moveTo(4.8f, 14.5f)
                    path.lineTo(4.8f, 17.5f)
                    path.quadTo(4.8f, 19.2f, 6.5f, 19.2f)
                    path.lineTo(17.5f, 19.2f)
                    path.quadTo(19.2f, 19.2f, 19.2f, 17.5f)
                    path.lineTo(19.2f, 14.5f)
                    canvas.drawPath(path, strokePaint)
                    // Upward arrow
                    canvas.drawLine(12f, 14.5f, 12f, 4.8f, strokePaint)
                    path.reset()
                    path.moveTo(7.8f, 9.0f)
                    path.lineTo(12f, 4.8f)
                    path.lineTo(16.2f, 9.0f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.IMPORT -> {
                    // Tray
                    path.moveTo(4.8f, 14.5f)
                    path.lineTo(4.8f, 17.5f)
                    path.quadTo(4.8f, 19.2f, 6.5f, 19.2f)
                    path.lineTo(17.5f, 19.2f)
                    path.quadTo(19.2f, 19.2f, 19.2f, 17.5f)
                    path.lineTo(19.2f, 14.5f)
                    canvas.drawPath(path, strokePaint)
                    // Downward arrow
                    canvas.drawLine(12f, 4.8f, 12f, 14.5f, strokePaint)
                    path.reset()
                    path.moveTo(7.8f, 10.3f)
                    path.lineTo(12f, 14.5f)
                    path.lineTo(16.2f, 10.3f)
                    canvas.drawPath(path, strokePaint)
                }
                Kind.LAYOUT -> {
                    canvas.drawLine(5.28f, 6.72f, 18.72f, 6.72f, strokePaint)
                    canvas.drawLine(5.28f, 12f, 18.72f, 12f, strokePaint)
                    canvas.drawLine(5.28f, 17.28f, 18.72f, 17.28f, strokePaint)
                    canvas.drawCircle(8.64f, 6.72f, 1.68f, fillPaint)
                    canvas.drawCircle(15.36f, 12f, 1.68f, fillPaint)
                    canvas.drawCircle(10.08f, 17.28f, 1.68f, fillPaint)
                }
                Kind.SNAP_GRID -> {
                    rect.set(4.32f, 4.32f, 19.68f, 19.68f)
                    canvas.drawRoundRect(rect, 1.92f, 1.92f, strokePaint)
                    canvas.drawLine(12f, 4.32f, 12f, 19.68f, strokePaint)
                    canvas.drawLine(4.32f, 12f, 19.68f, 12f, strokePaint)
                }
                Kind.FREEFORM -> {
                    rect.set(4.32f, 4.8f, 14.4f, 14.4f)
                    canvas.drawRoundRect(rect, 1.92f, 1.92f, strokePaint)
                    rect.set(10.56f, 10.56f, 19.68f, 19.68f)
                    canvas.drawRoundRect(rect, 1.92f, 1.92f, strokePaint)
                }
                Kind.GRID_SIZE -> {
                    rect.set(4.8f, 4.8f, 19.2f, 19.2f)
                    canvas.drawRoundRect(rect, 1.44f, 1.44f, strokePaint)
                    canvas.drawLine(9.6f, 4.8f, 9.6f, 19.2f, strokePaint)
                    canvas.drawLine(14.4f, 4.8f, 14.4f, 19.2f, strokePaint)
                    canvas.drawLine(4.8f, 12f, 19.2f, 12f, strokePaint)
                }
            }

            canvas.restoreToCount(save)
        }

        private fun buildStarPath(out: Path, cx: Float, cy: Float, outerR: Float, innerR: Float) {
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) outerR else innerR
                val angle = Math.toRadians((i * 36.0) - 90.0)
                val x = (cx + r * kotlin.math.cos(angle)).toFloat()
                val y = (cy + r * kotlin.math.sin(angle)).toFloat()
                if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
            }
            out.close()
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
