/*
 * Header Doc:
 * - Purpose: Shared Niagara-inspired motion curves, Reduce-Motion-aware press-scale and 3D tilt micro-interactions, and sheet/card animations with cancel-safe exit callbacks and touch-slop drag dismissal.
 * - Used by: AppPopupView, WidgetMenuView, WidgetPickerSheetView, AppPickerSheetView, SettingsSheetView, StyleFontSheetView, IconStyleSheetView, MoveWidgetOverlayView, SearchOverlayView, NiagaraControls, and WorkspaceOverviewView.
 * - Dependencies: android.animation.*, android.view.MotionEvent, android.view.VelocityTracker, android.view.View, android.view.ViewConfiguration, android.view.animation.PathInterpolator.
 * - Public entries: NiagaraMotion (interpolators, areAnimationsEnabled, attachPressScale, attach3DTilt, applyCarousel3DTilt, animateCardEnter/Exit, animateSheetEnter/Exit, attachSheetDragDismiss).
 * - Side effects: Animates view properties (alpha, scale, translationY, rotationX/Y, cameraDistance), tracks drag velocity, and registers touch/attach listeners on views.
 */
package com.gomzen.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.max

object NiagaraMotion {

    // Emphasized Material / Niagara motion curves
    val EMPHASIZED_DECELERATE: TimeInterpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    val EMPHASIZED_ACCELERATE: TimeInterpolator = PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f)
    val SPRING_SETTLE: TimeInterpolator = OvershootInterpolator(0.55f)

    const val DURATION_ENTER_SHEET = 240L
    const val DURATION_EXIT_SHEET = 165L
    const val DURATION_ENTER_CARD = 200L
    const val DURATION_EXIT_CARD = 135L
    const val DURATION_PRESS = 95L
    const val DURATION_TILT_SETTLE = 220L
    const val CAMERA_DISTANCE_DP = 8000f

    fun areAnimationsEnabled(view: View? = null): Boolean =
        runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true) &&
            (view == null || view.resources.displayMetrics.density > 0f)

    fun ensureCameraDistance(view: View) {
        val target = CAMERA_DISTANCE_DP * view.resources.displayMetrics.density
        if (view.cameraDistance < target) {
            view.cameraDistance = target
        }
    }

    /**
     * Attaches a subtle Niagara-style tactile scale press feedback without consuming click events.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View, pressedScale: Float = 0.965f) {
        view.setOnTouchListener { v, event ->
            if (!areAnimationsEnabled(v)) return@setOnTouchListener false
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

    /**
     * Applies a subtle, physical 3D tilt reaction driven by touch position on [touchView].
     * Does not consume touch events unless [consumeEvents] is true (use false for clickable cards).
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attach3DTilt(
        touchView: View,
        targetView: View = touchView,
        maxTiltDeg: Float = 4.2f,
        pressedScale: Float = 0.98f,
        consumeEvents: Boolean = false,
    ) {
        ensureCameraDistance(targetView)
        touchView.setOnTouchListener { v, event ->
            if (!areAnimationsEnabled(targetView)) {
                targetView.rotationX = 0f
                targetView.rotationY = 0f
                targetView.scaleX = 1f
                targetView.scaleY = 1f
                return@setOnTouchListener consumeEvents
            }
            val w = v.width.coerceAtLeast(1).toFloat()
            val h = v.height.coerceAtLeast(1).toFloat()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    ensureCameraDistance(targetView)
                    val nx = ((event.x / w) - 0.5f) * 2f
                    val ny = ((event.y / h) - 0.5f) * 2f
                    val rx = (-ny * maxTiltDeg).coerceIn(-maxTiltDeg, maxTiltDeg)
                    val ry = (nx * maxTiltDeg).coerceIn(-maxTiltDeg, maxTiltDeg)
                    targetView.animate().cancel()
                    targetView.animate()
                        .rotationX(rx)
                        .rotationY(ry)
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(DURATION_PRESS)
                        .setInterpolator(EMPHASIZED_DECELERATE)
                        .start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val nx = ((event.x / w) - 0.5f) * 2f
                    val ny = ((event.y / h) - 0.5f) * 2f
                    targetView.rotationX = (-ny * maxTiltDeg).coerceIn(-maxTiltDeg, maxTiltDeg)
                    targetView.rotationY = (nx * maxTiltDeg).coerceIn(-maxTiltDeg, maxTiltDeg)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    targetView.animate().cancel()
                    targetView.animate()
                        .rotationX(0f)
                        .rotationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(DURATION_TILT_SETTLE)
                        .setInterpolator(SPRING_SETTLE)
                        .start()
                }
            }
            consumeEvents
        }
    }

    /**
     * Applies continuous 3D perspective tilt, depth scale, and subtle alpha falloff to a carousel card.
     * [signedDistNorm] is negative for cards left of center and positive for cards right of center.
     */
    fun applyCarousel3DTilt(
        view: View,
        signedDistNorm: Float,
        maxAngleDeg: Float = 7.5f,
        minScale: Float = 0.90f,
        minAlpha: Float = 0.78f,
    ) {
        val absDist = abs(signedDistNorm).coerceIn(0f, 1.5f)
        val scale = (1f - 0.065f * absDist).coerceIn(minScale, 1f)
        view.scaleX = scale
        view.scaleY = scale
        if (areAnimationsEnabled(view)) {
            ensureCameraDistance(view)
            val clamped = signedDistNorm.coerceIn(-1.25f, 1.25f)
            view.rotationY = (-clamped * maxAngleDeg).coerceIn(-maxAngleDeg, maxAngleDeg)
            view.alpha = (1f - 0.14f * absDist).coerceIn(minAlpha, 1f)
        } else {
            view.rotationY = 0f
            view.alpha = 1f
        }
    }

    fun animateCardEnter(backdrop: View, card: View) {
        backdrop.animate().cancel()
        card.animate().cancel()
        card.animate().setListener(null)
        if (!areAnimationsEnabled(card)) {
            backdrop.alpha = 1f
            card.alpha = 1f
            card.scaleX = 1f
            card.scaleY = 1f
            card.translationY = 0f
            card.rotationX = 0f
            card.rotationY = 0f
            return
        }
        backdrop.alpha = 0f
        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.rotationX = 0f
        card.rotationY = 0f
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
        if (!areAnimationsEnabled(card)) {
            backdrop.alpha = 0f
            card.alpha = 0f
            card.rotationX = 0f
            card.rotationY = 0f
            onEnd()
            return
        }
        backdrop.animate()
            .alpha(0f)
            .setDuration(DURATION_EXIT_CARD)
            .setInterpolator(EMPHASIZED_ACCELERATE)
            .start()
        card.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .rotationX(0f)
            .rotationY(0f)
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
        if (!areAnimationsEnabled(sheet)) {
            backdrop.alpha = 1f
            sheet.alpha = 1f
            sheet.translationY = 0f
            return
        }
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
        if (!areAnimationsEnabled(sheet)) {
            backdrop.alpha = 0f
            sheet.alpha = 0f
            onEnd()
            return
        }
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
