/*
 * Header Doc:
 * - Purpose: Shared Niagara-inspired motion curves, press-scale micro-interactions, and sheet/card animations with cancel-safe exit callbacks and touch-slop drag dismissal.
 * - Used by: AppPopupView, WidgetMenuView, WidgetPickerSheetView, AppPickerSheetView, SettingsSheetView, StyleFontSheetView, MoveWidgetOverlayView, SearchOverlayView, and WorkspaceOverviewView.
 * - Dependencies: android.animation.*, android.view.MotionEvent, android.view.VelocityTracker, android.view.View, android.view.ViewConfiguration, android.view.animation.PathInterpolator.
 * - Public entries: NiagaraMotion (interpolators, attachPressScale, animateCardEnter/Exit, animateSheetEnter/Exit, attachSheetDragDismiss).
 * - Side effects: Animates view properties (alpha, scale, translationY), tracks drag velocity, and registers touch/attach listeners on views.
 */
package com.gomzen.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.max

object NiagaraMotion {

    // Emphasized Material / Niagara motion curves
    val EMPHASIZED_DECELERATE: TimeInterpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    val EMPHASIZED_ACCELERATE: TimeInterpolator = PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f)
    val SPRING_SETTLE: TimeInterpolator = OvershootInterpolator(0.95f)

    const val DURATION_ENTER_SHEET = 240L
    const val DURATION_EXIT_SHEET = 175L
    const val DURATION_ENTER_CARD = 200L
    const val DURATION_EXIT_CARD = 140L
    const val DURATION_PRESS = 95L

    /**
     * Attaches a subtle Niagara-style tactile scale press feedback without consuming click events.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View, pressedScale: Float = 0.965f) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(DURATION_PRESS)
                        .setInterpolator(EMPHASIZED_DECELERATE)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(150L)
                        .setInterpolator(SPRING_SETTLE)
                        .start()
                }
            }
            false
        }
    }

    fun animateCardEnter(backdrop: View, card: View) {
        backdrop.animate().cancel()
        card.animate().cancel()
        card.animate().setListener(null)
        backdrop.alpha = 0f
        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.translationY = 14f * card.resources.displayMetrics.density

        backdrop.animate()
            .alpha(1f)
            .setDuration(DURATION_ENTER_CARD)
            .setInterpolator(EMPHASIZED_DECELERATE)
            .start()
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(DURATION_ENTER_CARD)
            .setInterpolator(EMPHASIZED_DECELERATE)
            .start()
    }

    fun animateCardExit(backdrop: View, card: View, onEnd: () -> Unit) {
        backdrop.animate().cancel()
        card.animate().cancel()
        backdrop.animate()
            .alpha(0f)
            .setDuration(DURATION_EXIT_CARD)
            .setInterpolator(EMPHASIZED_ACCELERATE)
            .start()
        card.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .translationY(8f * card.resources.displayMetrics.density)
            .setDuration(DURATION_EXIT_CARD)
            .setInterpolator(EMPHASIZED_ACCELERATE)
            .setListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                    card.animate().setListener(null)
                }
                override fun onAnimationEnd(animation: Animator) {
                    card.animate().setListener(null)
                    if (!cancelled) {
                        onEnd()
                    }
                }
            })
            .start()
    }

    fun animateSheetEnter(backdrop: View, sheet: View) {
        backdrop.animate().cancel()
        sheet.animate().cancel()
        sheet.animate().setListener(null)
        val slideOffset = max(sheet.height.toFloat(), 140f * sheet.resources.displayMetrics.density)
        backdrop.alpha = 0f
        sheet.alpha = 0f
        sheet.translationY = slideOffset * 0.35f

        backdrop.animate()
            .alpha(1f)
            .setDuration(DURATION_ENTER_SHEET)
            .setInterpolator(EMPHASIZED_DECELERATE)
            .start()
        sheet.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(DURATION_ENTER_SHEET)
            .setInterpolator(EMPHASIZED_DECELERATE)
            .start()
    }

    fun animateSheetExit(backdrop: View, sheet: View, onEnd: () -> Unit) {
        backdrop.animate().cancel()
        sheet.animate().cancel()
        val slideOffset = max(sheet.height.toFloat(), 160f * sheet.resources.displayMetrics.density)
        backdrop.animate()
            .alpha(0f)
            .setDuration(DURATION_EXIT_SHEET)
            .setInterpolator(EMPHASIZED_ACCELERATE)
            .start()
        sheet.animate()
            .alpha(0f)
            .translationY(slideOffset * 0.45f)
            .setDuration(DURATION_EXIT_SHEET)
            .setInterpolator(EMPHASIZED_ACCELERATE)
            .setListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                    sheet.animate().setListener(null)
                }
                override fun onAnimationEnd(animation: Animator) {
                    sheet.animate().setListener(null)
                    if (!cancelled) {
                        onEnd()
                    }
                }
            })
            .start()
    }

    /**
     * Enables smooth drag-down-to-dismiss on a sheet's handle / header strip with snap-back spring.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachSheetDragDismiss(
        backdrop: View,
        sheet: View,
        handleArea: View,
        onDismiss: () -> Unit,
    ) {
        val touchSlop = ViewConfiguration.get(handleArea.context).scaledTouchSlop.toFloat()
        val dismissThresholdPx = 88f * sheet.resources.displayMetrics.density
        var downRawY = 0f
        var dragDy = 0f
        var isDragging = false
        var vt: VelocityTracker? = null

        fun recycleTracker() {
            vt?.recycle()
            vt = null
        }

        handleArea.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                isDragging = false
                dragDy = 0f
                recycleTracker()
            }
        })

        handleArea.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    dragDy = 0f
                    isDragging = false
                    recycleTracker()
                    vt = VelocityTracker.obtain()?.apply { addMovement(event) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(event)
                    val rawDy = event.rawY - downRawY
                    if (!isDragging && rawDy > touchSlop) {
                        isDragging = true
                        sheet.animate().cancel()
                        backdrop.animate().cancel()
                    }
                    if (isDragging) {
                        dragDy = max(0f, rawDy - touchSlop)
                        sheet.translationY = dragDy
                        val fade = (1f - (dragDy / (dismissThresholdPx * 3f))).coerceIn(0.25f, 1f)
                        backdrop.alpha = fade
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = isDragging
                    isDragging = false
                    vt?.computeCurrentVelocity(1000)
                    val yVel = vt?.yVelocity ?: 0f
                    recycleTracker()
                    val finalDy = dragDy
                    dragDy = 0f
                    if (wasDragging) {
                        if (event.actionMasked == MotionEvent.ACTION_UP &&
                            (finalDy > dismissThresholdPx || yVel > 850f)
                        ) {
                            onDismiss()
                        } else {
                            backdrop.animate()
                                .alpha(1f)
                                .setDuration(180L)
                                .setInterpolator(EMPHASIZED_DECELERATE)
                                .start()
                            sheet.animate()
                                .translationY(0f)
                                .setDuration(220L)
                                .setInterpolator(SPRING_SETTLE)
                                .start()
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }
}
