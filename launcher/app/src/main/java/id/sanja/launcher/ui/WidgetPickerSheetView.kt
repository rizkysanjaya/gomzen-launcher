/*
 * Header Doc:
 * - Purpose: Bottom-sheet AppWidget picker grouped by installed app with live search capsule, tonal cards, async widget preview rendering, and dismiss-safe click guards.
 * - Used by: HomeActivity (opened from WidgetMenuView or SettingsSheetView).
 * - Dependencies: WidgetHostManager, WallpaperTheme, UiTheme, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: WidgetPickerSheetView (Callbacks, isOpen, updateInsets, open, dismiss, applyLiveTheme).
 * - Side effects: Queries installed widget providers and renders preview drawables on a background executor; toggles soft keyboard.
 */
package id.sanja.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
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
import id.sanja.launcher.widget.WidgetHostManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class WidgetPickerSheetView(
    context: Context,
    private val widgetHostManager: WidgetHostManager,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onWidgetSelected(option: WidgetHostManager.WidgetOption)
        fun onDismissed()
    }

    private sealed interface PickerRow {
        data class AppHeader(
            val group: WidgetHostManager.WidgetAppGroup,
            val expanded: Boolean,
        ) : PickerRow

        data class WidgetCard(
            val option: WidgetHostManager.WidgetOption,
        ) : PickerRow
    }

    private val sheet: LinearLayout
    private val dragArea: LinearLayout
    private val dragHandle: View
    private val titleView: TextView
    private var closeBtn: FrameLayout
    private val headerRow: LinearLayout
    private var searchBox: LinearLayout
    private val searchIcon: ImageView
    private val searchInput: EditText
    private var clearBtn: FrameLayout
    private val statusView: TextView
    private val recyclerView: RecyclerView
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loaderExecutor = Executors.newSingleThreadExecutor()
    private val previewExecutor = Executors.newFixedThreadPool(2)
    private val previewCache = ConcurrentHashMap<String, Drawable?>()

    private val expandedPackages = HashSet<String>()
    private var allGroups: List<WidgetHostManager.WidgetAppGroup> = emptyList()
    private var ui: UiTheme.Palette = UiTheme.DARK
    private var topInset = 0
    private var bottomInset = 0
    private var isLoading = false
    private var isDismissing = false

    private val adapter = PickerAdapter()

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }

        val screenH = resources.displayMetrics.heightPixels
        val maxH = (screenH * 0.86f).toInt()
        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(16)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH, Gravity.BOTTOM)
        }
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
            setPadding(context.dp(24), context.dp(6), context.dp(18), context.dp(12))
        }
        titleView = TextView(context).apply {
            setText(R.string.widget_picker_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        closeBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }
        headerRow.addView(titleView)
        headerRow.addView(closeBtn)
        dragArea.addView(headerRow)
        sheet.addView(dragArea)

        NiagaraMotion.attachSheetDragDismiss(this, sheet, dragArea) { dismiss() }

        searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), 0, context.dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(46),
            ).apply {
                marginStart = context.dp(20)
                marginEnd = context.dp(20)
                bottomMargin = context.dp(10)
            }
        }
        searchIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(18), context.dp(18)).apply {
                marginEnd = context.dp(10)
            }
        }
        searchInput = EditText(context).apply {
            setHint(R.string.widget_picker_search_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    clearBtn.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    rebuildRows()
                }
            })
        }
        clearBtn = FrameLayout(context).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(context.dp(32), context.dp(32))
            addView(
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(context.dp(15), context.dp(15), Gravity.CENTER),
            )
            setOnClickListener {
                if (isDismissing) return@setOnClickListener
                searchInput.setText("")
            }
        }
        searchBox.addView(searchIcon)
        searchBox.addView(searchInput)
        searchBox.addView(clearBtn)
        sheet.addView(searchBox)

        statusView = TextView(context).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(24))
        }
        sheet.addView(statusView)

        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@WidgetPickerSheetView.adapter
        }
        sheet.addView(recyclerView)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        setPadding(0, topInset, 0, 0)
        recyclerView.setPadding(0, context.dp(4), 0, bottomInset + context.dp(16))
    }

    fun open(palette: WallpaperTheme.Palette) {
        isDismissing = false
        ui = palette.ui
        applyTheme()
        expandedPackages.clear()
        searchInput.setText("")
        isLoading = true
        allGroups = emptyList()
        rebuildRows()

        visibility = View.VISIBLE
        NiagaraMotion.animateSheetEnter(this, sheet)

        loaderExecutor.execute {
            val loaded = widgetHostManager.loadGroupedWidgets()
            mainHandler.post {
                if (!isOpen) return@post
                allGroups = loaded
                isLoading = false
                rebuildRows()
            }
        }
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
        adapter.notifyDataSetChanged()
    }

    private fun applyTheme() {
        setBackgroundColor(ui.scrim)
        sheet.background = NiagaraChrome.sheetDrawable(ui, context)
        (dragHandle.background as? GradientDrawable)?.setColor(
            Color.argb(110, Color.red(ui.onSurfaceMuted), Color.green(ui.onSurfaceMuted), Color.blue(ui.onSurfaceMuted)),
        )
        titleView.setTextColor(ui.onSurface)

        headerRow.removeView(closeBtn)
        closeBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }
        headerRow.addView(closeBtn)

        searchBox.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(999)
            setColor(ui.surfaceElevated)
            setStroke(maxOf(1, context.dp(1)), ui.surfaceStroke)
        }
        searchIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.SEARCH, ui.accent))
        searchInput.setTextColor(ui.onSurface)
        searchInput.setHintTextColor(ui.onSurfaceMuted)
        clearBtn.background = NiagaraChrome.ripplePill(ui.surfaceChip, ui.ripple, context.dpFloat(16))
        (clearBtn.getChildAt(0) as? ImageView)?.setImageDrawable(
            NiagaraIcons.create(NiagaraIcons.Kind.CLOSE, ui.onSurfaceMuted),
        )
        statusView.setTextColor(ui.onSurfaceMuted)
    }

    private fun rebuildRows() {
        val query = searchInput.text?.toString()?.trim().orEmpty().lowercase()
        val rows = ArrayList<PickerRow>()

        if (isLoading) {
            statusView.setText(R.string.widget_picker_loading)
            statusView.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
            adapter.submit(emptyList())
            return
        }

        if (query.isEmpty()) {
            for (group in allGroups) {
                val expanded = group.packageName in expandedPackages
                rows.add(PickerRow.AppHeader(group, expanded))
                if (expanded) {
                    for (widget in group.widgets) {
                        rows.add(PickerRow.WidgetCard(widget))
                    }
                }
            }
        } else {
            for (group in allGroups) {
                val appMatches = group.appLabel.lowercase().contains(query)
                val matchingWidgets = if (appMatches) {
                    group.widgets
                } else {
                    group.widgets.filter { it.label.lowercase().contains(query) }
                }
                if (matchingWidgets.isNotEmpty()) {
                    rows.add(PickerRow.AppHeader(group, expanded = true))
                    for (widget in matchingWidgets) {
                        rows.add(PickerRow.WidgetCard(widget))
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            statusView.setText(R.string.widget_picker_empty)
            statusView.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            statusView.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
        adapter.submit(rows)
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private inner class PickerAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var items: List<PickerRow> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<PickerRow>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is PickerRow.AppHeader -> TYPE_APP_HEADER
            is PickerRow.WidgetCard -> TYPE_WIDGET_CARD
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                TYPE_APP_HEADER -> createAppHeaderHolder(parent)
                else -> createWidgetCardHolder(parent)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = items[position]) {
                is PickerRow.AppHeader -> (holder as AppHeaderHolder).bind(row)
                is PickerRow.WidgetCard -> (holder as WidgetCardHolder).bind(row.option)
            }
        }
    }

    private inner class AppHeaderHolder(
        val container: LinearLayout,
        val rowView: LinearLayout,
        val iconView: ImageView,
        val titleView: TextView,
        val countView: TextView,
        val chevronView: ImageView,
    ) : RecyclerView.ViewHolder(container) {

        fun bind(row: PickerRow.AppHeader) {
            rowView.background = NiagaraChrome.ripplePill(
                fillColor = if (row.expanded) ui.surfaceElevated else Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
                strokeColor = if (row.expanded) ui.surfaceStroke else Color.TRANSPARENT,
                strokeWidthPx = if (row.expanded) maxOf(1, context.dp(1)) else 0,
            )

            iconView.setImageDrawable(row.group.appIcon)
            titleView.text = row.group.appLabel
            titleView.setTextColor(ui.onSurface)

            val count = row.group.widgets.size
            countView.text = if (count == 1) {
                context.getString(R.string.widget_picker_count_one)
            } else {
                context.getString(R.string.widget_picker_count_fmt, count)
            }
            countView.setTextColor(if (row.expanded) ui.accent else ui.onSurfaceMuted)

            chevronView.setImageDrawable(
                NiagaraIcons.create(
                    if (row.expanded) NiagaraIcons.Kind.CHEVRON_DOWN else NiagaraIcons.Kind.CHEVRON_RIGHT,
                    if (row.expanded) ui.accent else ui.onSurfaceMuted,
                ),
            )

            rowView.setOnClickListener {
                if (isDismissing) return@setOnClickListener
                if (searchInput.text.isNullOrBlank()) {
                    val pkg = row.group.packageName
                    if (pkg in expandedPackages) expandedPackages.remove(pkg) else expandedPackages.add(pkg)
                    rebuildRows()
                }
            }
        }
    }

    private fun createAppHeaderHolder(parent: ViewGroup): AppHeaderHolder {
        val ctx = parent.context
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(14), ctx.dp(3), ctx.dp(14), ctx.dp(3))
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
            setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val icon = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dp(34), ctx.dp(34)).apply {
                marginEnd = ctx.dp(14)
            }
        }
        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val count = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        textCol.addView(title)
        textCol.addView(count)
        val chevron = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(ctx.dp(18), ctx.dp(18))
        }
        row.addView(icon)
        row.addView(textCol)
        row.addView(chevron)
        container.addView(row)
        NiagaraMotion.attachPressScale(row, 0.985f)
        return AppHeaderHolder(container, row, icon, title, count, chevron)
    }

    private inner class WidgetCardHolder(
        val container: LinearLayout,
        val cardBox: LinearLayout,
        val headerRow: LinearLayout,
        val labelView: TextView,
        val dimsView: TextView,
        val previewView: ImageView,
        var boundKey: String = "",
    ) : RecyclerView.ViewHolder(container) {

        fun bind(option: WidgetHostManager.WidgetOption) {
            cardBox.background = NiagaraChrome.ripplePill(
                fillColor = ui.surfaceElevated,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(18),
                strokeColor = ui.surfaceStroke,
                strokeWidthPx = maxOf(1, context.dp(1)),
            )
            labelView.text = option.label
            labelView.setTextColor(ui.onSurface)
            dimsView.text = option.dimensionsText
            dimsView.setTextColor(ui.accent)

            val previewKey = "${option.providerInfo.provider.flattenToShortString()}"
            boundKey = previewKey
            val cached = previewCache[previewKey]
            if (cached != null) {
                previewView.setImageDrawable(cached)
                previewView.visibility = View.VISIBLE
            } else {
                previewView.setImageDrawable(null)
                previewView.visibility = View.INVISIBLE
                previewExecutor.execute {
                    val loaded = widgetHostManager.loadWidgetPreview(option.providerInfo)
                    if (loaded != null) {
                        previewCache[previewKey] = loaded
                    }
                    mainHandler.post {
                        if (boundKey != previewKey) return@post
                        if (loaded != null) {
                            previewView.setImageDrawable(loaded)
                            previewView.visibility = View.VISIBLE
                        } else {
                            previewView.visibility = View.GONE
                        }
                    }
                }
            }

            cardBox.setOnClickListener {
                if (isDismissing) return@setOnClickListener
                callbacks.onWidgetSelected(option)
            }
        }
    }

    private fun createWidgetCardHolder(parent: ViewGroup): WidgetCardHolder {
        val ctx = parent.context
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(24), ctx.dp(4), ctx.dp(20), ctx.dp(8))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val cardBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = ctx.dp(10)
            }
        }
        val labelView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dimsView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = LauncherFonts.ui(context)
            setPadding(ctx.dp(8), 0, 0, 0)
        }
        headerRow.addView(labelView)
        headerRow.addView(dimsView)

        val previewView = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            maxHeight = ctx.dp(120)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        cardBox.addView(headerRow)
        cardBox.addView(previewView)
        container.addView(cardBox)
        NiagaraMotion.attachPressScale(cardBox, 0.98f)
        return WidgetCardHolder(container, cardBox, headerRow, labelView, dimsView, previewView)
    }

    private companion object {
        const val TYPE_APP_HEADER = 0
        const val TYPE_WIDGET_CARD = 1
    }
}
