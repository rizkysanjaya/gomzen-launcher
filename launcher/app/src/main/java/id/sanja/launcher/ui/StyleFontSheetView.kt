/*
 * Header Doc:
 * - Purpose: Interactive Niagara tonal bottom sheet for customizing Clock Style (Inline/Stacked, 12h/24h, size, clock/date/weather font) and App Names Font from staged project fonts, with TalkBack labels.
 * - Used by: HomeActivity (opened from SettingsSheetView, MoveWidgetOverlayView, or WidgetMenuView).
 * - Dependencies: LauncherFonts, ClockView, WeatherIconDrawable, HomeLayoutConfig, ClockStyle, HomeAlign, AppRepository, IconLoader, WallpaperTheme, UiTheme, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: StyleFontSheetView (Mode, Callbacks, isOpen, updateViewportSize, updateInsets, openClockStyle, openAppFont, applyLiveTheme, dismiss).
 * - Side effects: Animates sheet visibility, decodes font preview rows asynchronously via LauncherFonts.resolveAsync, clamps decorative font preview widths so font names remain readable, scrolls font list to active selection on open, toggles soft keyboard, sets accessibility descriptions on close/clear/slider controls, and triggers live/commit layout, clock, and app-font callbacks and haptics.
 */
package id.sanja.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.model.ClockStyle
import id.sanja.launcher.model.HomeAlign
import id.sanja.launcher.model.HomeLayoutConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class StyleFontSheetView(
    context: Context,
    private val iconLoader: IconLoader,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    enum class Mode {
        CLOCK_STYLE,
        APP_FONT,
    }

    interface Callbacks {
        fun onClockFontSelected(fontId: String)
        fun onClockStyleChanged(style: ClockStyle)
        fun onClock24HourChanged(use24Hour: Boolean)
        fun onClockSizeChanged(sizeDp: Float, liveOnly: Boolean)
        fun onResetClockStyle()
        fun onAppFontSelected(fontId: String)
        fun onResetAppFont()
        fun onDismissed()
    }

    private val sheet: LinearLayout
    private val dragArea: LinearLayout
    private val dragHandle: View
    private val headerRow: LinearLayout
    private val titleView: TextView
    private var resetBtn: FrameLayout
    private var closeBtn: FrameLayout
    private val previewContainer: LinearLayout
    private val searchBox: LinearLayout
    private val searchIcon: ImageView
    private val searchInput: EditText
    private val clearBtn: FrameLayout
    private val emptyView: TextView
    private val recyclerView: RecyclerView

    private var mode: Mode = Mode.CLOCK_STYLE
    private var ui: UiTheme.Palette = UiTheme.DARK
    private var allOptions: List<LauncherFonts.FontOption> = emptyList()
    private var selectedFontId: String = LauncherFonts.DEFAULT_FONT_ID
    private var clockStyle: ClockStyle = ClockStyle.INLINE
    private var use24Hour: Boolean = false
    private var clockSizeDp: Float = HomeLayoutConfig.DEFAULT_CLOCK_TEXT_DP
    private var showWeatherPreview: Boolean = true
    private var weatherPreviewCode: Int = 2
    private var weatherPreviewIsDay: Boolean = true
    private var weatherPreviewTemp: String = "24°"
    private var appIconSizeDp: Int = HomeLayoutConfig.DEFAULT_ICON_SIZE_DP
    private var previewApps: List<AppRepository.InstalledApp> = emptyList()

    private var topInset = 0
    private var bottomInset = 0
    private var isDismissing = false
    private var suppressSearchFilter = false

    private val adapter = FontListAdapter()

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }

        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(16)
        }
        updateViewportSize()
        addView(sheet)

        dragArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        dragHandle = NiagaraChrome.buildDragHandle(context, ui)
        dragArea.addView(dragHandle)

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(24), context.dp(6), context.dp(18), context.dp(10))
        }
        titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        resetBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.RESET, ui, 34, 16) {
            onResetClicked()
        }
        closeBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
        }
        headerRow.addView(titleView)
        headerRow.addView(resetBtn)
        headerRow.addView(closeBtn)
        dragArea.addView(headerRow)
        sheet.addView(dragArea)

        NiagaraMotion.attachSheetDragDismiss(this, sheet, dragArea) { dismiss() }

        previewContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = context.dp(20)
                marginEnd = context.dp(20)
                bottomMargin = context.dp(10)
            }
        }
        sheet.addView(previewContainer)

        searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), 0, context.dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(44),
            ).apply {
                marginStart = context.dp(20)
                marginEnd = context.dp(20)
                bottomMargin = context.dp(8)
            }
        }
        searchIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(18), context.dp(18)).apply {
                marginEnd = context.dp(10)
            }
        }
        searchInput = EditText(context).apply {
            setHint(R.string.font_picker_search_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    clearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    if (!suppressSearchFilter) {
                        filterFonts()
                    }
                }
            })
        }
        clearBtn = FrameLayout(context).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.action_clear_search_desc)
            layoutParams = LinearLayout.LayoutParams(context.dp(30), context.dp(30))
            addView(
                ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
                FrameLayout.LayoutParams(context.dp(14), context.dp(14), Gravity.CENTER),
            )
            setOnClickListener { searchInput.setText("") }
        }
        searchBox.addView(searchIcon)
        searchBox.addView(searchInput)
        searchBox.addView(clearBtn)
        sheet.addView(searchBox)

        emptyView = TextView(context).apply {
            setText(R.string.font_picker_empty)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(24))
        }
        sheet.addView(emptyView)

        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            setPadding(0, context.dp(6), 0, context.dp(16))
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@StyleFontSheetView.adapter
        }
        sheet.addView(recyclerView)
    }

    fun updateViewportSize() {
        val dm = resources.displayMetrics
        val targetW = if (dm.widthPixels > context.dp(560)) {
            context.dp(540)
        } else {
            ViewGroup.LayoutParams.MATCH_PARENT
        }
        val targetH = (dm.heightPixels * 0.88f).toInt()
        val targetGravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        val lp = sheet.layoutParams as? LayoutParams
        if (lp == null) {
            sheet.layoutParams = LayoutParams(targetW, targetH, targetGravity)
        } else if (lp.width != targetW || lp.height != targetH || lp.gravity != targetGravity) {
            lp.width = targetW
            lp.height = targetH
            lp.gravity = targetGravity
            sheet.layoutParams = lp
        }
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        setPadding(0, topInset, 0, 0)
        recyclerView.setPadding(0, context.dp(6), 0, bottomInset + context.dp(16))
    }

    fun openClockStyle(
        currentFontId: String,
        currentStyle: ClockStyle,
        current24Hour: Boolean,
        currentSizeDp: Float,
        showWeather: Boolean = true,
        weatherCode: Int = 2,
        weatherIsDay: Boolean = true,
        weatherTempText: String = "24°",
        palette: WallpaperTheme.Palette,
    ) {
        mode = Mode.CLOCK_STYLE
        selectedFontId = currentFontId.ifBlank { LauncherFonts.DEFAULT_FONT_ID }
        clockStyle = currentStyle
        use24Hour = current24Hour
        clockSizeDp = currentSizeDp
        showWeatherPreview = showWeather
        weatherPreviewCode = weatherCode
        weatherPreviewIsDay = weatherIsDay
        weatherPreviewTemp = weatherTempText
        openInternal(palette)
    }

    fun openAppFont(
        currentFontId: String,
        sampleApps: List<AppRepository.InstalledApp>,
        currentIconSizeDp: Int = HomeLayoutConfig.DEFAULT_ICON_SIZE_DP,
        palette: WallpaperTheme.Palette,
    ) {
        mode = Mode.APP_FONT
        selectedFontId = currentFontId.ifBlank { LauncherFonts.DEFAULT_FONT_ID }
        appIconSizeDp = currentIconSizeDp.coerceIn(HomeLayoutConfig.MIN_ICON_SIZE_DP, HomeLayoutConfig.MAX_ICON_SIZE_DP)
        previewApps = sampleApps.take(2)
        openInternal(palette)
    }

    private fun openInternal(palette: WallpaperTheme.Palette) {
        updateViewportSize()
        isDismissing = false
        ui = palette.ui
        allOptions = LauncherFonts.allFonts(context)
        suppressSearchFilter = true
        searchInput.setText("")
        suppressSearchFilter = false
        applyTheme()
        rebuildPreview()
        filterFonts()

        val selectedIdx = allOptions.indexOfFirst { it.id == selectedFontId }
        if (selectedIdx >= 0) {
            recyclerView.post {
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return@post
                val offset = if (selectedIdx == 0) 0 else (recyclerView.height / 3).coerceAtLeast(context.dp(16))
                lm.scrollToPositionWithOffset(selectedIdx, offset)
            }
        }

        visibility = View.VISIBLE
        NiagaraMotion.animateSheetEnter(this, sheet)
    }

    fun dismiss() {
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        hideKeyboard()
        NiagaraMotion.animateSheetExit(this, sheet) {
            isDismissing = false
            visibility = View.GONE
            callbacks.onDismissed()
        }
    }

    fun applyLiveTheme(palette: WallpaperTheme.Palette) {
        if (visibility != View.VISIBLE) return
        ui = palette.ui
        applyTheme()
        rebuildPreview()
        adapter.notifyDataSetChanged()
    }

    private fun onResetClicked() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        selectedFontId = LauncherFonts.DEFAULT_FONT_ID
        if (mode == Mode.CLOCK_STYLE) {
            clockStyle = ClockStyle.INLINE
            clockSizeDp = HomeLayoutConfig.DEFAULT_CLOCK_TEXT_DP
            callbacks.onResetClockStyle()
        } else {
            callbacks.onResetAppFont()
        }
        rebuildPreview()
        adapter.notifyDataSetChanged()
    }

    private fun applyTheme() {
        setBackgroundColor(ui.scrim)
        sheet.background = NiagaraChrome.sheetDrawable(ui, context)
        (dragHandle.background as? GradientDrawable)?.setColor(
            Color.argb(110, Color.red(ui.onSurfaceMuted), Color.green(ui.onSurfaceMuted), Color.blue(ui.onSurfaceMuted)),
        )
        titleView.setText(
            if (mode == Mode.CLOCK_STYLE) R.string.settings_clock_style else R.string.settings_app_font,
        )
        titleView.setTextColor(ui.onSurface)

        headerRow.removeView(resetBtn)
        headerRow.removeView(closeBtn)
        resetBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.RESET, ui, 34, 16) {
            onResetClicked()
        }.apply {
            contentDescription = context.getString(R.string.action_reset)
            layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                marginEnd = context.dp(8)
            }
        }
        closeBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
        }
        headerRow.addView(resetBtn)
        headerRow.addView(closeBtn)

        searchBox.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(999)
            setColor(ui.surfaceElevated)
            setStroke(maxOf(1, context.dp(1)), ui.surfaceStroke)
        }
        searchIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.SEARCH, ui.accent))
        searchInput.setTextColor(ui.onSurface)
        searchInput.setHintTextColor(ui.onSurfaceMuted)
        clearBtn.background = NiagaraChrome.ripplePill(ui.surfaceChip, ui.ripple, context.dpFloat(15))
        (clearBtn.getChildAt(0) as? ImageView)?.setImageDrawable(
            NiagaraIcons.create(NiagaraIcons.Kind.CLOSE, ui.onSurfaceMuted),
        )
        emptyView.setTextColor(ui.onSurfaceMuted)
    }

    private fun rebuildPreview() {
        previewContainer.removeAllViews()
        val card = NiagaraChrome.buildSectionCard(context, ui, null).apply {
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(12))
        }

        if (mode == Mode.CLOCK_STYLE) {
            val now = Date()
            val timeStr = SimpleDateFormat(if (use24Hour) "HH:mm" else "h:mm", Locale.getDefault()).format(now)
            val dateStr = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
            val clockTf = LauncherFonts.resolve(context, selectedFontId)

            val previewClock = ClockView(context).apply {
                setClockTypeface(clockTf)
                setClockStyle(clockStyle, HomeAlign.CENTER)
                val previewSize = if (clockStyle == ClockStyle.STACKED) {
                    (clockSizeDp * 0.72f).coerceIn(28f, 44f)
                } else {
                    (clockSizeDp * 0.85f).coerceIn(32f, 52f)
                }
                setTextSizeDp(previewSize)
                setTime(timeStr)
                applySolidColor(ui.onSurface)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val previewMetaRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = context.dp(2)
                    bottomMargin = context.dp(12)
                }
            }
            val previewDate = TextView(context).apply {
                text = dateStr
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = clockTf
                includeFontPadding = true
                setTextColor(ui.onSurfaceMuted)
                gravity = Gravity.CENTER
            }
            previewMetaRow.addView(previewDate)
            if (showWeatherPreview) {
                val previewWeatherIcon = ImageView(context).apply {
                    setImageDrawable(
                        WeatherIconDrawable().apply {
                            update(weatherPreviewCode, weatherPreviewIsDay, ui.onSurfaceMuted)
                        },
                    )
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(context.dp(15), context.dp(15)).apply {
                        marginStart = context.dp(10)
                    }
                }
                val previewWeatherText = TextView(context).apply {
                    text = weatherPreviewTemp
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = clockTf
                    includeFontPadding = true
                    setTextColor(ui.onSurfaceMuted)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = context.dp(4)
                    }
                }
                previewMetaRow.addView(previewWeatherIcon)
                previewMetaRow.addView(previewWeatherText)
            }
            card.addView(previewClock)
            card.addView(previewMetaRow)

            // Style & Hour format pill toggles
            val toggleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = context.dp(8)
                }
            }
            toggleRow.addView(segmentChip(context.getString(R.string.clock_style_inline), clockStyle == ClockStyle.INLINE) {
                if (clockStyle != ClockStyle.INLINE) {
                    clockStyle = ClockStyle.INLINE
                    callbacks.onClockStyleChanged(ClockStyle.INLINE)
                    rebuildPreview()
                }
            })
            toggleRow.addView(segmentChip(context.getString(R.string.clock_style_stacked), clockStyle == ClockStyle.STACKED) {
                if (clockStyle != ClockStyle.STACKED) {
                    clockStyle = ClockStyle.STACKED
                    callbacks.onClockStyleChanged(ClockStyle.STACKED)
                    rebuildPreview()
                }
            })
            toggleRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(context.dp(8), 1)
            })
            toggleRow.addView(segmentChip(context.getString(R.string.clock_style_12h), !use24Hour) {
                if (use24Hour) {
                    use24Hour = false
                    callbacks.onClock24HourChanged(false)
                    rebuildPreview()
                }
            })
            toggleRow.addView(segmentChip(context.getString(R.string.clock_style_24h), use24Hour) {
                if (!use24Hour) {
                    use24Hour = true
                    callbacks.onClock24HourChanged(true)
                    rebuildPreview()
                }
            })
            card.addView(toggleRow)

            // Size slider
            val sliderRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val sizeLabel = TextView(context).apply {
                setText(R.string.clock_style_size)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurfaceMuted)
                layoutParams = LinearLayout.LayoutParams(context.dp(36), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val sizeValue = TextView(context).apply {
                text = "${clockSizeDp.roundToInt()}dp"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.accent)
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(context.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val slider = NiagaraSliderView(context).apply {
                contentDescription = context.getString(R.string.clock_style_size)
                applyTheme(ui)
                setRange(
                    HomeLayoutConfig.MIN_CLOCK_TEXT_DP.toInt(),
                    HomeLayoutConfig.MAX_CLOCK_TEXT_DP.toInt(),
                    clockSizeDp.roundToInt(),
                )
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                onValueChanged = { v ->
                    clockSizeDp = v.toFloat()
                    sizeValue.text = "${v}dp"
                    previewClock.setTextSizeDp(
                        if (clockStyle == ClockStyle.STACKED) {
                            (clockSizeDp * 0.72f).coerceIn(28f, 44f)
                        } else {
                            (clockSizeDp * 0.85f).coerceIn(32f, 52f)
                        },
                    )
                    callbacks.onClockSizeChanged(clockSizeDp, liveOnly = true)
                }
                onDragFinished = { v ->
                    clockSizeDp = v.toFloat()
                    callbacks.onClockSizeChanged(clockSizeDp, liveOnly = false)
                }
            }
            sliderRow.addView(sizeLabel)
            sliderRow.addView(slider)
            sliderRow.addView(sizeValue)
            card.addView(sliderRow)
        } else {
            val tf = LauncherFonts.resolve(context, selectedFontId)
            val samples = if (previewApps.isNotEmpty()) {
                previewApps.map { it.label to iconLoader.iconFor(it) }
            } else {
                listOf("Phone" to null, "Messages" to null)
            }
            samples.forEachIndexed { idx, (label, drawable) ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
                    if (idx > 0) {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = context.dp(2)
                        }
                    }
                }
                if (drawable != null) {
                    val previewIconDp = (appIconSizeDp * 0.8f).roundToInt().coerceIn(22, 52)
                    row.addView(
                        ImageView(context).apply {
                            setImageDrawable(drawable)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = LinearLayout.LayoutParams(context.dp(previewIconDp), context.dp(previewIconDp)).apply {
                                marginEnd = context.dp(14)
                            }
                        },
                    )
                }
                row.addView(
                    TextView(context).apply {
                        text = label
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                        typeface = tf
                        setTextColor(ui.onSurface)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                )
                card.addView(row)
            }
        }

        previewContainer.addView(card)
    }

    private fun segmentChip(label: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = LauncherFonts.ui(context)
        setTextColor(if (selected) ui.accent else ui.onSurfaceMuted)
        gravity = Gravity.CENTER
        background = NiagaraChrome.ripplePill(
            fillColor = if (selected) ui.accentContainer else ui.surfaceChip,
            rippleColor = ui.ripple,
            radiusPx = context.dpFloat(999),
        )
        setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = context.dp(4)
        }
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick()
        }
        NiagaraMotion.attachPressScale(this, 0.95f)
    }

    private fun filterFonts() {
        val q = searchInput.text?.toString()?.trim().orEmpty().lowercase()
        val filtered = if (q.isEmpty()) {
            allOptions
        } else {
            allOptions.filter { it.label.lowercase().contains(q) }
        }
        if (filtered.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            emptyView.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
        adapter.submit(filtered)
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private inner class FontListAdapter : RecyclerView.Adapter<FontRowHolder>() {
        private var items: List<LauncherFonts.FontOption> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<LauncherFonts.FontOption>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FontRowHolder {
            val ctx = parent.context
            val container = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.dp(16), ctx.dp(3), ctx.dp(16), ctx.dp(3))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                minimumHeight = ctx.dp(54)
                setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            val nameTv = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = LauncherFonts.ui(ctx)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minWidth = ctx.dp(110)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ctx.dp(10)
                }
            }
            val sampleTv = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.END
                maxWidth = (ctx.resources.displayMetrics.widthPixels.coerceAtMost(ctx.dp(540)) * 0.40f).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = ctx.dp(10)
                }
            }
            val checkIv = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(ctx.dp(18), ctx.dp(18))
            }
            row.addView(nameTv)
            row.addView(sampleTv)
            row.addView(checkIv)
            container.addView(row)
            NiagaraMotion.attachPressScale(row, 0.985f)
            return FontRowHolder(container, row, nameTv, sampleTv, checkIv)
        }

        override fun onBindViewHolder(holder: FontRowHolder, position: Int) {
            val opt = items[position]
            val selected = opt.id == selectedFontId
            holder.boundFontId = opt.id

            holder.row.background = NiagaraChrome.ripplePill(
                fillColor = if (selected) ui.accentContainer else ui.surfaceElevated,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
                strokeColor = if (selected) Color.TRANSPARENT else ui.surfaceStroke,
                strokeWidthPx = if (selected) 0 else maxOf(1, context.dp(1)),
            )
            holder.nameView.minWidth = context.dp(110)
            holder.nameView.text = opt.label
            holder.nameView.setTextColor(if (selected) ui.accent else ui.onSurface)

            holder.sampleView.maxWidth = (context.resources.displayMetrics.widthPixels.coerceAtMost(context.dp(540)) * 0.40f).toInt()
            holder.sampleView.text = if (mode == Mode.CLOCK_STYLE) "12:45" else "Messages"
            holder.sampleView.typeface = LauncherFonts.ui(context)
            holder.sampleView.setTextColor(if (selected) ui.accent else ui.onSurfaceMuted)
            LauncherFonts.resolveAsync(context, opt.id) { tf ->
                if (holder.boundFontId == opt.id) {
                    holder.sampleView.typeface = tf
                }
            }

            if (selected) {
                holder.checkView.visibility = View.VISIBLE
                holder.checkView.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CHECK, ui.accent))
            } else {
                holder.checkView.visibility = View.GONE
            }

            holder.row.setOnClickListener {
                if (selectedFontId != opt.id) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    selectedFontId = opt.id
                    if (mode == Mode.CLOCK_STYLE) {
                        callbacks.onClockFontSelected(opt.id)
                    } else {
                        callbacks.onAppFontSelected(opt.id)
                    }
                    rebuildPreview()
                    notifyDataSetChanged()
                }
            }
        }
    }

    private class FontRowHolder(
        val container: LinearLayout,
        val row: LinearLayout,
        val nameView: TextView,
        val sampleView: TextView,
        val checkView: ImageView,
        var boundFontId: String = "",
    ) : RecyclerView.ViewHolder(container)
}
