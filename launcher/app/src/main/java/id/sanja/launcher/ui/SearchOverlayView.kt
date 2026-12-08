/*
 * Header Doc:
 * - Purpose: Pull-down search surface with pill toolbar (menu/clear), ranked search results (including custom favorite names), and two-line recent installs.
 * - Used by: HomeActivity.
 * - Dependencies: AppRepository, IconLoader, Tokens, strings.xml, searchApps(), recentApps().
 * - Public entries: SearchOverlayView (isOpen, updateApps, updateInsets, open, close).
 * - Side effects: Shows/hides soft keyboard via InputMethodManager; launches apps and triggers settings/popup callbacks.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.recentApps
import id.sanja.launcher.data.searchApps
import kotlin.math.abs

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

/**
 * Pull-down search overlay matching Niagara's `toolbar_box` (`res/NR.xml`)
 * and two-line "Recently installed" rows (`res/mB1.xml`).
 */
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

    private val searchBar: LinearLayout
    private val queryInput: EditText
    private val trailingButton: TextView
    private val resultsList: RecyclerView
    private val searchAdapter = SearchAdapter()

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Tokens.scrim(Tokens.SEARCH_SCRIM_ALPHA))

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setOnClickListener { close() }
        }

        val barBg = GradientDrawable().apply {
            cornerRadius = context.dpFloat(Tokens.SEARCH_BAR_CORNER_RADIUS)
            setColor(Tokens.SEARCH_BAR_BG)
        }

        searchBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = barBg
            elevation = context.dpFloat(Tokens.SEARCH_BAR_ELEVATION)
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(Tokens.SEARCH_BAR_HEIGHT),
            ).apply {
                marginStart = context.dp(Tokens.SEARCH_BAR_MARGIN_H)
                marginEnd = context.dp(Tokens.SEARCH_BAR_MARGIN_H)
                topMargin = context.dp(Tokens.SEARCH_BAR_MARGIN_TOP)
            }
        }

        queryInput = EditText(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.SEARCH_BAR_TEXT_SP)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(Tokens.TEXT_LIGHT)
            setHintTextColor(Tokens.SEARCH_BAR_HINT)
            setHint(R.string.search_apps_hint)
            background = null
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = context.dp(Tokens.SEARCH_BAR_TEXT_START)
                marginEnd = context.dp(Tokens.SEARCH_BAR_TEXT_END)
            }
        }

        trailingButton = TextView(context).apply {
            text = "\u22EE"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(Tokens.TEXT_LIGHT_MUTED)
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.search_menu_desc)
            layoutParams = LinearLayout.LayoutParams(
                context.dp(Tokens.SEARCH_BAR_BUTTON_SIZE),
                context.dp(Tokens.SEARCH_BAR_BUTTON_SIZE),
            )
            setOnClickListener {
                if (queryInput.text.isNullOrEmpty()) {
                    close()
                    onOpenSettings()
                } else {
                    queryInput.setText("")
                }
            }
        }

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
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        setupInteractions()

        container.addView(searchBar)
        container.addView(resultsList)
        addView(container)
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
            val isAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isAction) {
                val first = searchAdapter.firstItemOrNull()
                if (first != null) {
                    val anchor = resultsList.findViewHolderForAdapterPosition(0)?.itemView ?: searchBar
                    onLaunch(first, anchor)
                    close()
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
            trailingButton.text = "\u22EE"
            trailingButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            trailingButton.contentDescription = context.getString(R.string.search_menu_desc)
        } else {
            trailingButton.text = "\u2715"
            trailingButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.SEARCH_BAR_TEXT_SP)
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
    }

    fun open() {
        if (isOpen) return
        queryInput.setText("")
        updateTrailingButton(queryInput.text)
        refreshResults()
        animate().cancel()
        alpha = 0f
        visibility = View.VISIBLE
        animate()
            .alpha(1f)
            .setDuration(120L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        queryInput.requestFocus()
        queryInput.post { showKeyboard() }
    }

    fun close() {
        if (!isOpen) return
        animate().cancel()
        hideKeyboard()
        queryInput.clearFocus()
        queryInput.setText("")
        visibility = View.GONE
        onDismissed()
    }

    private fun refreshResults() {
        val raw = queryInput.text?.toString().orEmpty()
        if (raw.isBlank()) {
            searchAdapter.submit(recentApps(allApps, context.packageName), isRecentMode = true)
        } else {
            searchAdapter.submit(searchApps(allApps, raw, customLabels), isRecentMode = false)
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
                    holder.title.text = app.label
                    holder.subtitle.setText(R.string.recently_installed)
                    holder.icon.setImageDrawable(iconLoader.iconFor(app))
                    holder.itemView.background = darkRowRipple(holder.itemView.context)
                    holder.itemView.setOnClickListener {
                        onLaunch(app, holder.icon)
                        close()
                    }
                    holder.itemView.setOnLongClickListener {
                        hideKeyboard()
                        onAppLongClick(app, holder.itemView)
                        true
                    }
                    attachPress(holder.itemView)
                }

                is AppHolder -> {
                    holder.label.text = app.label
                    holder.icon.setImageDrawable(iconLoader.iconFor(app))
                    holder.itemView.background = darkRowRipple(holder.itemView.context)
                    holder.itemView.setOnClickListener {
                        onLaunch(app, holder.icon)
                        close()
                    }
                    holder.itemView.setOnLongClickListener {
                        hideKeyboard()
                        onAppLongClick(app, holder.itemView)
                        true
                    }
                    attachPress(holder.itemView)
                }
            }
        }

        private fun darkRowRipple(ctx: Context): RippleDrawable {
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ctx.dpFloat(Tokens.RIPPLE_CORNER_RADIUS_DP)
                setColor(Color.BLACK)
            }
            return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, mask)
        }

        private fun buildRecentRow(ctx: Context): RecentHolder {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ctx.dp(Tokens.RECENT_ROW_HEIGHT),
                )
                setPadding(
                    ctx.dp(Tokens.RECENT_ICON_INSET), 0,
                    ctx.dp(Tokens.RECENT_ICON_INSET), 0,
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
                typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
                setTextColor(Tokens.TEXT_LIGHT)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            val subtitle = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.RECENT_SUBTITLE_SP)
                typeface = Typeface.create(Tokens.FONT_REGULAR, Typeface.NORMAL)
                setTextColor(Tokens.TEXT_LIGHT_MUTED)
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
                    ctx.dp(Tokens.ROW_HEIGHT),
                )
                setPadding(
                    ctx.dp(Tokens.ROW_ICON_INSET), 0,
                    ctx.dp(Tokens.ROW_ICON_INSET), 0,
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
                typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
                setTextColor(Tokens.TEXT_LIGHT)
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

        private fun attachPress(content: View) {
            content.setOnTouchListener { _, event ->
                val target = when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> Tokens.PRESS_SCALE
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
                    else -> return@setOnTouchListener false
                }
                content.animate()
                    .scaleX(target).scaleY(target)
                    .setDuration(Tokens.PRESS_DURATION_MS.toLong())
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                false
            }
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
