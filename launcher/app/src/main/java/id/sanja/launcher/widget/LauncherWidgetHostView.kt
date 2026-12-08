/*
 * Header Doc:
 * - Purpose: AppWidgetHostView subclass that detects long-press gestures cleanly without breaking taps inside interactive widgets.
 * - Used by: WidgetHostManager, HomeAdapter.
 * - Dependencies: android.appwidget.AppWidgetHostView, android.view.MotionEvent, android.view.ViewConfiguration.
 * - Public entries: LauncherWidgetHostView (onWidgetLongPress, lastUpdatedSizeDp).
 * - Side effects: Performs haptic feedback on long-press trigger; cancels child touch on long press.
 */
package id.sanja.launcher.widget

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import id.sanja.launcher.ui.Tokens
import kotlin.math.abs

class LauncherWidgetHostView(context: Context) : AppWidgetHostView(context) {

    var onWidgetLongPress: ((Int) -> Unit)? = null
    internal var lastUpdatedSizeDp: Pair<Int, Int>? = null

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()

    private var downX = 0f
    private var downY = 0f
    private var longPressTriggered = false
    private var longPressScheduled = false

    private val longPressRunnable = Runnable {
        if (!longPressScheduled) return@Runnable
        longPressTriggered = true
        longPressScheduled = false
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onWidgetLongPress?.invoke(appWidgetId)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (longPressTriggered) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                longPressTriggered = false
                scheduleLongPress()
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) {
                    cancelLongPressCheck()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelLongPressCheck()
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            cancelLongPressCheck()
            val consumed = longPressTriggered
            longPressTriggered = false
            if (consumed) return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        cancelLongPressCheck()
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
