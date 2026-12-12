/*
 * Header Doc:
 * - Purpose: System Light/Dark Niagara pull-down search overlay with theme-derived scrim, tonal capsule search bar, vector icons, ranked custom-label results, empty-search state, recent installs, fontScale-safe rows, and dismiss-safe interactions.
 * - Used by: HomeActivity.
 * - Dependencies: AppRepository, IconLoader, HomeLayoutConfig, UiTheme, ColorUtils, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml, searchApps(), recentApps().
 * - Public entries: SearchOverlayView (isOpen, applyTheme, applyAppTypeface, applyAppIconSizeDp, updateApps, updateInsets, open, close).
 * - Side effects: Shows/hides soft keyboard via InputMethodManager (cancelling pending IME posts on close/detach), defers query reset until exit finishes, guards IME Enter launch to non-blank queries, and dispatches app/settings callbacks.
 */
package id.sanja.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.recentApps
import id.sanja.launcher.data.searchApps
import id.sanja.launcher.model.HomeLayoutConfig
import kotlin.math.abs
import kotlin.math.roundToInt

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class SearchOverlayView(
    context: Context,
    private val iconLoader: IconLoader,
    private val onLaunch: (AppRepository.InstalledApp, View) -> Unit,
    private val onAppLongClick: (AppRepository.InstalledApp, View) -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onDismissed: () -> Unit,
) : FrameLayout(context) {

    private var allApps: List<AppRepository.InstalledApp> = emptyList()
    private var customLabels: Map<String, String> = emptyMap()
    private var ui: UiTheme.Palette = UiTheme.DARK
    private var appTypeface: Typeface = LauncherFonts.ui(context)
    private var appIconSizeDp: Int = HomeLayoutConfig.DEFAULT_ICON_SIZE_DP
    private var isClosing = false

    private val searchBar: LinearLayout
    private val searchIcon: ImageView
    private val queryInput: EditText
    private val trailingButton: FrameLayout
    private val trailingIcon: ImageView
    private val resultsList: RecyclerView
    private val emptyView: TextView
    private val searchAdapter = SearchAdapter()
    private val showKeyboardRunnable = Runnable {
        if (isOpen) showKeyboard()
    }

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isClosing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setOnClickListener { close() }
        }

        searchBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = context.dpFloat(Tokens.SEARCH_BAR_ELEVATION)
            isClickable = true
            setPadding(context.dp(16), 0, context.dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(Tokens.SEARCH_BAR_HEIGHT),
            ).apply {
                marginStart = context.dp(Tokens.SEARCH_BAR_MARGIN_H)
                marginEnd = context.dp(Tokens.SEARCH_BAR_MARGIN_H)
                topMargin = context.dp(Tokens.SEARCH_BAR_MARGIN_TOP)
            }
        }

        searchIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(20), context.dp(20)).apply {
                marginEnd = context.dp(12)
            }
        }

        queryInput = EditText(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.SEARCH_BAR_TEXT_SP)
            typeface = LauncherFonts.ui(context)
            setHint(R.string.search_apps_hint)
            background = null
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = context.dp(4)
            }
        }

        trailingIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        trailingButton = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.search_menu_desc)
            layoutParams = LinearLayout.LayoutParams(context.dp(42), context.dp(42))
            addView(trailingIcon, FrameLayout.LayoutParams(context.dp(19), context.dp(19), Gravity.CENTER))
            setOnClickListener {
                if (isClosing) return@setOnClickListener
                if (queryInput.text.isNullOrEmpty()) {
                    close()
                    onOpenSettings()
                } else {
                    queryInput.setText("")
                }
            }
        }
        NiagaraMotion.attachPressScale(trailingButton, 0.92f)

        searchBar.addView(searchIcon)
        searchBar.addView(queryInput)
        searchBar.addView(trailingButton)

        resultsList = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = searchAdapter
            clipToPadding = false
            itemAnimator = null
            isVerticalFadingEdgeEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            setPadding(
                context.dp(Tokens.LIST_INSET_START),
                context.dp(12),
                context.dp(Tokens.LIST_INSET_END),
                0,
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        emptyView = TextView(context).apply {
            setText(R.string.search_empty)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(24), context.dp(16), context.dp(24), context.dp(16))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }

        val resultsContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            addView(resultsList)
            addView(emptyView)
        }

        setupInteractions()
        applyTheme(ui)

        container.addView(searchBar)
        container.addView(resultsContainer)
        addView(container)
    }

    fun applyTheme(palette: UiTheme.Palette) {
        ui = palette
        setBackgroundColor(
            ColorUtils.setAlphaComponent(ui.surface, if (ui.isDark) 236 else 242),
        )
        searchBar.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(Tokens.SEARCH_BAR_CORNER_RADIUS)
            setColor(ui.surfaceElevated)
            setStroke(maxOf(1, context.dp(1)), ui.surfaceStroke)
        }
        searchIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.SEARCH, ui.accent))
        queryInput.setTextColor(ui.onSurface)
        queryInput.setHintTextColor(ui.onSurfaceMuted)
        emptyView.setTextColor(ui.onSurfaceMuted)
        trailingButton.background = NiagaraChrome.ripplePill(ui.surfaceChip, ui.ripple, context.dpFloat(21))
        updateTrailingButton(queryInput.text)
        searchAdapter.notifyDataSetChanged()
    }

    fun applyAppTypeface(tf: Typeface) {
        if (appTypeface === tf) return
        appTypeface = tf
        searchAdapter.notifyDataSetChanged()
    }

    fun applyAppIconSizeDp(sizeDp: Int) {
        val clamped = sizeDp.coerceIn(HomeLayoutConfig.MIN_ICON_SIZE_DP, HomeLayoutConfig.MAX_ICON_SIZE_DP)
        if (appIconSizeDp == clamped) return
        appIconSizeDp = clamped
        searchAdapter.notifyDataSetChanged()
    }

    private fun setupInteractions() {
        queryInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateTrailingButton(s)
                refreshResults()
            }
        })

        queryInput.setOnEditorActionListener { _, actionId, event ->
            if (isClosing) return@setOnEditorActionListener true
            val isAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isAction) {
                if (!queryInput.text.isNullOrBlank()) {
                    val first = searchAdapter.firstItemOrNull()
                    if (first != null) {
                        val anchor = resultsList.findViewHolderForAdapterPosition(0)?.itemView ?: searchBar
                        onLaunch(first, anchor)
                        close()
                    }
                }
                true
            } else {
                false
            }
        }

        resultsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    hideKeyboard()
                }
            }
        })

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var tapDownX = 0f
        var tapDownY = 0f
        var emptyTapCandidate = false
        resultsList.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tapDownX = event.x
                    tapDownY = event.y
                    emptyTapCandidate = resultsList.findChildViewUnder(event.x, event.y) == null
                }

                MotionEvent.ACTION_MOVE -> {
                    if (emptyTapCandidate &&
                        (abs(event.x - tapDownX) > touchSlop || abs(event.y - tapDownY) > touchSlop)
                    ) {
                        emptyTapCandidate = false
                    }
                }

                MotionEvent.ACTION_UP -> {
                    if (emptyTapCandidate && resultsList.findChildViewUnder(event.x, event.y) == null) {
                        emptyTapCandidate = false
                        close()
                        return@setOnTouchListener true
                    }
                    emptyTapCandidate = false
                }

                MotionEvent.ACTION_CANCEL -> emptyTapCandidate = false
            }
            false
        }
    }

    private fun updateTrailingButton(s: Editable?) {
        if (s.isNullOrEmpty()) {
            trailingIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.MENU_DOTS, ui.onSurfaceMuted))
            trailingButton.contentDescription = context.getString(R.string.search_menu_desc)
        } else {
            trailingIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CLOSE, ui.onSurface))
            trailingButton.contentDescription = context.getString(R.string.search_clear_desc)
        }
    }

    fun updateApps(
        apps: List<AppRepository.InstalledApp>,
        labels: Map<String, String> = emptyMap(),
    ) {
        allApps = apps
        customLabels = labels
        if (isOpen) refreshResults()
    }

    fun updateInsets(topBarInset: Int, bottomInset: Int) {
        val lp = searchBar.layoutParams as LinearLayout.LayoutParams
        lp.topMargin = topBarInset + context.dp(Tokens.SEARCH_BAR_MARGIN_TOP)
        searchBar.layoutParams = lp
        resultsList.setPadding(
            context.dp(Tokens.LIST_INSET_START),
            context.dp(12),
            context.dp(Tokens.LIST_INSET_END),
            bottomInset + context.dp(16),
        )
        emptyView.setPadding(
            context.dp(24),
            context.dp(16),
            context.dp(24),
            bottomInset + context.dp(16),
        )
    }

    fun open() {
        if (isOpen) return
        isClosing = false
        queryInput.removeCallbacks(showKeyboardRunnable)
        queryInput.setText("")
        updateTrailingButton(queryInput.text)
        refreshResults()
        animate().cancel()
        animate().setListener(null)
        searchBar.animate().cancel()
        alpha = 0f
        searchBar.translationY = -context.dpFloat(14)
        visibility = View.VISIBLE
        animate()
            .alpha(1f)
            .setDuration(NiagaraMotion.DURATION_ENTER_CARD)
            .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
            .start()
        searchBar.animate()
            .translationY(0f)
            .setDuration(NiagaraMotion.DURATION_ENTER_CARD)
            .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
            .start()
        queryInput.requestFocus()
        queryInput.post(showKeyboardRunnable)
    }

    fun close() {
        if (visibility != View.VISIBLE || isClosing) return
        isClosing = true
        queryInput.removeCallbacks(showKeyboardRunnable)
        hideKeyboard()
        queryInput.clearFocus()
        animate().cancel()
        animate()
            .alpha(0f)
            .setDuration(NiagaraMotion.DURATION_EXIT_CARD)
            .setInterpolator(NiagaraMotion.EMPHASIZED_ACCELERATE)
            .setListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                    animate().setListener(null)
                }
                override fun onAnimationEnd(animation: Animator) {
                    animate().setListener(null)
                    if (!cancelled) {
                        isClosing = false
                        visibility = View.GONE
                        queryInput.setText("")
                        onDismissed()
                    }
                }
            })
            .start()
    }

    override fun onDetachedFromWindow() {
        queryInput.removeCallbacks(showKeyboardRunnable)
        animate().cancel()
        searchBar.animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun refreshResults() {
        val raw = queryInput.text?.toString().orEmpty()
        if (raw.isBlank()) {
            searchAdapter.submit(recentApps(allApps, context.packageName), isRecentMode = true)
            emptyView.visibility = View.GONE
            resultsList.visibility = View.VISIBLE
        } else {
            val results = searchApps(allApps, raw, customLabels)
            searchAdapter.submit(results, isRecentMode = false)
            val isEmpty = results.isEmpty()
            emptyView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            resultsList.visibility = if (isEmpty) View.GONE else View.VISIBLE
        }
        resultsList.scrollToPosition(0)
    }

    private fun showKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(queryInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(queryInput.windowToken, 0)
    }

    private inner class SearchAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var rows: List<AppRepository.InstalledApp> = emptyList()
        private var recentMode = true

        fun submit(list: List<AppRepository.InstalledApp>, isRecentMode: Boolean) {
            rows = list
            recentMode = isRecentMode
            notifyDataSetChanged()
        }

        fun firstItemOrNull(): AppRepository.InstalledApp? = rows.firstOrNull()

        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int =
            if (recentMode) TYPE_RECENT else TYPE_APP

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            return if (viewType == TYPE_RECENT) {
                buildRecentRow(ctx)
            } else {
                buildAppRow(ctx)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val app = rows[position]
            when (holder) {
                is RecentHolder -> {
                    val ctx = holder.icon.context
                    val recentIconDp = (appIconSizeDp * (Tokens.RECENT_ICON_SIZE.toFloat() / Tokens.ICON_SIZE))
                        .roundToInt()
                        .coerceIn(24, 58)
                    val iconPx = ctx.dp(recentIconDp)
                    (holder.icon.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                        if (lp.width != iconPx || lp.height != iconPx) {
                            lp.width = iconPx
                            lp.height = iconPx
                            holder.icon.layoutParams = lp
                        }
                    }
                    val rowH = maxOf(ctx.dp(Tokens.RECENT_ROW_HEIGHT), iconPx + ctx.dp(10))
                    if (holder.itemView.minimumHeight != rowH) {
                        holder.itemView.minimumHeight = rowH
                    }
                    if (holder.itemView.layoutParams.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                        holder.itemView.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        holder.itemView.requestLayout()
                    }
                    holder.title.text = customLabels[app.key] ?: app.label
                    holder.title.typeface = appTypeface
                    holder.title.setTextColor(ui.onSurface)
                    holder.subtitle.setText(R.string.recently_installed)
                    holder.subtitle.setTextColor(ui.onSurfaceMuted)
                    holder.icon.setImageDrawable(iconLoader.iconFor(app))
                    holder.itemView.background = rowRipple(ctx)
                    holder.itemView.setOnClickListener {
                        if (isClosing) return@setOnClickListener
                        onLaunch(app, holder.icon)
                        close()
                    }
                    holder.itemView.setOnLongClickListener {
                        if (isClosing) return@setOnLongClickListener true
                        hideKeyboard()
                        onAppLongClick(app, holder.itemView)
                        true
                    }
                    NiagaraMotion.attachPressScale(holder.itemView, Tokens.PRESS_SCALE)
                }

                is AppHolder -> {
                    val ctx = holder.icon.context
                    val iconPx = ctx.dp(appIconSizeDp)
                    (holder.icon.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                        if (lp.width != iconPx || lp.height != iconPx) {
                            lp.width = iconPx
                            lp.height = iconPx
                            holder.icon.layoutParams = lp
                        }
                    }
                    val rowH = maxOf(ctx.dp(Tokens.ROW_HEIGHT), iconPx + ctx.dp(8))
                    if (holder.itemView.minimumHeight != rowH) {
                        holder.itemView.minimumHeight = rowH
                    }
                    if (holder.itemView.layoutParams.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                        holder.itemView.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        holder.itemView.requestLayout()
                    }
                    holder.label.text = customLabels[app.key] ?: app.label
                    holder.label.typeface = appTypeface
                    holder.label.setTextColor(ui.onSurface)
                    holder.icon.setImageDrawable(iconLoader.iconFor(app))
                    holder.itemView.background = rowRipple(ctx)
                    holder.itemView.setOnClickListener {
                        if (isClosing) return@setOnClickListener
                        onLaunch(app, holder.icon)
                        close()
                    }
                    holder.itemView.setOnLongClickListener {
                        if (isClosing) return@setOnLongClickListener true
                        hideKeyboard()
                        onAppLongClick(app, holder.itemView)
                        true
                    }
                    NiagaraMotion.attachPressScale(holder.itemView, Tokens.PRESS_SCALE)
                }
            }
        }

        private fun rowRipple(ctx: Context) = NiagaraChrome.ripplePill(
            Color.TRANSPARENT,
            ui.ripple,
            ctx.dpFloat(Tokens.RIPPLE_CORNER_RADIUS_DP),
        )

        private fun buildRecentRow(ctx: Context): RecentHolder {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                minimumHeight = ctx.dp(Tokens.RECENT_ROW_HEIGHT)
                setPadding(
                    ctx.dp(Tokens.RECENT_ICON_INSET), ctx.dp(6),
                    ctx.dp(Tokens.RECENT_ICON_INSET), ctx.dp(6),
                )
            }
            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ctx.dp(Tokens.RECENT_ICON_SIZE),
                    ctx.dp(Tokens.RECENT_ICON_SIZE),
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = ctx.dp(Tokens.LABEL_GAP)
                }
            }
            val title = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.RECENT_TITLE_SP)
                typeface = LauncherFonts.ui(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            val subtitle = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.RECENT_SUBTITLE_SP)
                typeface = LauncherFonts.ui(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = ctx.dp(Tokens.RECENT_SUBTITLE_GAP)
                }
            }
            textCol.addView(title)
            textCol.addView(subtitle)
            row.addView(icon)
            row.addView(textCol)
            return RecentHolder(row, icon, title, subtitle)
        }

        private fun buildAppRow(ctx: Context): AppHolder {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                minimumHeight = ctx.dp(Tokens.ROW_HEIGHT)
                setPadding(
                    ctx.dp(Tokens.ROW_ICON_INSET), ctx.dp(4),
                    ctx.dp(Tokens.ROW_ICON_INSET), ctx.dp(4),
                )
            }
            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ctx.dp(Tokens.ICON_SIZE),
                    ctx.dp(Tokens.ICON_SIZE),
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val label = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.LABEL_TEXT_SP)
                typeface = LauncherFonts.ui(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = ctx.dp(Tokens.LABEL_GAP)
                }
            }
            row.addView(icon)
            row.addView(label)
            return AppHolder(row, icon, label)
        }
    }

    private class RecentHolder(
        root: View,
        val icon: ImageView,
        val title: TextView,
        val subtitle: TextView,
    ) : RecyclerView.ViewHolder(root)

    private class AppHolder(
        root: View,
        val icon: ImageView,
        val label: TextView,
    ) : RecyclerView.ViewHolder(root)

    private companion object {
        const val TYPE_RECENT = 0
        const val TYPE_APP = 1
    }
}
