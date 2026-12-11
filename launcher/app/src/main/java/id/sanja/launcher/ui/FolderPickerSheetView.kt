/*
 * Header Doc:
 * - Purpose: Multi-select bottom sheet for curating apps inside a favorite's Niagara pop-up folder, with live search, selection count badge, highlighted checkmark rows, drag-dismiss, and TalkBack semantics.
 * - Used by: HomeActivity (opened from AppPopupView "Edit pop-up folder").
 * - Dependencies: AppRepository, IconLoader, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, strings.xml.
 * - Public entries: FolderPickerSheetView (Callbacks, isOpen, updateViewportSize, updateInsets, open, dismiss, applyLiveTheme, applyAppTypeface).
 * - Side effects: Filters installed apps (excluding owner app), tracks multi-selection state, toggles soft keyboard, triggers haptics, and commits selected app keys via Callbacks.onSaveFolder.
 */
package id.sanja.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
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

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class FolderPickerSheetView(
    context: Context,
    private val iconLoader: IconLoader,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onSaveFolder(ownerKey: String, selectedAppKeys: List<String>)
        fun onDismissed()
    }

    private val sheet: LinearLayout
    private val dragArea: LinearLayout
    private val dragHandle: View
    private val headerRow: LinearLayout
    private val titleColumn: LinearLayout
    private val titleView: TextView
    private val countBadge: TextView
    private var doneBtn: LinearLayout
    private var closeBtn: FrameLayout
    private val searchBox: LinearLayout
    private val searchIcon: ImageView
    private val searchInput: EditText
    private val clearBtn: FrameLayout
    private val emptyView: TextView
    private val recyclerView: RecyclerView

    private var ownerKey: String = ""
    private var selectableApps: List<AppRepository.InstalledApp> = emptyList()
    private val selectedOrder = LinkedHashSet<String>()
    private var ui: UiTheme.Palette = UiTheme.DARK
    private var appTypeface: Typeface = LauncherFonts.ui(context)
    private var topInset = 0
    private var bottomInset = 0
    private var isDismissing = false

    private val adapter = FolderAppAdapter()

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
            setPadding(context.dp(22), context.dp(6), context.dp(16), context.dp(12))
        }
        titleColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(10)
            }
        }
        titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        countBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(2)
            }
        }
        titleColumn.addView(titleView)
        titleColumn.addView(countBadge)

        doneBtn = buildDoneButton()
        closeBtn = buildCloseButton()
        headerRow.addView(titleColumn)
        headerRow.addView(doneBtn)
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
            setHint(R.string.folder_picker_search_hint)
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
                    clearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    filterApps()
                }
            })
        }
        clearBtn = FrameLayout(context).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.action_clear_search_desc)
            layoutParams = LinearLayout.LayoutParams(context.dp(32), context.dp(32))
            addView(
                ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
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

        emptyView = TextView(context).apply {
            setText(R.string.app_picker_empty)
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
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@FolderPickerSheetView.adapter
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
        val targetH = (dm.heightPixels * 0.86f).toInt()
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
        recyclerView.setPadding(0, context.dp(4), 0, bottomInset + context.dp(16))
    }

    fun open(
        ownerApp: AppRepository.InstalledApp,
        ownerDisplayLabel: String,
        allApps: List<AppRepository.InstalledApp>,
        selectedKeys: Set<String>,
        palette: WallpaperTheme.Palette,
        appTypeface: Typeface = LauncherFonts.ui(context),
    ) {
        updateViewportSize()
        isDismissing = false
        ownerKey = ownerApp.key
        ui = palette.ui
        this.appTypeface = appTypeface
        selectableApps = allApps
            .filter { it.key != ownerApp.key }
            .sortedBy { it.label.lowercase() }
        val validKeys = selectableApps.mapTo(HashSet()) { it.key }
        selectedOrder.clear()
        for (key in selectedKeys) {
            if (key != ownerApp.key && key in validKeys) {
                selectedOrder.add(key)
            }
        }

        titleView.text = context.getString(R.string.folder_picker_title_fmt, ownerDisplayLabel)
        updateCountBadge()
        applyTheme()
        searchInput.setText("")
        filterApps()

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

    @SuppressLint("NotifyDataSetChanged")
    fun applyLiveTheme(palette: WallpaperTheme.Palette) {
        if (visibility != View.VISIBLE) return
        ui = palette.ui
        applyTheme()
        adapter.notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun applyAppTypeface(tf: Typeface) {
        if (appTypeface === tf) return
        appTypeface = tf
        adapter.notifyDataSetChanged()
    }

    private fun buildDoneButton(): LinearLayout =
        NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.folder_picker_done),
            ui = ui,
            primary = true,
            icon = NiagaraIcons.Kind.CHECK,
        ) {
            if (isDismissing) return@buildPillButton
            val key = ownerKey
            val chosen = selectedOrder.toList()
            dismiss()
            if (key.isNotEmpty()) {
                callbacks.onSaveFolder(key, chosen)
            }
        }.apply {
            contentDescription = context.getString(R.string.folder_picker_done)
        }

    private fun buildCloseButton(): FrameLayout =
        NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
            (layoutParams as? LinearLayout.LayoutParams)?.marginStart = context.dp(8)
        }

    private fun updateCountBadge() {
        countBadge.text = context.getString(R.string.folder_picker_count_fmt, selectedOrder.size)
    }

    private fun applyTheme() {
        setBackgroundColor(ui.scrim)
        sheet.background = NiagaraChrome.sheetDrawable(ui, context)
        (dragHandle.background as? GradientDrawable)?.setColor(
            Color.argb(110, Color.red(ui.onSurfaceMuted), Color.green(ui.onSurfaceMuted), Color.blue(ui.onSurfaceMuted)),
        )
        titleView.setTextColor(ui.onSurface)
        countBadge.setTextColor(ui.accent)

        headerRow.removeView(doneBtn)
        headerRow.removeView(closeBtn)
        doneBtn = buildDoneButton()
        closeBtn = buildCloseButton()
        headerRow.addView(doneBtn)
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
        emptyView.setTextColor(ui.onSurfaceMuted)
    }

    private fun filterApps() {
        val q = searchInput.text?.toString()?.trim().orEmpty().lowercase()
        val filtered = if (q.isEmpty()) {
            selectableApps
        } else {
            selectableApps.filter { it.label.lowercase().contains(q) }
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

    private inner class FolderAppAdapter : RecyclerView.Adapter<FolderRowHolder>() {
        private var items: List<AppRepository.InstalledApp> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<AppRepository.InstalledApp>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderRowHolder {
            val ctx = parent.context
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                minimumHeight = ctx.dp(54)
                setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = ctx.dp(14)
                    marginEnd = ctx.dp(14)
                    topMargin = ctx.dp(2)
                    bottomMargin = ctx.dp(2)
                }
            }
            val icon = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(ctx.dp(36), ctx.dp(36)).apply {
                    marginEnd = ctx.dp(14)
                }
            }
            val label = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = LauncherFonts.ui(ctx)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ctx.dp(12)
                }
            }
            val checkBadge = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24))
            }
            val checkIcon = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(ctx.dp(14), ctx.dp(14), Gravity.CENTER)
            }
            checkBadge.addView(checkIcon)
            row.addView(icon)
            row.addView(label)
            row.addView(checkBadge)
            NiagaraMotion.attachPressScale(row, 0.985f)
            return FolderRowHolder(row, icon, label, checkBadge, checkIcon)
        }

        override fun onBindViewHolder(holder: FolderRowHolder, position: Int) {
            val app = items[position]
            val selected = app.key in selectedOrder

            holder.row.background = NiagaraChrome.ripplePill(
                fillColor = if (selected) ui.accentContainer else Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
            )
            holder.icon.setImageDrawable(iconLoader.iconFor(app))
            holder.label.text = app.label
            holder.label.typeface = appTypeface
            holder.label.setTextColor(ui.onSurface)

            holder.checkBadge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (selected) {
                    setColor(ui.accent)
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke(maxOf(1, context.dp(1.5f)), ui.onSurfaceMuted)
                }
            }
            if (selected) {
                holder.checkIcon.visibility = View.VISIBLE
                holder.checkIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CHECK, ui.onAccent))
            } else {
                holder.checkIcon.visibility = View.INVISIBLE
            }

            holder.row.accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isCheckable = true
                    info.isChecked = app.key in selectedOrder
                }
            }

            holder.row.setOnClickListener {
                if (isDismissing) return@setOnClickListener
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (!selectedOrder.remove(app.key)) {
                    selectedOrder.add(app.key)
                }
                updateCountBadge()
                val idx = holder.bindingAdapterPosition
                if (idx != RecyclerView.NO_POSITION) {
                    notifyItemChanged(idx)
                }
            }
        }
    }

    private class FolderRowHolder(
        val row: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val checkBadge: FrameLayout,
        val checkIcon: ImageView,
    ) : RecyclerView.ViewHolder(row)
}
