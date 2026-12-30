/*
 * Header Doc:
 * - Purpose: Custom hand-crafted Niagara UI widgets and chrome builders (zero stock Switch/SeekBar/Dialog chrome) with TalkBack accessibility semantics and crisp D-pad/keyboard focus rings.
 * - Used by: HomeActivity, SettingsSheetView, MoveWidgetOverlayView, WidgetResizeBarView, AppPopupView, WidgetMenuView, ConfirmDialog, pickers, dialogs, and overview.
 * - Dependencies: UiTheme, UiDimensions, LauncherFonts, NiagaraIcons, NiagaraMotion, android.content.res.Resources, android.graphics.*, android.os.Bundle, android.util.StateSet, android.view.*, android.view.accessibility.*, android.widget.*.
 * - Public entries: NiagaraSwitchView, NiagaraSliderView, NiagaraChrome.
 * - Side effects: Animates custom switch thumb/track and slider thumb halo state (respecting Reduce Motion and cancelled cleanly on detach), renders focus rings on keyboard/D-pad focus for switches/sliders/ripple pills, exposes Switch/SeekBar accessibility nodes and slider scroll actions, and handles enabled-aware, cancel-safe touch drag scrubbing on NiagaraSliderView.
 */
package com.gomzen.launcher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.util.StateSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

class NiagaraSwitchView(context: Context) : View(context) {

    var isChecked: Boolean = false
        private set

    var onCheckedChange: ((Boolean) -> Unit)? = null

    private var theme: UiTheme.Palette = UiTheme.DARK
    private var progress: Float = 0f
    private var animator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private val focusRect = RectF()

    init {
        isClickable = true
        isFocusable = true
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                info.isChecked = isChecked
            }

            override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
                super.onInitializeAccessibilityEvent(host, event)
                event.className = "android.widget.Switch"
                event.isChecked = isChecked
            }
        }
        setOnClickListener {
            setChecked(!isChecked, animate = true)
            onCheckedChange?.invoke(isChecked)
        }
    }

    fun applyTheme(ui: UiTheme.Palette) {
        theme = ui
        invalidate()
    }

    fun setChecked(checked: Boolean, animate: Boolean = false) {
        isChecked = checked
        val target = if (checked) 1f else 0f
        animator?.cancel()
        if (!animate || !NiagaraMotion.areAnimationsEnabled(this)) {
            progress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 190L
            interpolator = NiagaraMotion.EMPHASIZED_DECELERATE
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val desiredW = (50f * d).roundToInt()
        val desiredH = (30f * d).roundToInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val trackW = 46f * d
        val trackH = 26f * d
        val left = (width - trackW) / 2f
        val top = (height - trackH) / 2f
        trackRect.set(left, top, left + trackW, top + trackH)

        val offTrack = theme.surfaceChip
        val onTrack = theme.accent
        trackPaint.color = blendColor(offTrack, onTrack, progress)
        canvas.drawRoundRect(trackRect, trackH / 2f, trackH / 2f, trackPaint)

        if (progress < 0.99f) {
            borderPaint.strokeWidth = 1.4f * d
            borderPaint.color = applyAlpha(theme.onSurfaceMuted, ((1f - progress) * 0.55f))
            canvas.drawRoundRect(trackRect, trackH / 2f, trackH / 2f, borderPaint)
        }

        val offThumbR = 8f * d
        val onThumbR = 10f * d
        val r = offThumbR + (onThumbR - offThumbR) * progress
        val startCx = left + 13f * d
        val endCx = left + trackW - 13f * d
        val cx = startCx + (endCx - startCx) * progress
        val cy = top + trackH / 2f

        val offThumbColor = theme.onSurfaceMuted
        val onThumbColor = theme.onAccent
        thumbPaint.color = blendColor(offThumbColor, onThumbColor, progress)
        canvas.drawCircle(cx, cy, r, thumbPaint)

        if (isFocused) {
            val ringStroke = 2f * d
            val inset = ringStroke / 2f
            focusRect.set(
                (left - 1.5f * d).coerceAtLeast(inset),
                (top - 1.5f * d).coerceAtLeast(inset),
                (left + trackW + 1.5f * d).coerceAtMost(width - inset),
                (top + trackH + 1.5f * d).coerceAtMost(height - inset),
            )
            focusPaint.strokeWidth = ringStroke
            focusPaint.color = theme.accent
            val focusRadius = focusRect.height() / 2f
            canvas.drawRoundRect(focusRect, focusRadius, focusRadius, focusPaint)
        }
    }

    private fun blendColor(from: Int, to: Int, t: Float): Int {
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t).roundToInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * t).roundToInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * t).roundToInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).roundToInt()
        return Color.argb(a, r, g, b)
    }

    private fun applyAlpha(color: Int, factor: Float): Int =
        Color.argb((Color.alpha(color) * factor).roundToInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}

class NiagaraSliderView(context: Context) : View(context) {

    var minValue: Int = 0
        private set
    var maxValue: Int = 100
        private set
    var value: Int = 50
        private set

    var onValueChanged: ((Int) -> Unit)? = null
    var onDragFinished: ((Int) -> Unit)? = null

    private var theme: UiTheme.Palette = UiTheme.DARK
    private var dragging = false
    private var thumbProgress = 0f
    private var thumbAnimator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackRect = RectF()
    private val activeRect = RectF()
    private val focusRect = RectF()

    init {
        isFocusable = true
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.SeekBar"
                info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
                    AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                    minValue.toFloat(),
                    maxValue.toFloat(),
                    value.toFloat(),
                )
                if (isEnabled) {
                    if (value < maxValue) {
                        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                    }
                    if (value > minValue) {
                        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                    }
                }
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (!isEnabled) return super.performAccessibilityAction(host, action, args)
                val delta = when (action) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 2
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -2
                    else -> return super.performAccessibilityAction(host, action, args)
                }
                val next = (value + delta).coerceIn(minValue, maxValue)
                if (next != value) {
                    value = next
                    invalidate()
                    onValueChanged?.invoke(value)
                    onDragFinished?.invoke(value)
                    sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED)
                }
                return true
            }
        }
    }

    fun applyTheme(ui: UiTheme.Palette) {
        theme = ui
        invalidate()
    }

    fun setRange(min: Int, max: Int, current: Int) {
        minValue = min
        maxValue = maxOf(min + 1, max)
        value = current.coerceIn(minValue, maxValue)
        invalidate()
    }

    fun setValue(newValue: Int) {
        val clamped = newValue.coerceIn(minValue, maxValue)
        if (clamped != value) {
            value = clamped
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension(
            resolveSize((160f * d).roundToInt(), widthMeasureSpec),
            resolveSize((44f * d).roundToInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val padX = 11f * d
        val trackH = 6f * d
        val left = padX
        val right = (width - padX).coerceAtLeast(left + 10f)
        val cy = height / 2f
        trackRect.set(left, cy - trackH / 2f, right, cy + trackH / 2f)

        trackPaint.color = theme.surfaceChip
        canvas.drawRoundRect(trackRect, trackH / 2f, trackH / 2f, trackPaint)

        val span = (maxValue - minValue).coerceAtLeast(1).toFloat()
        val frac = ((value - minValue) / span).coerceIn(0f, 1f)
        val thumbX = left + (right - left) * frac

        activeRect.set(left, cy - trackH / 2f, maxOf(left + trackH, thumbX), cy + trackH / 2f)
        activePaint.color = theme.accent
        canvas.drawRoundRect(activeRect, trackH / 2f, trackH / 2f, activePaint)

        val thumbR = (8f + 1.6f * thumbProgress) * d
        if (thumbProgress > 0.01f) {
            val haloAlpha = (Color.alpha(theme.ripple) * 0.9f * thumbProgress).roundToInt().coerceIn(0, 255)
            haloPaint.color = Color.argb(haloAlpha, Color.red(theme.accent), Color.green(theme.accent), Color.blue(theme.accent))
            canvas.drawCircle(thumbX, cy, thumbR + 6f * d * thumbProgress, haloPaint)
        }
        thumbPaint.color = theme.accent
        canvas.drawCircle(thumbX, cy, thumbR, thumbPaint)

        thumbRingPaint.strokeWidth = 2f * d
        thumbRingPaint.color = theme.onAccent
        canvas.drawCircle(thumbX, cy, thumbR * 0.45f, thumbRingPaint)

        if (isFocused) {
            val ringStroke = 2f * d
            val inset = ringStroke / 2f + 1f * d
            focusRect.set(
                inset,
                inset,
                (width - inset).coerceAtLeast(inset),
                (height - inset).coerceAtLeast(inset),
            )
            focusPaint.strokeWidth = ringStroke
            focusPaint.color = theme.accent
            val focusRadius = (height / 2f).coerceAtMost(14f * d)
            canvas.drawRoundRect(focusRect, focusRadius, focusRadius, focusPaint)
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        thumbAnimator?.cancel()
        thumbAnimator = null
        thumbProgress = 0f
        if (dragging) {
            dragging = false
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        super.onDetachedFromWindow()
    }

    private fun animateThumb(active: Boolean) {
        val target = if (active) 1f else 0f
        thumbAnimator?.cancel()
        if (!NiagaraMotion.areAnimationsEnabled(this)) {
            thumbProgress = target
            invalidate()
            return
        }
        thumbAnimator = ValueAnimator.ofFloat(thumbProgress, target).apply {
            duration = if (active) 110L else 180L
            interpolator = if (active) NiagaraMotion.EMPHASIZED_DECELERATE else NiagaraMotion.SPRING_SETTLE
            addUpdateListener {
                thumbProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val d = resources.displayMetrics.density
        val padX = 11f * d
        val usableW = (width - 2f * padX).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                updateFromX(event.x, padX, usableW)
                animateThumb(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                updateFromX(event.x, padX, usableW)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                dragging = false
                updateFromX(event.x, padX, usableW)
                animateThumb(false)
                onDragFinished?.invoke(value)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    animateThumb(false)
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromX(x: Float, padX: Float, usableW: Float) {
        val frac = ((x - padX) / usableW).coerceIn(0f, 1f)
        val next = (minValue + (maxValue - minValue) * frac).roundToInt().coerceIn(minValue, maxValue)
        if (next != value) {
            value = next
            invalidate()
            onValueChanged?.invoke(value)
        }
    }
}

object NiagaraChrome {

    fun dp(ctx: Context, value: Int): Int = ctx.dp(value)

    fun surfaceCardDrawable(ui: UiTheme.Palette, radiusDp: Int = 26, ctx: Context): GradientDrawable {
        val r = dp(ctx, radiusDp).toFloat()
        return GradientDrawable().apply {
            setColor(ui.surface)
            cornerRadius = r
            setStroke(maxOf(1, dp(ctx, 1)), ui.surfaceStroke)
        }
    }

    fun sheetDrawable(ui: UiTheme.Palette, ctx: Context): GradientDrawable {
        val r = dp(ctx, 28).toFloat()
        return GradientDrawable().apply {
            setColor(ui.surface)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke(maxOf(1, dp(ctx, 1)), ui.surfaceStroke)
        }
    }

    fun sectionCardDrawable(ui: UiTheme.Palette, ctx: Context, radiusDp: Int = 20): GradientDrawable {
        val r = dp(ctx, radiusDp).toFloat()
        return GradientDrawable().apply {
            setColor(ui.surfaceElevated)
            cornerRadius = r
            setStroke(maxOf(1, dp(ctx, 1)), ui.surfaceStroke)
        }
    }

    private const val DEFAULT_FOCUS_RING_COLOR = 0xFF6EA8FE.toInt()

    fun ripplePill(
        fillColor: Int,
        rippleColor: Int,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Int = 0,
        focusColor: Int = Color.TRANSPARENT,
        focusStrokeWidthPx: Int = 0,
    ): RippleDrawable {
        val baseShape = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radiusPx
            if (strokeColor != Color.TRANSPARENT && strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
        val resolvedFocusColor = when {
            focusColor != Color.TRANSPARENT -> focusColor
            Color.alpha(rippleColor) > 0 -> Color.argb(
                0xE6,
                Color.red(rippleColor),
                Color.green(rippleColor),
                Color.blue(rippleColor),
            )
            else -> DEFAULT_FOCUS_RING_COLOR
        }
        val resolvedFocusStrokePx = if (focusStrokeWidthPx > 0) {
            focusStrokeWidthPx
        } else {
            val density = runCatching { Resources.getSystem().displayMetrics.density }.getOrDefault(1f)
            (2f * density).roundToInt().coerceAtLeast(2)
        }
        val focusedFill = if (Color.alpha(fillColor) == 0) {
            Color.argb(
                0x22,
                Color.red(resolvedFocusColor),
                Color.green(resolvedFocusColor),
                Color.blue(resolvedFocusColor),
            )
        } else {
            fillColor
        }
        val focusedShape = GradientDrawable().apply {
            setColor(focusedFill)
            cornerRadius = radiusPx
            setStroke(resolvedFocusStrokePx, resolvedFocusColor)
        }
        val content = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focusedShape)
            addState(StateSet.WILD_CARD, baseShape)
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = radiusPx
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun buildDragHandle(ctx: Context, ui: UiTheme.Palette): View = View(ctx).apply {
        background = GradientDrawable().apply {
            setColor(applyAlpha(ui.onSurfaceMuted, 0.42f))
            cornerRadius = dp(ctx, 3).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(ctx, 10)
            bottomMargin = dp(ctx, 6)
        }
    }

    fun buildIconCircleButton(
        ctx: Context,
        kind: NiagaraIcons.Kind,
        ui: UiTheme.Palette,
        sizeDp: Int = 36,
        iconDp: Int = 18,
        onClick: () -> Unit,
    ): FrameLayout {
        val sizePx = dp(ctx, sizeDp)
        val iconPx = dp(ctx, iconDp)
        val btn = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            background = ripplePill(
                fillColor = ui.surfaceChip,
                rippleColor = ui.ripple,
                radiusPx = sizePx / 2f,
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, dp(ctx, 2)),
            )
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            addView(
                ImageView(ctx).apply {
                    setImageDrawable(NiagaraIcons.create(kind, ui.onSurface))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER),
            )
            setOnClickListener { onClick() }
        }
        NiagaraMotion.attachPressScale(btn, 0.92f)
        return btn
    }

    fun buildPillButton(
        ctx: Context,
        label: String,
        ui: UiTheme.Palette,
        primary: Boolean = false,
        danger: Boolean = false,
        icon: NiagaraIcons.Kind? = null,
        onClick: () -> Unit,
    ): LinearLayout {
        val fill = when {
            danger -> ui.dangerContainer
            primary -> ui.accentContainer
            else -> ui.surfaceChip
        }
        val fg = when {
            danger -> ui.danger
            primary -> ui.accent
            else -> ui.onSurface
        }
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            val hPad = dp(ctx, 16)
            val vPad = dp(ctx, 10)
            minimumHeight = dp(ctx, 40)
            setPadding(hPad, vPad, hPad, vPad)
            background = ripplePill(
                fillColor = fill,
                rippleColor = ui.ripple,
                radiusPx = dp(ctx, 999).toFloat(),
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, dp(ctx, 2)),
            )
            if (icon != null) {
                addView(
                    ImageView(ctx).apply {
                        setImageDrawable(NiagaraIcons.create(icon, fg))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply {
                        marginEnd = dp(ctx, 6)
                    },
                )
            }
            addView(
                TextView(ctx).apply {
                    text = label
                    textSize = 13.5f
                    typeface = LauncherFonts.ui(ctx)
                    setTextColor(fg)
                    setSingleLine(true)
                },
            )
            setOnClickListener { onClick() }
        }
        NiagaraMotion.attachPressScale(pill, 0.95f)
        return pill
    }

    fun buildActionRow(
        ctx: Context,
        icon: NiagaraIcons.Kind,
        label: String,
        ui: UiTheme.Palette,
        danger: Boolean = false,
        accented: Boolean = false,
        subtitle: String? = null,
        onClick: () -> Unit,
    ): LinearLayout {
        val fg = when {
            danger -> ui.danger
            accented -> ui.accent
            else -> ui.onSurface
        }
        val badgeBg = when {
            danger -> ui.dangerContainer
            accented -> ui.accentContainer
            else -> ui.surfaceChip
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = dp(ctx, 52)
            setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10))
            background = ripplePill(
                fillColor = Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = dp(ctx, 16).toFloat(),
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, dp(ctx, 2)),
            )
            addView(
                FrameLayout(ctx).apply {
                    background = GradientDrawable().apply {
                        setColor(badgeBg)
                        cornerRadius = dp(ctx, 11).toFloat()
                    }
                    addView(
                        ImageView(ctx).apply {
                            setImageDrawable(NiagaraIcons.create(icon, fg))
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        },
                        FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.CENTER),
                    )
                },
                LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply {
                    marginEnd = dp(ctx, 12)
                },
            )
            addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(ctx).apply {
                            text = label
                            textSize = 15f
                            typeface = LauncherFonts.ui(ctx)
                            setTextColor(fg)
                        },
                    )
                    if (!subtitle.isNullOrBlank()) {
                        addView(
                            TextView(ctx).apply {
                                text = subtitle
                                textSize = 12f
                                typeface = LauncherFonts.ui(ctx)
                                setTextColor(ui.onSurfaceMuted)
                            },
                        )
                    }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            setOnClickListener { onClick() }
        }
        NiagaraMotion.attachPressScale(row, 0.98f)
        return row
    }

    fun buildSectionCard(ctx: Context, ui: UiTheme.Palette, title: String? = null): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = sectionCardDrawable(ui, ctx, 20)
            setPadding(dp(ctx, 6), dp(ctx, 10), dp(ctx, 6), dp(ctx, 10))
            if (!title.isNullOrBlank()) {
                addView(
                    TextView(ctx).apply {
                        text = title
                        textSize = 11.5f
                        letterSpacing = 0.02f
                        typeface = LauncherFonts.ui(ctx)
                        setTextColor(ui.accent)
                        setPadding(dp(ctx, 12), dp(ctx, 2), dp(ctx, 12), dp(ctx, 6))
                    },
                )
            }
        }
    }

    fun buildSearchCapsule(ctx: Context, ui: UiTheme.Palette): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ui.surfaceElevated)
                cornerRadius = dp(ctx, 999).toFloat()
                setStroke(maxOf(1, dp(ctx, 1)), ui.surfaceStroke)
            }
            setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            addView(
                ImageView(ctx).apply {
                    setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.SEARCH, ui.accent))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply {
                    marginEnd = dp(ctx, 10)
                },
            )
        }
    }

    private fun applyAlpha(color: Int, factor: Float): Int =
        Color.argb((Color.alpha(color) * factor).roundToInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
