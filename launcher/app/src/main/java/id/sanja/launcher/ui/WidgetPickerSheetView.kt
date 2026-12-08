/*
 * Header Doc:
 * - Purpose: Bottom-sheet AppWidget picker grouped by installed app with live search filtering and async widget preview rendering.
 * - Used by: HomeActivity (opened from WidgetMenuView or SettingsSheetView).
 * - Dependencies: WidgetHostManager, WallpaperTheme, Tokens, strings.xml.
 * - Public entries: WidgetPickerSheetView (Callbacks, isOpen, updateInsets, open, dismiss).
 * - Side effects: Queries installed widget providers and renders preview drawables on a background executor; toggles soft keyboard.
 */
package id.sanja.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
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
    private val titleView: TextView
    private val searchBox: LinearLayout
    private val searchInput: EditText
    private val clearBtn: TextView
    private val statusView: TextView
    private val recyclerView: RecyclerView
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loaderExecutor = Executors.newSingleThreadExecutor()
    private val previewExecutor = Executors.newFixedThreadPool(2)
    private val previewCache = ConcurrentHashMap<String, Drawable?>()

    private val expandedPackages = HashSet<String>()
    private var allGroups: List<WidgetHostManager.WidgetAppGroup> = emptyList()
    private var isDarkSurface: Boolean = true
    private var topInset = 0
    private var bottomInset = 0
    private var isLoading = false

    private val adapter = PickerAdapter()

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Tokens.scrim(150))
        setOnClickListener { dismiss() }

        val screenH = resources.displayMetrics.heightPixels
        val maxH = (screenH * 0.85f).toInt()
        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(16)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH, Gravity.BOTTOM)
        }
        addView(sheet)

        titleView = TextView(context).apply {
            setText(R.string.widget_picker_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setPadding(context.dp(24), context.dp(20), context.dp(24), context.dp(12))
        }
        sheet.addView(titleView)

        searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(16), 0, context.dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(46),
            ).apply {
                marginStart = context.dp(20)
                marginEnd = context.dp(20)
                bottomMargin = context.dp(10)
            }
        }
        searchInput = EditText(context).apply {
            setHint(R.string.widget_picker_search_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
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
        clearBtn = TextView(context).apply {
            text = "\u2715"
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            layoutParams = LinearLayout.LayoutParams(context.dp(36), context.dp(36))
            setOnClickListener { searchInput.setText("") }
        }
        searchBox.addView(searchInput)
        searchBox.addView(clearBtn)
        sheet.addView(searchBox)

        statusView = TextView(context).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(24))
        }
        sheet.addView(statusView)

        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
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
        isDarkSurface = palette.isDarkWallpaper
        applyTheme()
        expandedPackages.clear()
        searchInput.setText("")
        isLoading = true
        allGroups = emptyList()
        rebuildRows()

        animate().cancel()
        sheet.animate().cancel()
        alpha = 0f
        sheet.translationY = context.dpFloat(80)
        visibility = View.VISIBLE

        animate().alpha(1f).setDuration(150L).setInterpolator(DecelerateInterpolator()).start()
        sheet.animate().translationY(0f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()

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
        if (!isOpen) return
        hideKeyboard()
        animate().cancel()
        sheet.animate().cancel()
        visibility = View.GONE
        callbacks.onDismissed()
    }

    private fun applyTheme() {
        val isDark = isDarkSurface
        val bgColor = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val inputBg = if (isDark) 0x1AFFFFFF else 0x12000000

        sheet.background = GradientDrawable().apply {
            setColor(bgColor)
            val r = context.dpFloat(24)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        titleView.setTextColor(primary)
        searchBox.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(14)
            setColor(inputBg)
        }
        searchInput.setTextColor(primary)
        searchInput.setHintTextColor(muted)
        clearBtn.setTextColor(muted)
        statusView.setTextColor(muted)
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
        val rowView: LinearLayout,
        val iconView: ImageView,
        val titleView: TextView,
        val countView: TextView,
        val chevronView: TextView,
    ) : RecyclerView.ViewHolder(rowView) {

        fun bind(row: PickerRow.AppHeader) {
            val isDark = isDarkSurface
            val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
            val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
            val rippleColor = if (isDark) 0x22FFFFFF else 0x16000000
            rowView.background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, null)

            iconView.setImageDrawable(row.group.appIcon)
            titleView.text = row.group.appLabel
            titleView.setTextColor(primary)

            val count = row.group.widgets.size
            countView.text = if (count == 1) {
                context.getString(R.string.widget_picker_count_one)
            } else {
                context.getString(R.string.widget_picker_count_fmt, count)
            }
            countView.setTextColor(muted)

            chevronView.text = if (row.expanded) "\u25BE" else "\u25B8"
            chevronView.setTextColor(muted)

            rowView.setOnClickListener {
                if (searchInput.text.isNullOrBlank()) {
                    val pkg = row.group.packageName
                    if (pkg in expandedPackages) expandedPackages.remove(pkg) else expandedPackages.add(pkg)
                    rebuildRows()
                }
            }
        }
    }

    private fun createAppHeaderHolder(parent: ViewGroup): AppHeaderHolder {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(54)
            setPadding(context.dp(24), context.dp(10), context.dp(24), context.dp(10))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val icon = ImageView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(context.dp(32), context.dp(32)).apply {
                marginEnd = context.dp(14)
            }
        }
        val textCol = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(parent.context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val count = TextView(parent.context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        textCol.addView(title)
        textCol.addView(count)
        val chevron = TextView(parent.context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(28), context.dp(28))
        }
        row.addView(icon)
        row.addView(textCol)
        row.addView(chevron)
        return AppHeaderHolder(row, icon, title, count, chevron)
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
            val isDark = isDarkSurface
            val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
            val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
            val cardBgColor = if (isDark) 0x16FFFFFF else 0x0C000000
            val rippleColor = if (isDark) 0x28FFFFFF else 0x18000000

            val shape = GradientDrawable().apply {
                cornerRadius = context.dpFloat(16)
                setColor(cardBgColor)
            }
            cardBox.background = RippleDrawable(ColorStateList.valueOf(rippleColor), shape, shape)
            labelView.text = option.label
            labelView.setTextColor(primary)
            dimsView.text = option.dimensionsText
            dimsView.setTextColor(muted)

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
                callbacks.onWidgetSelected(option)
            }
        }
    }

    private fun createWidgetCardHolder(parent: ViewGroup): WidgetCardHolder {
        val ctx = parent.context
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(32), ctx.dp(4), ctx.dp(24), ctx.dp(8))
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
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dimsView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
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
        return WidgetCardHolder(container, cardBox, headerRow, labelView, dimsView, previewView)
    }

    private companion object {
        const val TYPE_APP_HEADER = 0
        const val TYPE_WIDGET_CARD = 1
    }
}
