/*
 * Header Doc:
 * - Purpose: Horizontal snap pager hosting Niagara Home alongside Left/Right customizable Space pages with auto-fading page indicator dots.
 * - Used by: HomeActivity.
 * - Dependencies: WallpaperTheme, Tokens, ValueAnimator, OverScroller, VelocityTracker, ViewConfiguration.
 * - Public entries: HomeWorkspacePager (isPagingBlocked, onPageChanged, currentPageIndex, setPages, scrollToPage, applyPalette, updateBottomInset).
 * - Side effects: Short-circuits identical page sets without view teardown, intercepts horizontal drags with multi-touch/fling support, recycles VelocityTracker on end/detach, and reveals/fades page indicator dots with zero per-frame allocations.
 */
package com.gomzen.launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

class HomeWorkspacePager(context: Context) : ViewGroup(context) {

    var isPagingBlocked: () -> Boolean = { false }
    var onPageChanged: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val minFlingVelocity = viewConfig.scaledMinimumFlingVelocity.coerceAtLeast((300f * density).toInt())
    private val scroller = OverScroller(context, DecelerateInterpolator())
    private val indicatorInterpolator = DecelerateInterpolator()

    private var velocityTracker: VelocityTracker? = null
    private var isDragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastMotionX = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private var homeIndex = 0
    private var bottomInset = 0
    private var primaryDotColor = Tokens.TEXT_LIGHT
    private var mutedDotColor = Tokens.TEXT_LIGHT_MUTED
    private var indicatorAlpha = 0f
    private var indicatorAnimator: ValueAnimator? = null
    private val hideIndicatorRunnable = Runnable {
        animateIndicator(0f, INDICATOR_FADE_OUT_MS)
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pillRect = RectF()

    var currentPageIndex: Int = 0
        private set

    init {
        setWillNotDraw(false)
    }

    fun applyPalette(palette: WallpaperTheme.Palette) {
        primaryDotColor = palette.primary
        mutedDotColor = palette.muted
        invalidate()
    }

    fun updateBottomInset(inset: Int) {
        if (bottomInset != inset) {
            bottomInset = inset
            invalidate()
        }
    }

    fun setPages(pages: List<View>, homeIndex: Int, targetPageIndex: Int) {
        val target = targetPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val clampedHome = homeIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))

        var samePages = childCount == pages.size && this.homeIndex == clampedHome
        if (samePages) {
            for (i in 0 until childCount) {
                if (getChildAt(i) !== pages[i]) {
                    samePages = false
                    break
                }
            }
        }
        if (samePages) {
            if (target != currentPageIndex) {
                scrollToPage(target, smooth = false)
            }
            return
        }

        this.homeIndex = clampedHome
        val prevIndex = currentPageIndex
        currentPageIndex = target
        scroller.abortAnimation()
        removeAllViews()
        for (page in pages) {
            (page.parent as? ViewGroup)?.removeView(page)
            addView(
                page,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
            )
        }
        val w = width
        if (w > 0) {
            scrollTo(target * w, 0)
        }
        if (pages.size > 1) {
            revealIndicator(autoHide = true)
        } else {
            hideIndicatorImmediately()
        }
        invalidate()
        if (prevIndex != currentPageIndex) {
            onPageChanged?.invoke(currentPageIndex)
        }
    }

    fun scrollToPage(index: Int, smooth: Boolean) {
        if (childCount == 0) return
        val clamped = index.coerceIn(0, childCount - 1)
        val changed = clamped != currentPageIndex
        currentPageIndex = clamped
        val targetX = clamped * width
        scroller.abortAnimation()
        if (smooth && width > 0 && abs(targetX - scrollX) > 2) {
            scroller.startScroll(scrollX, 0, targetX - scrollX, 0, 260)
            postInvalidateOnAnimation()
        } else {
            scrollTo(targetX, 0)
        }
        if (childCount > 1) {
            revealIndicator(autoHide = true)
        }
        invalidate()
        if (changed) {
            onPageChanged?.invoke(currentPageIndex)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val childWSpec = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val childHSpec = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) {
            getChildAt(i).measure(childWSpec, childHSpec)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) {
            getChildAt(i).layout(i * w, 0, (i + 1) * w, h)
        }
        if (w > 0 && !isDragging && scroller.isFinished) {
            val expectedX = currentPageIndex * w
            if (scrollX != expectedX) {
                scrollTo(expectedX, 0)
            }
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        drawPageIndicators(canvas)
    }

    private fun drawPageIndicators(canvas: Canvas) {
        if (childCount <= 1 || width <= 0 || height <= 0 || indicatorAlpha <= 0.01f) return
        val dotRadius = 3.2f * density
        val dotDiameter = dotRadius * 2f
        val homeWidth = 14f * density
        val gap = 9f * density
        val centerY = height - bottomInset - 14f * density

        val hasHome = homeIndex in 0 until childCount
        val totalW = (if (hasHome) homeWidth + dotDiameter * (childCount - 1) else dotDiameter * childCount) +
            gap * (childCount - 1)
        var x = width / 2f - totalW / 2f + scrollX

        val scrollProgress = if (width > 0) (scrollX.toFloat() / width).coerceIn(0f, (childCount - 1).toFloat()) else 0f

        for (i in 0 until childCount) {
            val w = if (i == homeIndex) homeWidth else dotDiameter
            val selectedFactor = (1f - abs(scrollProgress - i)).coerceIn(0f, 1f)
            dotPaint.color = if (selectedFactor > 0.5f) primaryDotColor else mutedDotColor
            val baseAlpha = (110 + (145 * selectedFactor).toInt()).coerceIn(90, 255)
            dotPaint.alpha = (baseAlpha * indicatorAlpha).roundToInt().coerceIn(0, 255)
            if (i == homeIndex) {
                pillRect.set(x, centerY - dotRadius, x + w, centerY + dotRadius)
                canvas.drawRoundRect(pillRect, dotRadius, dotRadius, dotPaint)
            } else {
                canvas.drawCircle(x + dotRadius, centerY, dotRadius, dotPaint)
            }
            x += w + gap
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideIndicatorRunnable)
        indicatorAnimator?.cancel()
        scroller.abortAnimation()
        resetDragState()
        super.onDetachedFromWindow()
    }

    private fun revealIndicator(autoHide: Boolean) {
        removeCallbacks(hideIndicatorRunnable)
        if (childCount <= 1) {
            hideIndicatorImmediately()
            return
        }
        if (indicatorAlpha < 1f) {
            animateIndicator(1f, INDICATOR_FADE_IN_MS)
        } else {
            indicatorAnimator?.cancel()
        }
        if (autoHide) {
            postDelayed(hideIndicatorRunnable, INDICATOR_HIDE_DELAY_MS)
        }
    }

    private fun hideIndicatorImmediately() {
        removeCallbacks(hideIndicatorRunnable)
        indicatorAnimator?.cancel()
        if (indicatorAlpha != 0f) {
            indicatorAlpha = 0f
            invalidate()
        }
    }

    private fun animateIndicator(target: Float, durationMs: Long) {
        indicatorAnimator?.cancel()
        indicatorAnimator = ValueAnimator.ofFloat(indicatorAlpha, target).apply {
            duration = durationMs
            interpolator = indicatorInterpolator
            addUpdateListener { anim ->
                indicatorAlpha = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (childCount <= 1 || isPagingBlocked()) {
            resetDragState()
            return false
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) {
                    scroller.abortAnimation()
                }
                isDragging = false
                activePointerId = ev.getPointerId(0)
                downX = ev.x
                downY = ev.y
                lastMotionX = ev.x
                initVelocityTracker(ev)
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (isDragging) return true
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                val dx = x - downX
                val dy = y - downY

                if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.25f) {
                    val canMoveRight = dx < 0f && scrollX < (childCount - 1) * width
                    val canMoveLeft = dx > 0f && scrollX > 0
                    if (canMoveLeft || canMoveRight) {
                        isDragging = true
                        lastMotionX = x
                        revealIndicator(autoHide = false)
                        addVelocityMovement(ev)
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                onSecondaryPointerUp(ev)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                resetDragState()
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (childCount <= 1 || isPagingBlocked()) {
            resetDragState()
            return false
        }
        initVelocityTracker(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastMotionX = event.x
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val x = event.getX(idx)
                val deltaX = lastMotionX - x
                lastMotionX = x
                val maxScroll = (childCount - 1) * width
                val nextScroll = (scrollX + deltaX.roundToInt()).coerceIn(0, maxScroll)
                scrollTo(nextScroll, 0)
                revealIndicator(autoHide = false)
                invalidate()
            }

            MotionEvent.ACTION_POINTER_UP -> {
                onSecondaryPointerUp(event)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                val targetPage = if (width > 0) {
                    if (!isCancel) {
                        val tracker = velocityTracker
                        tracker?.computeCurrentVelocity(1000)
                        val vx = tracker?.xVelocity ?: 0f
                        if (abs(vx) >= minFlingVelocity) {
                            if (vx < 0f) {
                                val floorPage = scrollX / width
                                (floorPage + 1).coerceIn(0, childCount - 1)
                            } else {
                                val ceilPage = (scrollX + width - 1) / width
                                (ceilPage - 1).coerceIn(0, childCount - 1)
                            }
                        } else {
                            ((scrollX + width / 2f) / width).toInt().coerceIn(0, childCount - 1)
                        }
                    } else {
                        ((scrollX + width / 2f) / width).toInt().coerceIn(0, childCount - 1)
                    }
                } else {
                    currentPageIndex
                }
                resetDragState()
                scrollToPage(targetPage, smooth = true)
            }
        }
        return true
    }

    private fun onSecondaryPointerUp(ev: MotionEvent) {
        val pointerIdx = ev.actionIndex
        if (ev.getPointerId(pointerIdx) == activePointerId) {
            val newIdx = if (pointerIdx == 0) 1 else 0
            if (newIdx < ev.pointerCount) {
                val newX = ev.getX(newIdx)
                downX = newX
                downY = ev.getY(newIdx)
                lastMotionX = newX
                activePointerId = ev.getPointerId(newIdx)
                velocityTracker?.clear()
            }
        }
    }

    private fun initVelocityTracker(ev: MotionEvent) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(ev)
    }

    private fun addVelocityMovement(ev: MotionEvent) {
        velocityTracker?.addMovement(ev)
    }

    private fun resetDragState() {
        isDragging = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private companion object {
        const val INDICATOR_HIDE_DELAY_MS = 2000L
        const val INDICATOR_FADE_IN_MS = 120L
        const val INDICATOR_FADE_OUT_MS = 320L
    }
}
