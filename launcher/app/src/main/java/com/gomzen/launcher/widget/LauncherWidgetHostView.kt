/*
 * Header Doc:
 * - Purpose: AppWidgetHostView subclass that detects long-press gestures cleanly using raw screen coordinates (including on non-clickable widget padding) without firing during scrolls or breaking taps inside interactive widgets.
 * - Used by: WidgetHostManager, HomeAdapter, SpacePageView.
 * - Dependencies: android.appwidget.AppWidgetHostView, android.view.MotionEvent, android.view.ViewConfiguration, Tokens.
 * - Public entries: LauncherWidgetHostView (onWidgetLongPress, lastUpdatedSizeDp).
 * - Side effects: Claims unclaimed ACTION_DOWN when long-press listener is set so parent scroll/cancel events always arrive; performs haptic feedback on long-press trigger; cancels pending long press on scroll/cancel/detach and resets state cleanly.
 */
package com.gomzen.launcher.widget

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import com.gomzen.launcher.ui.Tokens
import kotlin.math.abs

class LauncherWidgetHostView(context: Context) : AppWidgetHostView(context) {

    var onWidgetLongPress: ((Int) -> Unit)? = null
    internal var lastUpdatedSizeDp: Pair<Int, Int>? = null

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()

    private var downRawX = 0f
    private var downRawY = 0f
    private var longPressTriggered = false
    private var longPressScheduled = false

    private val longPressRunnable = Runnable {
        if (!longPressScheduled || !isAttachedToWindow) return@Runnable
        longPressTriggered = true
        longPressScheduled = false
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onWidgetLongPress?.invoke(appWidgetId)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && !handled) {
            cancelLongPressCheck()
            longPressTriggered = false
        }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                longPressTriggered = false
                if (onWidgetLongPress != null) {
                    scheduleLongPress()
                } else {
                    cancelLongPressCheck()
                }
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelLongPressCheck()
                return longPressTriggered
            }
            MotionEvent.ACTION_MOVE -> {
                if (longPressTriggered) return true
                if (abs(ev.rawX - downRawX) > touchSlop || abs(ev.rawY - downRawY) > touchSlop) {
                    cancelLongPressCheck()
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPressCheck()
                val consumed = longPressTriggered
                longPressTriggered = false
                return consumed
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPressCheck()
                longPressTriggered = false
                return false
            }
        }
        return longPressTriggered
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (super.onTouchEvent(event)) return true
                return onWidgetLongPress != null
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelLongPressCheck()
                if (longPressTriggered) return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (longPressTriggered) return true
                if (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop) {
                    cancelLongPressCheck()
                }
                if (onWidgetLongPress != null) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelLongPressCheck()
                val consumed = longPressTriggered
                longPressTriggered = false
                if (consumed || onWidgetLongPress != null) return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun cancelLongPress() {
        cancelLongPressCheck()
        super.cancelLongPress()
    }

    override fun onDetachedFromWindow() {
        cancelLongPressCheck()
        longPressTriggered = false
        super.onDetachedFromWindow()
    }

    override fun getErrorView(): View {
        return TextView(context).apply {
            text = ""
            setTextColor(Tokens.TEXT_LIGHT_MUTED)
            textSize = 12f
        }
    }

    private fun scheduleLongPress() {
        cancelLongPressCheck()
        longPressScheduled = true
        handler.postDelayed(longPressRunnable, longPressTimeoutMs)
    }

    private fun cancelLongPressCheck() {
        longPressScheduled = false
        handler.removeCallbacks(longPressRunnable)
    }
}
