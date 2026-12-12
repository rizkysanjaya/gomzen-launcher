/*
 * Header Doc:
 * - Purpose: Floating pull-to-confirm circular badge with progress ring for Status Bar pull gesture, styled using system Light/Dark UiTheme tokens.
 * - Used by: HomeActivity (driven by HomeGestureController pull callbacks).
 * - Dependencies: WallpaperTheme, UiTheme, Tokens, ValueAnimator, Canvas.
 * - Public entries: PullConfirmIndicatorView (PullAction, updateInsets, applyPalette, updatePull, finishPull, hideImmediately).
 * - Side effects: Animates badge scale, retraction progress, and alpha with cancel-safe dismissal and detach animator cleanup.
 */
package com.gomzen.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator

class PullConfirmIndicatorView(context: Context) : View(context) {

    enum class PullAction {
        STATUS_BAR,
    }

    private val density = resources.displayMetrics.density
    private var topInset = 0
    private var bottomInset = 0
    private var ui: UiTheme.Palette = UiTheme.DARK

    private var activeAction = PullAction.STATUS_BAR
    private var pullProgress = 0f
    private var isArmed = false
    private var popScale = 1f
    private var fadeAlpha = 1f

    private var popAnimator: ValueAnimator? = null
    private var dismissAnimator: ValueAnimator? = null
    private val decelerateInterpolator = DecelerateInterpolator()

    private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x18000000
    }
    private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x22000000
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }
    private val ringProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.6f * density
        color = Tokens.ACCENT_BLUE
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val arcRect = RectF()
    private val chevronPath = Path()

    init {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        if (visibility == View.VISIBLE) invalidate()
    }

    fun applyPalette(palette: WallpaperTheme.Palette) {
        ui = palette.ui
        if (visibility == View.VISIBLE) invalidate()
    }

    fun updatePull(action: PullAction, progress: Float, armed: Boolean) {
        dismissAnimator?.cancel()
        dismissAnimator = null

        val wasArmed = isArmed
        activeAction = action
        pullProgress = progress
        isArmed = armed
        fadeAlpha = 1f

        if (visibility != View.VISIBLE) {
            visibility = View.VISIBLE
            popScale = 1f
        }

        if (!wasArmed && armed) {
            animatePop(floatArrayOf(popScale, 1.15f, 1.04f), 180L)
        } else if (wasArmed && !armed) {
            animatePop(floatArrayOf(popScale, 1f), 120L)
        }

        invalidate()
    }

    fun finishPull(confirmed: Boolean) {
        if (visibility != View.VISIBLE) return
        popAnimator?.cancel()
        popAnimator = null
        dismissAnimator?.cancel()

        val startProgress = pullProgress
        val startPop = popScale
        val startAlpha = fadeAlpha

        dismissAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (confirmed) 140L else 180L
            interpolator = decelerateInterpolator
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                if (confirmed) {
                    popScale = startPop + (1.24f - startPop) * t
                } else {
                    pullProgress = startProgress * (1f - t)
                    popScale = startPop + (1f - startPop) * t
                }
                fadeAlpha = startAlpha * (1f - t)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                    if (dismissAnimator === animation) {
                        dismissAnimator = null
                    }
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (dismissAnimator === animation) {
                        dismissAnimator = null
                    }
                    if (!cancelled) {
                        resetAndHide()
                    }
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        popAnimator?.cancel()
        popAnimator = null
        dismissAnimator?.cancel()
        dismissAnimator = null
        super.onDetachedFromWindow()
    }

    fun hideImmediately() {
        popAnimator?.cancel()
        popAnimator = null
        dismissAnimator?.cancel()
        dismissAnimator = null
        resetAndHide()
    }

    private fun resetAndHide() {
        pullProgress = 0f
        isArmed = false
        popScale = 1f
        fadeAlpha = 1f
        visibility = View.GONE
    }

    private fun animatePop(values: FloatArray, durationMs: Long) {
        popAnimator?.cancel()
        popAnimator = ValueAnimator.ofFloat(*values).apply {
            duration = durationMs
            interpolator = decelerateInterpolator
            addUpdateListener { anim ->
                popScale = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (visibility != View.VISIBLE || width == 0 || height == 0) return

        val radius = Tokens.PULL_BADGE_DIAMETER_DP * density * 0.5f
        val clamped = pullProgress.coerceIn(0f, 1f)
        val overshoot = (pullProgress - 1f).coerceIn(0f, 0.35f)
        val cx = width * 0.5f

        val cy = when (activeAction) {
            PullAction.STATUS_BAR -> {
                val startY = topInset - radius - 8f * density
                val targetY = topInset + Tokens.PULL_BADGE_TOP_OFFSET_DP * density
                startY + (targetY - startY) * clamped + overshoot * 32f * density
            }
        }

        val scale = (0.78f + 0.22f * clamped) * popScale
        val alphaInt = (fadeAlpha.coerceIn(0f, 1f) * 255f).toInt()

        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(scale, scale)

        // Subtle soft drop shadow
        shadowOuterPaint.alpha = (0x18 * fadeAlpha).toInt()
        shadowInnerPaint.alpha = (0x24 * fadeAlpha).toInt()
        canvas.drawCircle(0f, 2.2f * density, radius + 3f * density, shadowOuterPaint)
        canvas.drawCircle(0f, 1.0f * density, radius + 1.2f * density, shadowInnerPaint)

        // Badge surface fill
        badgePaint.color = when {
            isArmed -> ui.accent
            else -> ui.surfaceElevated
        }
        badgePaint.alpha = alphaInt
        canvas.drawCircle(0f, 0f, radius, badgePaint)

        // Progress sweep ring while not yet armed
        if (!isArmed) {
            val ringRadius = radius - 3f * density
            arcRect.set(-ringRadius, -ringRadius, ringRadius, ringRadius)
            ringTrackPaint.color = ui.divider
            ringTrackPaint.alpha = ((ringTrackPaint.color ushr 24) * fadeAlpha).toInt()
            canvas.drawCircle(0f, 0f, ringRadius, ringTrackPaint)

            ringProgressPaint.color = ui.accent
            ringProgressPaint.alpha = alphaInt
            canvas.drawArc(arcRect, -90f, clamped * 360f, false, ringProgressPaint)
        }

        // Centered crisp icon
        val iconColor = if (isArmed) ui.onAccent else ui.onSurface
        val iconAlphaFactor = if (isArmed) 1f else (0.65f + 0.35f * clamped)
        iconPaint.color = iconColor
        iconPaint.alpha = (alphaInt * iconAlphaFactor).toInt()
        drawActionIcon(canvas, activeAction, radius)

        canvas.restore()
    }

    private fun drawActionIcon(canvas: Canvas, action: PullAction, badgeRadius: Float) {
        val iconSize = badgeRadius * 0.92f
        val u = iconSize / 24f
        val half = iconSize * 0.5f
        iconPaint.strokeWidth = (2.1f * density).coerceAtLeast(2f)

        canvas.save()
        canvas.translate(-half, -half)

        when (action) {
            PullAction.STATUS_BAR -> {
                // Top bar line representing status bar edge + downward pull chevron
                canvas.drawLine(6.0f * u, 6.8f * u, 18.0f * u, 6.8f * u, iconPaint)
                chevronPath.reset()
                chevronPath.moveTo(6.8f * u, 12.0f * u)
                chevronPath.lineTo(12.0f * u, 17.2f * u)
                chevronPath.lineTo(17.2f * u, 12.0f * u)
                canvas.drawPath(chevronPath, iconPaint)
            }
        }

        canvas.restore()
    }
}
