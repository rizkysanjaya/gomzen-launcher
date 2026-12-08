/*
 * Header Doc:
 * - Purpose: Floating Chrome/Facebook-style pull-to-confirm circular badge with progress ring for Search and Status Bar gestures.
 * - Used by: HomeActivity (driven by HomeGestureController pull callbacks).
 * - Dependencies: WallpaperTheme, Tokens, strings.xml, ValueAnimator, Canvas.
 * - Public entries: PullConfirmIndicatorView (PullAction, updateInsets, applyPalette, updatePull, finishPull, hideImmediately).
 * - Side effects: Animates badge scale, retraction progress, and alpha; updates contentDescription.
 */
package id.sanja.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import id.sanja.launcher.R

class PullConfirmIndicatorView(context: Context) : View(context) {

    enum class PullAction {
        SEARCH,
        STATUS_BAR,
    }

    private val density = resources.displayMetrics.density
    private var topInset = 0
    private var bottomInset = 0
    private var isDarkSurface = true

    private var activeAction = PullAction.SEARCH
    private var pullProgress = 0f
    private var isArmed = false
    private var popScale = 1f
    private var fadeAlpha = 1f

    private var popAnimator: ValueAnimator? = null
    private var dismissAnimator: ValueAnimator? = null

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
        isDarkSurface = palette.isDarkWallpaper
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

        contentDescription = context.getString(
            when (action) {
                PullAction.SEARCH -> if (armed) R.string.pull_search_armed_desc else R.string.pull_search_desc
                PullAction.STATUS_BAR -> if (armed) R.string.pull_status_bar_armed_desc else R.string.pull_status_bar_desc
            },
        )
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
            interpolator = DecelerateInterpolator()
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
                override fun onAnimationEnd(animation: Animator) {
                    resetAndHide()
                }

                override fun onAnimationCancel(animation: Animator) {
                    dismissAnimator = null
                }
            })
            start()
        }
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
            interpolator = DecelerateInterpolator()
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
            PullAction.SEARCH -> {
                val startY = height - bottomInset + radius + 8f * density
                val targetY = height - bottomInset - Tokens.PULL_BADGE_BOTTOM_OFFSET_DP * density
                startY + (targetY - startY) * clamped - overshoot * 32f * density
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
            isArmed -> Tokens.ACCENT_BLUE
            isDarkSurface -> Tokens.SURFACE_DARK
            else -> Tokens.SURFACE_LIGHT
        }
        badgePaint.alpha = alphaInt
        canvas.drawCircle(0f, 0f, radius, badgePaint)

        // Progress sweep ring while not yet armed
        if (!isArmed) {
            val ringRadius = radius - 3f * density
            arcRect.set(-ringRadius, -ringRadius, ringRadius, ringRadius)
            ringTrackPaint.color = if (isDarkSurface) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT
            ringTrackPaint.alpha = ((ringTrackPaint.color ushr 24) * fadeAlpha).toInt()
            canvas.drawCircle(0f, 0f, ringRadius, ringTrackPaint)

            ringProgressPaint.color = Tokens.ACCENT_BLUE
            ringProgressPaint.alpha = alphaInt
            canvas.drawArc(arcRect, -90f, clamped * 360f, false, ringProgressPaint)
        }

        // Centered crisp icon
        val iconColor = when {
            isArmed -> Color.WHITE
            isDarkSurface -> Tokens.TEXT_LIGHT
            else -> Tokens.TEXT_DARK
        }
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
            PullAction.SEARCH -> {
                canvas.drawCircle(10.5f * u, 10.5f * u, 5.8f * u, iconPaint)
                canvas.drawLine(14.8f * u, 14.8f * u, 19.6f * u, 19.6f * u, iconPaint)
            }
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
