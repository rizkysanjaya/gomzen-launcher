/*
 * Header Doc:
 * - Purpose: Handles optional Home screen gestures (double-tap empty space to lock and raw-coordinate pull-down Status Bar).
 * - Used by: HomeActivity (attached to RecyclerView dispatchTouchEvent).
 * - Dependencies: Tokens, PullConfirmIndicatorView, ViewConfiguration, HapticFeedbackConstants, RecyclerView.
 * - Public entries: HomeGestureController (onDispatchTouchEvent, cancelPending).
 * - Side effects: Translates Home list during pull-down, requests parent disallow-intercept during pull, updates PullConfirmIndicatorView progress, triggers haptics, and invokes gesture callbacks.
 */
package com.gomzen.launcher.ui

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.hypot

class HomeGestureController(
    context: Context,
    private val isHomeMode: () -> Boolean,
    private val isDoubleTapLockEnabled: () -> Boolean,
    private val isSwipeDownStatusBarEnabled: () -> Boolean,
    private val onPullProgress: (PullConfirmIndicatorView.PullAction, Float, Boolean) -> Unit,
    private val onPullEnd: (Boolean) -> Unit,
    private val onDoubleTapEmptySpace: () -> Unit,
    private val onSwipeDownStatusBar: () -> Unit,
) {

    private enum class Mode {
        NONE,
        PENDING,
        PULL_DOWN,
        PASS_THROUGH,
    }

    private val density = context.resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val doubleTapSlop = viewConfig.scaledDoubleTapSlop.toFloat()
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    private val triggerPx = Tokens.PULL_CONFIRM_TRIGGER_DP * density
    private val cancelPx = Tokens.PULL_CONFIRM_CANCEL_DP * density
    private val maxListShiftPx = Tokens.PULL_CONFIRM_MAX_LIST_SHIFT_DP * density

    private var mode = Mode.NONE
    private var downRawX = 0f
    private var downRawY = 0f
    private var downTime = 0L
    private var downOnEmptySpace = false
    private var downAtListTop = false
    private var pullArmed = false

    private var lastTapUpTime = 0L
    private var lastTapRawX = 0f
    private var lastTapRawY = 0f

    fun cancelPending(list: RecyclerView?) {
        if (mode == Mode.PULL_DOWN) {
            list?.parent?.requestDisallowInterceptTouchEvent(false)
            list?.animate()?.cancel()
            list?.animate()?.translationY(0f)?.setDuration(120L)?.start()
            onPullEnd(false)
        }
        pullArmed = false
        downAtListTop = false
        lastTapUpTime = 0L
        mode = Mode.NONE
    }

    fun onDispatchTouchEvent(
        list: RecyclerView,
        ev: MotionEvent,
        superDispatch: (MotionEvent) -> Boolean,
    ): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pullArmed = false
                mode = Mode.PENDING
                downRawX = ev.rawX
                downRawY = ev.rawY
                downTime = ev.eventTime
                downAtListTop = !list.canScrollVertically(-1)
                downOnEmptySpace = isHomeMode() && isEmptySpaceTouch(list, ev.x, ev.y)

                val handled = superDispatch(ev)
                return handled || downOnEmptySpace
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                lastTapUpTime = 0L
                if (mode == Mode.PULL_DOWN) {
                    pullArmed = false
                    list.parent?.requestDisallowInterceptTouchEvent(false)
                    list.animate().cancel()
                    list.animate().translationY(0f).setDuration(140L).start()
                    onPullEnd(false)
                }
                mode = Mode.PASS_THROUGH
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY

                if (mode == Mode.PENDING) {
                    when {
                        isHomeMode() &&
                            isSwipeDownStatusBarEnabled() &&
                            downAtListTop &&
                            !list.canScrollVertically(-1) &&
                            dy > touchSlop &&
                            dy > abs(dx) * 1.3f -> {
                            mode = Mode.PULL_DOWN
                            pullArmed = false
                            lastTapUpTime = 0L
                            list.animate().cancel()
                            list.parent?.requestDisallowInterceptTouchEvent(true)
                            cancelChildren(ev, superDispatch)
                            updatePullVisual(list, PullConfirmIndicatorView.PullAction.STATUS_BAR, dy)
                            return true
                        }

                        abs(dx) > touchSlop || abs(dy) > touchSlop -> {
                            mode = Mode.PASS_THROUGH
                            lastTapUpTime = 0L
                        }
                    }
                }

                if (mode == Mode.PULL_DOWN) {
                    updatePullVisual(list, PullConfirmIndicatorView.PullAction.STATUS_BAR, dy)
                    return true
                }
            }

            MotionEvent.ACTION_UP -> {
                when (mode) {
                    Mode.PULL_DOWN -> {
                        val confirmed = pullArmed
                        pullArmed = false
                        downAtListTop = false
                        mode = Mode.NONE
                        list.parent?.requestDisallowInterceptTouchEvent(false)
                        list.animate().cancel()
                        list.animate().translationY(0f).setDuration(140L).start()
                        onPullEnd(confirmed)
                        if (confirmed) {
                            onSwipeDownStatusBar()
                        }
                        return true
                    }

                    Mode.PENDING -> {
                        val isShortTap = (ev.eventTime - downTime) < longPressTimeout &&
                            hypot(ev.rawX - downRawX, ev.rawY - downRawY) <= touchSlop
                        if (isHomeMode() && isDoubleTapLockEnabled() && downOnEmptySpace && isShortTap) {
                            val dt = ev.eventTime - lastTapUpTime
                            val dist = hypot(ev.rawX - lastTapRawX, ev.rawY - lastTapRawY)
                            if (lastTapUpTime > 0L && dt in 0..doubleTapTimeout && dist <= doubleTapSlop) {
                                lastTapUpTime = 0L
                                mode = Mode.NONE
                                cancelChildren(ev, superDispatch)
                                list.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onDoubleTapEmptySpace()
                                return true
                            } else {
                                lastTapUpTime = ev.eventTime
                                lastTapRawX = ev.rawX
                                lastTapRawY = ev.rawY
                            }
                        } else {
                            lastTapUpTime = 0L
                        }
                        mode = Mode.NONE
                    }

                    else -> {
                        mode = Mode.NONE
                    }
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.PULL_DOWN) {
                    pullArmed = false
                    list.parent?.requestDisallowInterceptTouchEvent(false)
                    list.animate().cancel()
                    list.animate().translationY(0f).setDuration(140L).start()
                    onPullEnd(false)
                }
                downAtListTop = false
                lastTapUpTime = 0L
                mode = Mode.NONE
            }
        }
        return superDispatch(ev)
    }

    private fun updatePullVisual(
        list: RecyclerView,
        action: PullConfirmIndicatorView.PullAction,
        dist: Float,
    ) {
        val effective = (dist - touchSlop).coerceAtLeast(0f)
        val range = (triggerPx - touchSlop).coerceAtLeast(1f)
        val progress = (effective / range).coerceIn(0f, 1.35f)
        val shift = (effective * 0.18f).coerceAtMost(maxListShiftPx)
        list.translationY = shift

        if (!pullArmed && dist >= triggerPx) {
            pullArmed = true
            list.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } else if (pullArmed && dist < cancelPx) {
            pullArmed = false
            list.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        onPullProgress(action, progress, pullArmed)
    }

    private fun cancelChildren(ev: MotionEvent, superDispatch: (MotionEvent) -> Boolean) {
        val cancel = MotionEvent.obtain(ev).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        superDispatch(cancel)
        cancel.recycle()
    }

    private fun isEmptySpaceTouch(list: RecyclerView, x: Float, y: Float): Boolean {
        val child = list.findChildViewUnder(x, y) ?: return true
        val localX = x - child.left
        val localY = y - child.top
        return !hitsClickableDescendant(child, localX, localY)
    }

    private fun hitsClickableDescendant(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (x < 0f || y < 0f || x > view.width || y > view.height) return false
        if (view.isClickable) return true
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                val cx = x - child.left + view.scrollX
                val cy = y - child.top + view.scrollY
                if (hitsClickableDescendant(child, cx, cy)) return true
            }
        }
        return false
    }
}
