/*
 * Header Doc:
 * - Purpose: Live Niagara Move Widget overlay (dual drag/reset handle bars) plus system-themed bottom free-layout pill with stable-height tab content and NiagaraSliderView (align, clock, icon & row spacing, margin).
 * - Used by: HomeActivity (opened from WidgetMenuView or SettingsSheetView).
 * - Dependencies: HomeLayoutConfig, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: MoveWidgetOverlayView (Callbacks, isOpen, updateInsets, open, applyLiveTheme, repositionHandles, dismiss).
 * - Side effects: Animates resize handles and floating controls; requests parent disallow-intercept during drag and emits live-only slider ticks vs commit-on-release callbacks for HomeLayoutConfig persistence.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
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
        fun onLayoutChanged(config: HomeLayoutConfig, liveOnly: Boolean)
        fun onOpenClockStyle()
        fun onOpenAppFont()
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
    private var isDismissing = false

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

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
        isDismissing = false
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
        NiagaraMotion.animateSheetEnter(this, controlsCard)
        topHandle.playEnterAnimation()
        bottomHandle.playEnterAnimation()
    }

    fun applyLiveTheme(palette: WallpaperTheme.Palette) {
        currentPalette = palette
        if (visibility != View.VISIBLE) return
        topHandle.applyPalette(palette)
        bottomHandle.applyPalette(palette)
        rebuildControlsCard()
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
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        NiagaraMotion.animateSheetExit(this, controlsCard) {
            isDismissing = false
            visibility = View.GONE
            callbacks.onDismissed()
        }
    }

    // --------------------------------------------------------- bottom controls

    private fun rebuildControlsCard() {
        val ui = currentPalette.ui
        controlsCard.background = NiagaraChrome.surfaceCardDrawable(ui, 24, context)
        controlsCard.setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(12))
        controlsCard.removeAllViews()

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
            headerRow.addView(buildTabChip(title, selected, ui) {
                if (activeTab != tab) {
                    activeTab = tab
                    rebuildControlsCard()
                }
            })
        }
        headerRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })
        headerRow.addView(
            NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.RESET, ui, 32, 16) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                currentConfig = HomeLayoutConfig()
                callbacks.onResetAll()
                rebuildControlsCard()
            }.apply {
                contentDescription = context.getString(R.string.action_reset)
                layoutParams = LinearLayout.LayoutParams(context.dp(32), context.dp(32)).apply {
                    marginEnd = context.dp(6)
                }
            },
        )
        headerRow.addView(
            NiagaraChrome.buildPillButton(
                ctx = context,
                label = context.getString(R.string.move_widget_done),
                ui = ui,
                primary = true,
            ) {
                dismiss()
            }.apply {
                setPadding(context.dp(12), context.dp(6), context.dp(12), context.dp(6))
            },
        )
        controlsCard.addView(headerRow)

        controlsCard.addView(View(context).apply {
            setBackgroundColor(ui.divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                topMargin = context.dp(8)
                bottomMargin = context.dp(8)
            }
        })

        val tabContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(106)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        controlsCard.addView(tabContent)

        when (activeTab) {
            Tab.ALIGN -> {
                tabContent.addView(
                    buildAlignRow(
                        label = context.getString(R.string.move_widget_clock_label),
                        selected = currentConfig.clockAlign,
                        allowCenter = true,
                        ui = ui,
                    ) { newAlign ->
                        currentConfig = currentConfig.copy(clockAlign = newAlign)
                        callbacks.onLayoutChanged(currentConfig, liveOnly = false)
                        rebuildControlsCard()
                    },
                )
                tabContent.addView(
                    buildAlignRow(
                        label = context.getString(R.string.move_widget_apps_label),
                        selected = currentConfig.appsAlign,
                        allowCenter = false,
                        ui = ui,
                        topGapDp = 6,
                    ) { newAlign ->
                        currentConfig = currentConfig.copy(appsAlign = newAlign)
                        callbacks.onLayoutChanged(currentConfig, liveOnly = false)
                        rebuildControlsCard()
                    },
                )
                tabContent.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.settings_app_font),
                        ui = ui,
                        icon = NiagaraIcons.Kind.FONT,
                    ) {
                        dismiss()
                        callbacks.onOpenAppFont()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = context.dp(8)
                        }
                    },
                )
            }

            Tab.CLOCK -> {
                val min = HomeLayoutConfig.MIN_CLOCK_TEXT_DP.toInt()
                val max = HomeLayoutConfig.MAX_CLOCK_TEXT_DP.toInt()
                tabContent.addView(
                    buildSliderRow(
                        valueDp = currentConfig.clockTextDp.roundToInt().coerceIn(min, max),
                        minDp = min,
                        maxDp = max,
                        ui = ui,
                    ) { newDp, liveOnly ->
                        currentConfig = currentConfig.copy(clockTextDp = newDp.toFloat())
                        callbacks.onLayoutChanged(currentConfig, liveOnly = liveOnly)
                    },
                )
                tabContent.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.settings_clock_style),
                        ui = ui,
                        icon = NiagaraIcons.Kind.CLOCK,
                    ) {
                        dismiss()
                        callbacks.onOpenClockStyle()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = context.dp(8)
                        }
                    },
                )
            }

            Tab.SPACING -> {
                tabContent.addView(
                    buildSliderRow(
                        label = context.getString(R.string.move_widget_icons_label),
                        valueDp = currentConfig.iconSizeDp,
                        minDp = HomeLayoutConfig.MIN_ICON_SIZE_DP,
                        maxDp = HomeLayoutConfig.MAX_ICON_SIZE_DP,
                        ui = ui,
                    ) { newDp, liveOnly ->
                        currentConfig = currentConfig.copy(iconSizeDp = newDp)
                        callbacks.onLayoutChanged(currentConfig, liveOnly = liveOnly)
                    },
                )
                tabContent.addView(
                    buildSliderRow(
                        label = context.getString(R.string.move_widget_rows_label),
                        valueDp = currentConfig.rowHeightDp,
                        minDp = HomeLayoutConfig.MIN_ROW_HEIGHT_DP,
                        maxDp = HomeLayoutConfig.MAX_ROW_HEIGHT_DP,
                        ui = ui,
                        topGapDp = 4,
                    ) { newDp, liveOnly ->
                        currentConfig = currentConfig.copy(rowHeightDp = newDp)
                        callbacks.onLayoutChanged(currentConfig, liveOnly = liveOnly)
                    },
                )
            }

            Tab.MARGIN -> {
                tabContent.addView(
                    buildSliderRow(
                        valueDp = currentConfig.horizontalMarginDp,
                        minDp = HomeLayoutConfig.MIN_HORIZONTAL_MARGIN_DP,
                        maxDp = HomeLayoutConfig.MAX_HORIZONTAL_MARGIN_DP,
                        ui = ui,
                    ) { newDp, liveOnly ->
                        currentConfig = currentConfig.copy(horizontalMarginDp = newDp)
                        callbacks.onLayoutChanged(currentConfig, liveOnly = liveOnly)
                    },
                )
            }
        }
    }

    private fun buildTabChip(
        label: String,
        selected: Boolean,
        ui: UiTheme.Palette,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = LauncherFonts.ui(context)
        setTextColor(if (selected) ui.accent else ui.onSurfaceMuted)
        gravity = Gravity.CENTER
        background = NiagaraChrome.ripplePill(
            fillColor = if (selected) ui.accentContainer else Color.TRANSPARENT,
            rippleColor = ui.ripple,
            radiusPx = context.dpFloat(999),
        )
        setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginEnd = context.dp(2)
        }
        setOnClickListener { onClick() }
        NiagaraMotion.attachPressScale(this, 0.95f)
    }

    private fun buildAlignRow(
        label: String,
        selected: HomeAlign,
        allowCenter: Boolean = true,
        ui: UiTheme.Palette,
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
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurfaceMuted)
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
                typeface = LauncherFonts.ui(context)
                setTextColor(if (active) ui.accent else ui.onSurface)
                gravity = Gravity.CENTER
                background = NiagaraChrome.ripplePill(
                    fillColor = if (active) ui.accentContainer else ui.surfaceElevated,
                    rippleColor = ui.ripple,
                    radiusPx = context.dpFloat(999),
                    strokeColor = if (active) Color.TRANSPARENT else ui.surfaceStroke,
                    strokeWidthPx = if (active) 0 else maxOf(1, context.dp(1)),
                )
                setPadding(context.dp(10), context.dp(7), context.dp(10), context.dp(7))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = context.dp(4)
                }
                setOnClickListener {
                    if (!active) onSelect(align)
                }
                NiagaraMotion.attachPressScale(this, 0.96f)
            })
        }
        return row
    }

    private fun buildSliderRow(
        valueDp: Int,
        minDp: Int,
        maxDp: Int,
        ui: UiTheme.Palette,
        label: String? = null,
        topGapDp: Int = 0,
        onChange: (Int, Boolean) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (topGapDp > 0) topMargin = context.dp(topGapDp)
            }
            setPadding(context.dp(4), context.dp(2), context.dp(4), context.dp(2))
        }
        if (label != null) {
            row.addView(
                TextView(context).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    layoutParams = LinearLayout.LayoutParams(context.dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
                },
            )
        }
        val readout = TextView(context).apply {
            text = "${valueDp}dp"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.accent)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(context.dp(50), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val slider = NiagaraSliderView(context).apply {
            applyTheme(ui)
            setRange(minDp, maxDp, valueDp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            onValueChanged = { v ->
                readout.text = "${v}dp"
                onChange(v, true)
            }
            onDragFinished = { v ->
                readout.text = "${v}dp"
                onChange(v, false)
            }
        }
        row.addView(slider)
        row.addView(readout)
        return row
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
                    animate().rotationBy(-360f).setDuration(300L).setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE).start()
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
            val ui = palette.ui
            (lineView.background as? GradientDrawable)?.setColor(ui.accent)
            fun circleBg() = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ui.surfaceElevated)
                setStroke(maxOf(1, context.dp(1)), ui.surfaceStroke)
            }
            resetCircle.background = circleBg()
            moveCircle.background = circleBg()
            resetDrawable.setColor(ui.accent)
            moveDrawable.setColor(ui.accent)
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

            lineView.animate().scaleX(1f).setDuration(220L).setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE).start()
            resetCircle.animate().scaleX(1f).scaleY(1f).setDuration(260L).setInterpolator(NiagaraMotion.SPRING_SETTLE).start()
            moveCircle.animate().scaleX(1f).scaleY(1f).setDuration(260L).setInterpolator(NiagaraMotion.SPRING_SETTLE).start()
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val hitReset = isPointInsideView(resetCircle, ev.x, ev.y)
                if (!hitReset) {
                    if (!dragging) {
                        beginDrag(ev)
                    }
                    return true
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!isPointInsideView(resetCircle, ev.x, ev.y)) {
                        if (!dragging) {
                            beginDrag(ev)
                        }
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
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        dragging = false
                        onCommit()
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        if (lastValDp != startValueDp) {
                            lastValDp = startValueDp
                            onDragDp(startValueDp)
                        }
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
            parent?.requestDisallowInterceptTouchEvent(true)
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
                    path.moveTo(15f * u, 7.5f * u)
                    path.lineTo(12f * u, 4.5f * u)
                    path.lineTo(9f * u, 7.5f * u)
                    path.moveTo(15f * u, 16.5f * u)
                    path.lineTo(12f * u, 19.5f * u)
                    path.lineTo(9f * u, 16.5f * u)
                }
                Kind.REPLAY -> {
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
