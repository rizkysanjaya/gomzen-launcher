/*
 * Header Doc:
 * - Purpose: Live Niagara Move Widget overlay (res/tI.xml + res/5s.xml dual drag/reset handle bars) plus compact bottom free-layout pill.
 * - Used by: HomeActivity (opened from WidgetMenuView or SettingsSheetView).
 * - Dependencies: HomeLayoutConfig, WallpaperTheme, Tokens, strings.xml.
 * - Public entries: MoveWidgetOverlayView (Callbacks, isOpen, updateInsets, open, repositionHandles, dismiss).
 * - Side effects: Animates resize handles and floating controls; mutates HomeLayoutConfig callbacks during live drag/slider adjustments.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.model.HomeAlign
import id.sanja.launcher.model.HomeLayoutConfig
import kotlin.math.roundToInt

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class MoveWidgetOverlayView(
    context: Context,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onTopPaddingChanged(topPaddingDp: Int?, liveOnly: Boolean)
        fun onWidgetGapChanged(widgetGapDp: Int, liveOnly: Boolean)
        fun onLayoutChanged(config: HomeLayoutConfig)
        fun onResetAll()
        fun onDismissed()
    }

    private enum class Tab { ALIGN, CLOCK, SPACING, MARGIN }

    private val topHandle: ResizeHandleBar
    private val bottomHandle: ResizeHandleBar
    private val controlsCard: LinearLayout

    private var topInset = 0
    private var bottomInset = 0
    private var hasMediaPlayer = false
    private var currentConfig = HomeLayoutConfig()
    private var currentPalette = WallpaperTheme.DARK_WALLPAPER
    private var activeTab = Tab.ALIGN

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { dismiss() }

        topHandle = ResizeHandleBar(
            context = context,
            moveDesc = context.getString(R.string.move_widget_handle_top_desc),
            minDp = HomeLayoutConfig.MIN_TOP_PADDING_DP,
            maxDp = HomeLayoutConfig.MAX_TOP_PADDING_DP,
            defaultDpProvider = {
                if (hasMediaPlayer) {
                    HomeLayoutConfig.DEFAULT_TOP_PADDING_COMPACT_DP
                } else {
                    HomeLayoutConfig.DEFAULT_TOP_PADDING_DP
                }
            },
            valueDpProvider = { currentConfig.effectiveTopPaddingDp(hasMediaPlayer) },
            onDragDp = { newDp ->
                currentConfig = currentConfig.copy(topPaddingDp = newDp)
                callbacks.onTopPaddingChanged(newDp, liveOnly = true)
            },
            onCommit = {
                callbacks.onTopPaddingChanged(currentConfig.topPaddingDp, liveOnly = false)
            },
            onReset = {
                currentConfig = currentConfig.copy(topPaddingDp = null)
                callbacks.onTopPaddingChanged(null, liveOnly = false)
            },
        )

        bottomHandle = ResizeHandleBar(
            context = context,
            moveDesc = context.getString(R.string.move_widget_handle_bottom_desc),
            minDp = HomeLayoutConfig.MIN_WIDGET_GAP_DP,
            maxDp = HomeLayoutConfig.MAX_WIDGET_GAP_DP,
            defaultDpProvider = { HomeLayoutConfig.DEFAULT_WIDGET_BOTTOM_GAP_DP },
            valueDpProvider = { currentConfig.widgetBottomGapDp },
            onDragDp = { newDp ->
                currentConfig = currentConfig.copy(widgetBottomGapDp = newDp)
                callbacks.onWidgetGapChanged(newDp, liveOnly = true)
            },
            onCommit = {
                callbacks.onWidgetGapChanged(currentConfig.widgetBottomGapDp, liveOnly = false)
            },
            onReset = {
                currentConfig = currentConfig.copy(widgetBottomGapDp = HomeLayoutConfig.DEFAULT_WIDGET_BOTTOM_GAP_DP)
                callbacks.onWidgetGapChanged(HomeLayoutConfig.DEFAULT_WIDGET_BOTTOM_GAP_DP, liveOnly = false)
            },
        )

        val handleH = context.dp(Tokens.RESIZE_HANDLE_HEIGHT_DP)
        addView(topHandle, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, handleH, Gravity.TOP))
        addView(bottomHandle, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, handleH, Gravity.TOP))

        val pillMaxW = (resources.displayMetrics.widthPixels - context.dp(24))
            .coerceAtMost(context.dp(376))
        controlsCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(14)
            layoutParams = LayoutParams(pillMaxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        }
        addView(controlsCard)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        (controlsCard.layoutParams as? LayoutParams)?.let { lp ->
            lp.bottomMargin = bottomInset + context.dp(16)
            controlsCard.layoutParams = lp
        }
    }

    fun open(
        config: HomeLayoutConfig,
        hasMedia: Boolean,
        clockContentHeightPx: Int,
        palette: WallpaperTheme.Palette,
    ) {
        currentConfig = config
        hasMediaPlayer = hasMedia
        currentPalette = palette

        topHandle.applyPalette(palette)
        bottomHandle.applyPalette(palette)
        rebuildControlsCard()

        repositionHandles(
            topPaddingPx = context.dp(config.effectiveTopPaddingDp(hasMedia)),
            clockContentHeightPx = clockContentHeightPx,
            widgetGapPx = context.dp(config.widgetBottomGapDp),
            marginPx = context.dp(config.horizontalMarginDp),
        )

        visibility = View.VISIBLE
        animate().cancel()
        controlsCard.animate().cancel()
        alpha = 0f
        controlsCard.translationY = context.dpFloat(40)

        animate().alpha(1f).setDuration(150L).setInterpolator(DecelerateInterpolator()).start()
        controlsCard.animate().translationY(0f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
        topHandle.playEnterAnimation()
        bottomHandle.playEnterAnimation()
    }

    fun repositionHandles(
        topPaddingPx: Int,
        clockContentHeightPx: Int,
        widgetGapPx: Int,
        marginPx: Int,
    ) {
        val halfH = context.dp(Tokens.RESIZE_HANDLE_HEIGHT_DP) / 2
        val sideMargin = marginPx.coerceAtLeast(context.dp(20))

        val viewH = if (height > 0) height else resources.displayMetrics.heightPixels
        val topY = (topInset + topPaddingPx - halfH)
            .coerceIn(topInset, (viewH - context.dp(200)).coerceAtLeast(topInset))

        val maxBottomY = (viewH - bottomInset - context.dp(160)).coerceAtLeast(topY + context.dp(44))
        val bottomY = (topInset + topPaddingPx + clockContentHeightPx + widgetGapPx - halfH)
            .coerceIn(topY + context.dp(36), maxBottomY)

        (topHandle.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.topMargin != topY || lp.marginStart != sideMargin || lp.marginEnd != sideMargin) {
                lp.topMargin = topY
                lp.marginStart = sideMargin
                lp.marginEnd = sideMargin
                topHandle.layoutParams = lp
            }
        }
        (bottomHandle.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.topMargin != bottomY || lp.marginStart != sideMargin || lp.marginEnd != sideMargin) {
                lp.topMargin = bottomY
                lp.marginStart = sideMargin
                lp.marginEnd = sideMargin
                bottomHandle.layoutParams = lp
            }
        }
    }

    fun dismiss() {
        if (!isOpen) return
        animate().cancel()
        controlsCard.animate().cancel()
        visibility = View.GONE
        callbacks.onDismissed()
    }

    // --------------------------------------------------------- bottom controls

    private fun rebuildControlsCard() {
        val isDark = currentPalette.isDarkWallpaper
        val bg = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val divider = if (isDark) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT

        controlsCard.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(22)
            setColor(bg)
        }
        controlsCard.setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(12))
        controlsCard.removeAllViews()

        // Top row: compact tabs + Reset + Done
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tabs = listOf(
            Tab.ALIGN to context.getString(R.string.move_widget_tab_align),
            Tab.CLOCK to context.getString(R.string.move_widget_tab_clock),
            Tab.SPACING to context.getString(R.string.move_widget_tab_spacing),
            Tab.MARGIN to context.getString(R.string.move_widget_tab_margin),
        )
        for ((tab, title) in tabs) {
            val selected = tab == activeTab
            headerRow.addView(buildTabChip(title, selected, primary, muted, isDark) {
                if (activeTab != tab) {
                    activeTab = tab
                    rebuildControlsCard()
                }
            })
        }
        headerRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })
        headerRow.addView(buildTextButton(context.getString(R.string.action_reset), muted, isDark, bold = false) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            currentConfig = HomeLayoutConfig()
            callbacks.onResetAll()
            rebuildControlsCard()
        })
        headerRow.addView(buildTextButton(context.getString(R.string.move_widget_done), Tokens.ACCENT_BLUE, isDark, bold = true) {
            dismiss()
        })
        controlsCard.addView(headerRow)

        controlsCard.addView(View(context).apply {
            setBackgroundColor(divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                topMargin = context.dp(6)
                bottomMargin = context.dp(8)
            }
        })

        when (activeTab) {
            Tab.ALIGN -> {
                controlsCard.addView(
                    buildAlignRow(
                        label = context.getString(R.string.move_widget_clock_label),
                        selected = currentConfig.clockAlign,
                        allowCenter = true,
                        primary = primary,
                        muted = muted,
                        isDark = isDark,
                    ) { newAlign ->
                        currentConfig = currentConfig.copy(clockAlign = newAlign)
                        callbacks.onLayoutChanged(currentConfig)
                        rebuildControlsCard()
                    },
                )
                controlsCard.addView(
                    buildAlignRow(
                        label = context.getString(R.string.move_widget_apps_label),
                        selected = currentConfig.appsAlign,
                        allowCenter = false,
                        primary = primary,
                        muted = muted,
                        isDark = isDark,
                        topGapDp = 6,
                    ) { newAlign ->
                        currentConfig = currentConfig.copy(appsAlign = newAlign)
                        callbacks.onLayoutChanged(currentConfig)
                        rebuildControlsCard()
                    },
                )
            }

            Tab.CLOCK -> {
                val min = HomeLayoutConfig.MIN_CLOCK_TEXT_DP.toInt()
                val max = HomeLayoutConfig.MAX_CLOCK_TEXT_DP.toInt()
                controlsCard.addView(
                    buildSliderRow(
                        valueDp = currentConfig.clockTextDp.roundToInt().coerceIn(min, max),
                        minDp = min,
                        maxDp = max,
                        primary = primary,
                    ) { newDp ->
                        currentConfig = currentConfig.copy(clockTextDp = newDp.toFloat())
                        callbacks.onLayoutChanged(currentConfig)
                    },
                )
            }

            Tab.SPACING -> {
                controlsCard.addView(
                    buildSliderRow(
                        valueDp = currentConfig.rowHeightDp,
                        minDp = HomeLayoutConfig.MIN_ROW_HEIGHT_DP,
                        maxDp = HomeLayoutConfig.MAX_ROW_HEIGHT_DP,
                        primary = primary,
                    ) { newDp ->
                        currentConfig = currentConfig.copy(rowHeightDp = newDp)
                        callbacks.onLayoutChanged(currentConfig)
                    },
                )
            }

            Tab.MARGIN -> {
                controlsCard.addView(
                    buildSliderRow(
                        valueDp = currentConfig.horizontalMarginDp,
                        minDp = HomeLayoutConfig.MIN_HORIZONTAL_MARGIN_DP,
                        maxDp = HomeLayoutConfig.MAX_HORIZONTAL_MARGIN_DP,
                        primary = primary,
                    ) { newDp ->
                        currentConfig = currentConfig.copy(horizontalMarginDp = newDp)
                        callbacks.onLayoutChanged(currentConfig)
                    },
                )
            }
        }
    }

    private fun buildTabChip(
        label: String,
        selected: Boolean,
        primary: Int,
        muted: Int,
        isDark: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create(if (selected) Tokens.FONT_MEDIUM else Tokens.FONT_REGULAR, Typeface.NORMAL)
        setTextColor(if (selected) Tokens.ACCENT_BLUE else muted)
        gravity = Gravity.CENTER
        background = if (selected) {
            GradientDrawable().apply {
                cornerRadius = context.dpFloat(12)
                setColor(0x246EA8FE)
            }
        } else {
            pillRipple(isDark)
        }
        setPadding(context.dp(9), context.dp(6), context.dp(9), context.dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginEnd = context.dp(2)
        }
        setOnClickListener { onClick() }
    }

    private fun buildTextButton(
        label: String,
        color: Int,
        isDark: Boolean,
        bold: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create(if (bold) Tokens.FONT_MEDIUM else Tokens.FONT_REGULAR, Typeface.NORMAL)
        setTextColor(color)
        gravity = Gravity.CENTER
        background = pillRipple(isDark)
        setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
        setOnClickListener { onClick() }
    }

    private fun buildAlignRow(
        label: String,
        selected: HomeAlign,
        allowCenter: Boolean = true,
        primary: Int,
        muted: Int,
        isDark: Boolean,
        topGapDp: Int = 0,
        onSelect: (HomeAlign) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(topGapDp)
            }
        }
        row.addView(TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(muted)
            layoutParams = LinearLayout.LayoutParams(context.dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
        })

        val choices = buildList {
            add(HomeAlign.START to context.getString(R.string.move_widget_align_left))
            if (allowCenter) {
                add(HomeAlign.CENTER to context.getString(R.string.move_widget_align_center))
            }
            add(HomeAlign.END to context.getString(R.string.move_widget_align_right))
        }
        for ((align, textLabel) in choices) {
            val active = align == selected
            row.addView(TextView(context).apply {
                text = textLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create(if (active) Tokens.FONT_MEDIUM else Tokens.FONT_REGULAR, Typeface.NORMAL)
                setTextColor(if (active) Tokens.ACCENT_BLUE else primary)
                gravity = Gravity.CENTER
                background = if (active) {
                    GradientDrawable().apply {
                        cornerRadius = context.dpFloat(10)
                        setColor(0x246EA8FE)
                    }
                } else {
                    pillRipple(isDark)
                }
                setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = context.dp(4)
                }
                setOnClickListener {
                    if (!active) onSelect(align)
                }
            })
        }
        return row
    }

    private fun buildSliderRow(
        valueDp: Int,
        minDp: Int,
        maxDp: Int,
        primary: Int,
        onChange: (Int) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
        }
        val readout = TextView(context).apply {
            text = "${valueDp}dp"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(context.dp(48), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val seekBar = SeekBar(context).apply {
            max = maxDp - minDp
            progress = (valueDp - minDp).coerceIn(0, maxDp - minDp)
            progressTintList = ColorStateList.valueOf(Tokens.ACCENT_BLUE)
            thumbTintList = ColorStateList.valueOf(Tokens.ACCENT_BLUE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val v = minDp + prog
                    readout.text = "${v}dp"
                    if (fromUser) onChange(v)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        row.addView(seekBar)
        row.addView(readout)
        return row
    }

    private fun pillRipple(isDark: Boolean): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dpFloat(10)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(if (isDark) 0x26FFFFFF else 0x1A000000), null, mask)
    }

    // --------------------------------------------------- Niagara ResizeHandleBar

    private inner class ResizeHandleBar(
        context: Context,
        moveDesc: String,
        private val minDp: Int,
        private val maxDp: Int,
        private val defaultDpProvider: () -> Int,
        private val valueDpProvider: () -> Int,
        private val onDragDp: (Int) -> Unit,
        private val onCommit: () -> Unit,
        private val onReset: () -> Unit,
    ) : FrameLayout(context) {

        private val lineView: View
        private val resetCircle: ImageView
        private val moveCircle: ImageView
        private val resetDrawable = HandleGlyphDrawable(HandleGlyphDrawable.Kind.REPLAY)
        private val moveDrawable = HandleGlyphDrawable(HandleGlyphDrawable.Kind.UNFOLD)

        private var startRawY = 0f
        private var startValueDp = 0
        private var dragging = false
        private var lastValDp = 0

        init {
            clipChildren = false
            clipToPadding = false
            contentDescription = moveDesc

            lineView = View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = context.dpFloat(2)
                    setColor(Tokens.ACCENT_BLUE)
                }
                elevation = context.dpFloat(4)
                layoutParams = LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(Tokens.RESIZE_LINE_HEIGHT_DP),
                    Gravity.CENTER_VERTICAL,
                )
            }

            val circleSize = context.dp(Tokens.RESIZE_CIRCLE_SIZE_DP)
            val iconPad = context.dp(6)

            resetCircle = ImageView(context).apply {
                setImageDrawable(resetDrawable)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = context.getString(R.string.move_widget_reset_handle_desc)
                elevation = context.dpFloat(6)
                setPadding(iconPad, iconPad, iconPad, iconPad)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(circleSize, circleSize).apply {
                    marginEnd = context.dp(Tokens.RESIZE_CIRCLE_GAP_DP)
                }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    animate().rotationBy(-360f).setDuration(300L).setInterpolator(DecelerateInterpolator()).start()
                    onReset()
                }
            }

            moveCircle = ImageView(context).apply {
                setImageDrawable(moveDrawable)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = moveDesc
                elevation = context.dpFloat(6)
                setPadding(iconPad, iconPad, iconPad, iconPad)
                layoutParams = LinearLayout.LayoutParams(circleSize, circleSize)
            }

            val centerPair = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                elevation = context.dpFloat(6)
                clipChildren = false
                clipToPadding = false
                layoutParams = LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                )
                addView(resetCircle)
                addView(moveCircle)
            }

            addView(lineView)
            addView(centerPair)
        }

        fun applyPalette(palette: WallpaperTheme.Palette) {
            val circleColor = if (palette.isDarkWallpaper) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
            fun circleBg() = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(circleColor)
            }
            resetCircle.background = circleBg()
            moveCircle.background = circleBg()
            resetDrawable.setColor(Tokens.ACCENT_BLUE)
            moveDrawable.setColor(Tokens.ACCENT_BLUE)
        }

        fun playEnterAnimation() {
            lineView.animate().cancel()
            resetCircle.animate().cancel()
            moveCircle.animate().cancel()
            lineView.scaleX = 0f
            resetCircle.scaleX = 0f
            resetCircle.scaleY = 0f
            moveCircle.scaleX = 0f
            moveCircle.scaleY = 0f

            val interp = DecelerateInterpolator()
            lineView.animate().scaleX(1f).setDuration(200L).setInterpolator(interp).start()
            resetCircle.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(interp).start()
            moveCircle.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(interp).start()
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val hitReset = isPointInsideView(resetCircle, ev.x, ev.y)
                if (!hitReset) {
                    beginDrag(ev)
                    return true
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!isPointInsideView(resetCircle, ev.x, ev.y)) {
                        beginDrag(ev)
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val deltaDp = ((ev.rawY - startRawY) / resources.displayMetrics.density).roundToInt()
                        val nextDp = (startValueDp + deltaDp).coerceIn(minDp, maxDp)
                        val defDp = defaultDpProvider()
                        if ((lastValDp < defDp && nextDp >= defDp) || (lastValDp > defDp && nextDp <= defDp)) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        if (nextDp != lastValDp) {
                            lastValDp = nextDp
                            onDragDp(nextDp)
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        onCommit()
                        return true
                    }
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun beginDrag(ev: MotionEvent) {
            dragging = true
            startRawY = ev.rawY
            startValueDp = valueDpProvider()
            lastValDp = startValueDp
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        private fun isPointInsideView(child: View, xInRoot: Float, yInRoot: Float): Boolean {
            val parent = child.parent as? View ?: return false
            val cx = parent.left + child.left
            val cy = parent.top + child.top
            val pad = context.dp(6)
            return xInRoot >= cx - pad &&
                xInRoot <= cx + child.width + pad &&
                yInRoot >= cy - pad &&
                yInRoot <= cy + child.height + pad
        }
    }

    private class HandleGlyphDrawable(private val kind: Kind) : Drawable() {
        enum class Kind { UNFOLD, REPLAY }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Tokens.ACCENT_BLUE
        }
        private val path = Path()

        fun setColor(color: Int) {
            paint.color = color
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val s = minOf(b.width(), b.height()).toFloat()
            val u = s / 24f
            paint.strokeWidth = (2.1f * u).coerceAtLeast(1.8f)

            canvas.save()
            canvas.translate(b.left + (b.width() - s) * 0.5f, b.top + (b.height() - s) * 0.5f)
            path.reset()

            when (kind) {
                Kind.UNFOLD -> {
                    // Exact paths from Niagara res/Om1.xml (ic_ip_act_unfold_more)
                    path.moveTo(15f * u, 7.5f * u)
                    path.lineTo(12f * u, 4.5f * u)
                    path.lineTo(9f * u, 7.5f * u)
                    path.moveTo(15f * u, 16.5f * u)
                    path.lineTo(12f * u, 19.5f * u)
                    path.lineTo(9f * u, 16.5f * u)
                }
                Kind.REPLAY -> {
                    // Clean circular replay arrow matching Niagara res/aG1.xml
                    val cx = 12f * u
                    val cy = 13f * u
                    val r = 6.2f * u
                    canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -110f, -265f, false, paint)
                    path.moveTo(11.8f * u, 9.5f * u)
                    path.lineTo(8.5f * u, 6.2f * u)
                    path.lineTo(12.2f * u, 3.0f * u)
                }
            }
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
