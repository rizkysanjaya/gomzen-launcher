/*
 * Header Doc:
 * - Purpose: Hand-crafted Light/Dark 3-step first-run Niagara onboarding sheet (Welcome + Set Default Home, Pick Favorites with live search and checkable rows, and Quick Gestures 3-card summary).
 * - Used by: HomeActivity (shown automatically once on truly fresh installs).
 * - Dependencies: AppRepository, IconLoader, WallpaperTheme, UiTheme, LauncherFonts, NiagaraChrome, NiagaraIcons, NiagaraMotion, androidx.recyclerview.widget.*, strings.xml.
 * - Public entries: OnboardingSheetView (Callbacks, isOpen, updateViewportSize, updateInsets, open, applyLiveTheme, stepBackOrDismiss, dismiss).
 * - Side effects: Animates sheet entry/exit and step transitions, manages live search filtering and multi-select favorite state, toggles soft keyboard, triggers haptics, exposes TalkBack checkable semantics and descriptions, and dispatches default-home, completion, and skip callbacks.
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
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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

class OnboardingSheetView(
    context: Context,
    private val iconLoader: IconLoader,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onRequestDefaultHome()
        fun onComplete(selectedFavoriteKeys: List<String>)
        fun onSkip()
    }

    private val sheet: LinearLayout
    private val dragArea: LinearLayout
    private val dragHandle: View
    private val topBar: LinearLayout
    private val stepIndicatorsRow: LinearLayout
    private val stepDots: List<View>
    private val skipBtn: TextView

    private val contentHost: FrameLayout

    // Step 0: Welcome
    private val stepWelcomeScroll: ScrollView
    private val welcomeHeroBadge: FrameLayout
    private val welcomeHeroIcon: ImageView
    private val welcomeTitle: TextView
    private val welcomeBody: TextView
    private val defaultHomeCard: LinearLayout

    // Step 1: Pick Favorites
    private val stepFavoritesView: LinearLayout
    private val favoritesTitle: TextView
    private val favoritesCountBadge: TextView
    private val favoritesSubtitle: TextView
    private val searchBox: LinearLayout
    private val searchIcon: ImageView
    private val searchInput: EditText
    private val clearBtn: FrameLayout
    private val emptyView: TextView
    private val recyclerView: RecyclerView

    // Step 2: Quick Gestures
    private val stepGesturesScroll: ScrollView
    private val gesturesTitle: TextView
    private val gestureCardsContainer: LinearLayout

    // Footer
    private val footerDivider: View
    private val footerRow: LinearLayout
    private var backBtn: LinearLayout
    private var nextBtn: LinearLayout

    private var ui: UiTheme.Palette = UiTheme.DARK
    private var topInset = 0
    private var bottomInset = 0
    private var isDismissing = false
    private var currentStep = STEP_WELCOME
    private var selectableApps: List<AppRepository.InstalledApp> = emptyList()
    private val selectedOrder = LinkedHashSet<String>()
    private val adapter = FavoritePickerAdapter()

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener {
            if (isDismissing) return@setOnClickListener
            dismiss(notifySkip = true)
        }

        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(18)
        }
        updateViewportSize()
        addView(sheet)

        // Drag area + Top bar (step indicator + skip)
        dragArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        dragHandle = NiagaraChrome.buildDragHandle(context, ui)
        dragArea.addView(dragHandle)

        topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(22), context.dp(6), context.dp(16), context.dp(8))
        }
        stepIndicatorsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        stepDots = List(STEP_COUNT) { idx ->
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(context.dp(8), context.dp(6)).apply {
                    if (idx > 0) marginStart = context.dp(6)
                }
                stepIndicatorsRow.addView(this)
            }
        }
        skipBtn = TextView(context).apply {
            setText(R.string.onboarding_skip)
            contentDescription = context.getString(R.string.onboarding_skip)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = LauncherFonts.ui(context)
            isClickable = true
            isFocusable = true
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
            setOnClickListener {
                if (isDismissing) return@setOnClickListener
                dismiss(notifySkip = true)
            }
        }
        NiagaraMotion.attachPressScale(skipBtn, 0.94f)
        topBar.addView(stepIndicatorsRow)
        topBar.addView(skipBtn)
        dragArea.addView(topBar)
        sheet.addView(dragArea)

        NiagaraMotion.attachSheetDragDismiss(this, sheet, dragArea) {
            if (!isDismissing) dismiss(notifySkip = true)
        }

        // Content host holding the 3 steps
        contentHost = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        sheet.addView(contentHost)

        // --- Step 0: Welcome ---
        val welcomeContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(24), context.dp(18), context.dp(24), context.dp(20))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        welcomeHeroBadge = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(context.dp(68), context.dp(68)).apply {
                bottomMargin = context.dp(20)
            }
        }
        welcomeHeroIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(context.dp(32), context.dp(32), Gravity.CENTER)
        }
        welcomeHeroBadge.addView(welcomeHeroIcon)
        welcomeTitle = TextView(context).apply {
            setText(R.string.onboarding_welcome_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = context.dp(10)
            }
        }
        welcomeBody = TextView(context).apply {
            setText(R.string.onboarding_welcome_body)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            setLineSpacing(0f, 1.35f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = context.dp(24)
            }
        }
        defaultHomeCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        welcomeContent.addView(welcomeHeroBadge)
        welcomeContent.addView(welcomeTitle)
        welcomeContent.addView(welcomeBody)
        welcomeContent.addView(defaultHomeCard)
        stepWelcomeScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(welcomeContent)
        }
        contentHost.addView(stepWelcomeScroll)

        // --- Step 1: Pick Favorites ---
        stepFavoritesView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val favHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(22), context.dp(6), context.dp(22), context.dp(4))
        }
        favoritesTitle = TextView(context).apply {
            setText(R.string.onboarding_favorites_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(8)
            }
        }
        favoritesCountBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
        }
        favHeaderRow.addView(favoritesTitle)
        favHeaderRow.addView(favoritesCountBadge)
        stepFavoritesView.addView(favHeaderRow)

        favoritesSubtitle = TextView(context).apply {
            setText(R.string.onboarding_favorites_subtitle)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = LauncherFonts.ui(context)
            setLineSpacing(0f, 1.25f)
            setPadding(context.dp(22), 0, context.dp(22), context.dp(12))
        }
        stepFavoritesView.addView(favoritesSubtitle)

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
            setHint(R.string.app_picker_search_hint)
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
        stepFavoritesView.addView(searchBox)

        emptyView = TextView(context).apply {
            setText(R.string.app_picker_empty)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(24))
        }
        stepFavoritesView.addView(emptyView)

        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            setPadding(0, context.dp(4), 0, context.dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@OnboardingSheetView.adapter
        }
        stepFavoritesView.addView(recyclerView)
        contentHost.addView(stepFavoritesView)

        // --- Step 2: Quick Gestures ---
        val gesturesContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(22), context.dp(10), context.dp(22), context.dp(20))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        gesturesTitle = TextView(context).apply {
            setText(R.string.onboarding_gestures_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = context.dp(16)
            }
        }
        gestureCardsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        gesturesContent.addView(gesturesTitle)
        gesturesContent.addView(gestureCardsContainer)
        stepGesturesScroll = ScrollView(context).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(gesturesContent)
        }
        contentHost.addView(stepGesturesScroll)

        // --- Footer navigation ---
        footerDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxOf(1, context.dp(1)),
            )
        }
        sheet.addView(footerDivider)

        footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        backBtn = buildBackButton()
        nextBtn = buildNextButton()
        footerRow.addView(backBtn)
        footerRow.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            },
        )
        footerRow.addView(nextBtn)
        sheet.addView(footerRow)
    }

    fun updateViewportSize() {
        val dm = resources.displayMetrics
        val targetW = if (dm.widthPixels > context.dp(560)) {
            context.dp(540)
        } else {
            ViewGroup.LayoutParams.MATCH_PARENT
        }
        val targetH = (dm.heightPixels * 0.84f).toInt()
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
        footerRow.setPadding(context.dp(20), context.dp(12), context.dp(20), bottomInset + context.dp(16))
    }

    fun open(
        apps: List<AppRepository.InstalledApp>,
        preselectedKeys: List<String>,
        palette: WallpaperTheme.Palette,
    ) {
        updateViewportSize()
        val wasDismissing = isDismissing
        val wasVisible = visibility == View.VISIBLE
        isDismissing = false
        ui = palette.ui
        currentStep = STEP_WELCOME
        selectableApps = apps.sortedBy { it.label.lowercase() }
        val validKeys = selectableApps.mapTo(HashSet()) { it.key }
        selectedOrder.clear()
        for (key in preselectedKeys) {
            if (key in validKeys) selectedOrder.add(key)
        }

        searchInput.setText("")
        updateCountBadge()
        filterApps()
        applyTheme()
        showStep(STEP_WELCOME, animate = false)
        stepWelcomeScroll.scrollTo(0, 0)
        stepGesturesScroll.scrollTo(0, 0)
        recyclerView.scrollToPosition(0)

        if (wasVisible && !wasDismissing) return
        visibility = View.VISIBLE
        NiagaraMotion.animateSheetEnter(this, sheet)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun applyLiveTheme(palette: WallpaperTheme.Palette) {
        if (visibility != View.VISIBLE) return
        ui = palette.ui
        applyTheme()
        adapter.notifyDataSetChanged()
    }

    fun stepBackOrDismiss() {
        if (!isOpen) return
        if (currentStep > STEP_WELCOME) {
            showStep(currentStep - 1, animate = true)
        } else {
            dismiss(notifySkip = true)
        }
    }

    fun dismiss(notifySkip: Boolean = false) {
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        hideKeyboard()
        NiagaraMotion.animateSheetExit(this, sheet) {
            isDismissing = false
            visibility = View.GONE
            if (notifySkip) {
                callbacks.onSkip()
            }
        }
    }

    private fun showStep(step: Int, animate: Boolean) {
        val clamped = step.coerceIn(STEP_WELCOME, STEP_GESTURES)
        if (currentStep == STEP_FAVORITES && clamped != STEP_FAVORITES) {
            hideKeyboard()
        }
        val forward = clamped >= currentStep
        currentStep = clamped

        val views = listOf<View>(stepWelcomeScroll, stepFavoritesView, stepGesturesScroll)
        views.forEachIndexed { idx, view ->
            view.animate().cancel()
            if (idx == currentStep) {
                view.visibility = View.VISIBLE
                if (animate) {
                    val shift = context.dpFloat(if (forward) 18 else -18)
                    view.alpha = 0f
                    view.translationX = shift
                    view.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(200L)
                        .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
                        .start()
                } else {
                    view.alpha = 1f
                    view.translationX = 0f
                }
            } else {
                view.visibility = View.GONE
            }
        }

        updateStepDots()
        rebuildFooterButtons()
    }

    private fun applyTheme() {
        setBackgroundColor(ui.scrim)
        sheet.background = NiagaraChrome.sheetDrawable(ui, context)
        (dragHandle.background as? GradientDrawable)?.setColor(
            Color.argb(110, Color.red(ui.onSurfaceMuted), Color.green(ui.onSurfaceMuted), Color.blue(ui.onSurfaceMuted)),
        )
        skipBtn.setTextColor(ui.onSurfaceMuted)
        skipBtn.background = NiagaraChrome.ripplePill(Color.TRANSPARENT, ui.ripple, context.dpFloat(999))

        // Step 0 theme
        welcomeHeroBadge.background = GradientDrawable().apply {
            setColor(ui.accentContainer)
            cornerRadius = context.dpFloat(22)
        }
        welcomeHeroIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.HOME, ui.accent))
        welcomeTitle.setTextColor(ui.onSurface)
        welcomeBody.setTextColor(ui.onSurfaceMuted)
        defaultHomeCard.background = NiagaraChrome.sectionCardDrawable(ui, context, 20)
        defaultHomeCard.removeAllViews()
        defaultHomeCard.addView(
            NiagaraChrome.buildActionRow(
                ctx = context,
                icon = NiagaraIcons.Kind.HOME,
                label = context.getString(R.string.onboarding_set_default_btn),
                ui = ui,
                accented = true,
            ) {
                if (isDismissing) return@buildActionRow
                callbacks.onRequestDefaultHome()
            },
        )

        // Step 1 theme
        favoritesTitle.setTextColor(ui.onSurface)
        favoritesSubtitle.setTextColor(ui.onSurfaceMuted)
        favoritesCountBadge.setTextColor(ui.accent)
        favoritesCountBadge.background = GradientDrawable().apply {
            setColor(ui.accentContainer)
            cornerRadius = context.dpFloat(999)
        }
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

        // Step 2 theme
        gesturesTitle.setTextColor(ui.onSurface)
        rebuildGestureCards()

        // Footer & indicators
        footerDivider.setBackgroundColor(ui.divider)
        updateStepDots()
        rebuildFooterButtons()
    }

    private fun updateStepDots() {
        stepDots.forEachIndexed { idx, dot ->
            val active = idx == currentStep
            val lp = dot.layoutParams as LinearLayout.LayoutParams
            lp.width = context.dp(if (active) 22 else 7)
            lp.height = context.dp(6)
            dot.layoutParams = lp
            dot.background = GradientDrawable().apply {
                cornerRadius = context.dpFloat(999)
                setColor(if (active) ui.accent else ui.surfaceChip)
            }
        }
    }

    private fun rebuildFooterButtons() {
        footerRow.removeAllViews()
        backBtn = buildBackButton().apply {
            visibility = if (currentStep == STEP_WELCOME) View.INVISIBLE else View.VISIBLE
            isEnabled = currentStep != STEP_WELCOME
        }
        nextBtn = buildNextButton()
        footerRow.addView(backBtn)
        footerRow.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            },
        )
        footerRow.addView(nextBtn)
    }

    private fun buildBackButton(): LinearLayout =
        NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.onboarding_back),
            ui = ui,
            primary = false,
        ) {
            if (isDismissing) return@buildPillButton
            if (currentStep > STEP_WELCOME) {
                showStep(currentStep - 1, animate = true)
            }
        }.apply {
            contentDescription = context.getString(R.string.onboarding_back)
        }

    private fun buildNextButton(): LinearLayout {
        val isLast = currentStep == STEP_GESTURES
        val label = context.getString(if (isLast) R.string.onboarding_finish else R.string.onboarding_next)
        return NiagaraChrome.buildPillButton(
            ctx = context,
            label = label,
            ui = ui,
            primary = true,
            icon = if (isLast) NiagaraIcons.Kind.CHECK else NiagaraIcons.Kind.CHEVRON_RIGHT,
        ) {
            if (isDismissing) return@buildPillButton
            if (currentStep < STEP_GESTURES) {
                showStep(currentStep + 1, animate = true)
            } else {
                val chosen = selectedOrder.toList()
                dismiss(notifySkip = false)
                callbacks.onComplete(chosen)
            }
        }.apply {
            contentDescription = label
        }
    }

    private fun rebuildGestureCards() {
        gestureCardsContainer.removeAllViews()
        val tips = listOf(
            Triple(
                NiagaraIcons.Kind.SEARCH,
                context.getString(R.string.onboarding_tip_wave_title),
                context.getString(R.string.onboarding_tip_wave_body),
            ),
            Triple(
                NiagaraIcons.Kind.SPACE_RIGHT,
                context.getString(R.string.onboarding_tip_overview_title),
                context.getString(R.string.onboarding_tip_overview_body),
            ),
            Triple(
                NiagaraIcons.Kind.FOLDER,
                context.getString(R.string.onboarding_tip_folder_title),
                context.getString(R.string.onboarding_tip_folder_body),
            ),
        )
        tips.forEachIndexed { idx, (icon, title, bodyText) ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                background = NiagaraChrome.sectionCardDrawable(ui, context, 20)
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx < tips.lastIndex) bottomMargin = context.dp(12)
                }
            }
            val iconBadge = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(ui.accentContainer)
                    cornerRadius = context.dpFloat(13)
                }
                layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply {
                    marginEnd = context.dp(14)
                }
                addView(
                    ImageView(context).apply {
                        setImageDrawable(NiagaraIcons.create(icon, ui.accent))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    FrameLayout.LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER),
                )
            }
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(
                TextView(context).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurface)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = context.dp(4)
                    }
                },
            )
            textCol.addView(
                TextView(context).apply {
                    text = bodyText
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    setLineSpacing(0f, 1.3f)
                },
            )
            card.addView(iconBadge)
            card.addView(textCol)
            gestureCardsContainer.addView(card)
        }
    }

    private fun updateCountBadge() {
        favoritesCountBadge.text = context.getString(R.string.folder_picker_count_fmt, selectedOrder.size)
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

    private inner class FavoritePickerAdapter : RecyclerView.Adapter<FavoriteRowHolder>() {
        private var items: List<AppRepository.InstalledApp> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<AppRepository.InstalledApp>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavoriteRowHolder {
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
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
            return FavoriteRowHolder(row, icon, label, checkBadge, checkIcon)
        }

        override fun onBindViewHolder(holder: FavoriteRowHolder, position: Int) {
            val app = items[position]
            val selected = app.key in selectedOrder

            holder.row.background = NiagaraChrome.ripplePill(
                fillColor = if (selected) ui.accentContainer else Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
            )
            holder.icon.setImageDrawable(iconLoader.iconFor(app))
            holder.label.text = app.label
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

    private class FavoriteRowHolder(
        val row: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val checkBadge: FrameLayout,
        val checkIcon: ImageView,
    ) : RecyclerView.ViewHolder(row)

    private companion object {
        const val STEP_WELCOME = 0
        const val STEP_FAVORITES = 1
        const val STEP_GESTURES = 2
        const val STEP_COUNT = 3
    }
}
