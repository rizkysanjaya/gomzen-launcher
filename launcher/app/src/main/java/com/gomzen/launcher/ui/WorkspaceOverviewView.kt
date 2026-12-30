/*
 * Header Doc:
 * - Purpose: Samsung One UI Home-style Workspace Overview overlay with live page previews, Add Left/Right cards, hold-and-drag horizontal reordering, and contextual bottom dock.
 * - Used by: HomeActivity (opened on empty-space / header long-press on Home or Space pages).
 * - Dependencies: SpacePageModel, WallpaperTheme, UiTheme, UiDimensions, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: WorkspaceOverviewView (OverviewPage, Callbacks, isOpen, updateInsets, open, refreshPages, dismiss).
 * - Side effects: Renders and safely recycles live page preview bitmaps after detaching ImageViews, animates zoom/3D-perspective/drag-tilt transitions (respecting Reduce Motion), cleans up handlers/VelocityTracker on detach, and dispatches haptic/page/reorder/edit callbacks.
 */
package com.gomzen.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.TextView
import com.gomzen.launcher.R
import com.gomzen.launcher.model.PlacementMode
import com.gomzen.launcher.model.SpacePageConfig
import com.gomzen.launcher.model.SpaceSide
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class WorkspaceOverviewView(
    context: Context,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    data class OverviewPage(
        val key: String,
        val isHome: Boolean,
        val title: String,
        val spaceConfig: SpacePageConfig?,
        val preview: Bitmap?,
    )

    interface Callbacks {
        fun onSelectPage(pageKey: String)
        fun onPagesReordered(orderedPageKeys: List<String>)
        fun onAddSpace(side: SpaceSide)
        fun onRemoveSpace(spaceId: String)
        fun onOpenMoveWidget()
        fun onOpenSettings()
        fun onChangeWallpaper()
        fun onAddHomeWidget()
        fun onSpaceAddApp(spaceId: String)
        fun onSpaceAddWidget(spaceId: String)
        fun onSpaceToggleMode(spaceId: String)
        fun onSpaceConfigureGrid(spaceId: String)
        fun onOverviewOpenChanged(open: Boolean)
        fun onDismissed(focusedPageKey: String?)
    }

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val carousel: OverviewCarousel
    private val dockContainer: LinearLayout

    private var pages: MutableList<OverviewPage> = ArrayList()
    private var focusedPageKey: String? = null
    private var palette = WallpaperTheme.Palette(
        isDarkWallpaper = true,
        primary = Tokens.TEXT_LIGHT,
        muted = Tokens.TEXT_LIGHT_MUTED,
        shadowColor = Tokens.SHADOW_FOR_LIGHT_TEXT,
        shadowDy = Tokens.SHADOW_DY,
        shadowRadius = Tokens.SHADOW_RADIUS,
    )
    private var topInset = 0
    private var bottomInset = 0
    private var isDismissing = false

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Tokens.scrim(115))
        setOnClickListener { dismiss(notifyDismissed = true) }

        val contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        addView(contentCol)

        carousel = OverviewCarousel(context).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        contentCol.addView(carousel)

        dockContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            elevation = context.dpFloat(8)
            setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = context.dp(8)
                bottomMargin = context.dp(14)
            }
        }
        contentCol.addView(dockContainer)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        setPadding(0, topInset + context.dp(12), 0, bottomInset + context.dp(8))
    }

    fun open(
        initialPages: List<OverviewPage>,
        focusKey: String,
        newPalette: WallpaperTheme.Palette,
    ) {
        isDismissing = false
        palette = newPalette
        focusedPageKey = focusKey
        applyTheme()
        carousel.bindPages(initialPages, focusKey)
        rebuildDock()

        animate().cancel()
        animate().setListener(null)
        if (NiagaraMotion.areAnimationsEnabled(this)) {
            alpha = 0f
            scaleX = 1.07f
            scaleY = 1.07f
            visibility = View.VISIBLE
            callbacks.onOverviewOpenChanged(true)
            animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220L)
                .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
                .start()
        } else {
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
            visibility = View.VISIBLE
            callbacks.onOverviewOpenChanged(true)
        }
    }

    fun refreshPages(
        updatedPages: List<OverviewPage>,
        focusKey: String?,
        newPalette: WallpaperTheme.Palette,
    ) {
        if (!isOpen) return
        palette = newPalette
        if (focusKey != null) {
            focusedPageKey = focusKey
        }
        applyTheme()
        val targetFocus = focusedPageKey ?: updatedPages.firstOrNull { it.isHome }?.key
        carousel.bindPages(updatedPages, targetFocus)
        rebuildDock()
    }

    fun dismiss(notifyDismissed: Boolean = false) {
        if (visibility != View.VISIBLE || isDismissing) return
        val focusKey = focusedPageKey
        animate().cancel()
        animate().setListener(null)
        carousel.cancelAllInteractions()

        fun finishHide() {
            isDismissing = false
            visibility = View.GONE
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
            carousel.clearAllAndReleaseBitmaps()
            pages.clear()
            callbacks.onOverviewOpenChanged(false)
            if (notifyDismissed) {
                callbacks.onDismissed(focusKey)
            }
        }

        if (!notifyDismissed || !NiagaraMotion.areAnimationsEnabled(this)) {
            finishHide()
            return
        }

        isDismissing = true
        animate()
            .alpha(0f)
            .scaleX(1.045f)
            .scaleY(1.045f)
            .setDuration(155L)
            .setInterpolator(NiagaraMotion.EMPHASIZED_ACCELERATE)
            .withEndAction {
                if (isDismissing) finishHide()
            }
            .start()
    }

    override fun onDetachedFromWindow() {
        isDismissing = false
        animate().cancel()
        animate().setListener(null)
        carousel.cancelAllInteractions()
        carousel.clearAllAndReleaseBitmaps()
        pages.clear()
        super.onDetachedFromWindow()
    }

    private fun applyTheme() {
        val ui = palette.ui
        dockContainer.background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
    }

    private fun currentFocusedPage(): OverviewPage? {
        val key = focusedPageKey
        return pages.firstOrNull { it.key == key } ?: pages.firstOrNull { it.isHome } ?: pages.firstOrNull()
    }

    private fun rebuildDock() {
        dockContainer.removeAllViews()
        val focused = currentFocusedPage()
        if (focused == null || focused.isHome) {
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.LAYOUT, R.string.overview_dock_move) {
                    dismiss(notifyDismissed = false)
                    callbacks.onOpenMoveWidget()
                },
            )
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.WIDGET, R.string.overview_dock_widgets) {
                    dismiss(notifyDismissed = false)
                    callbacks.onAddHomeWidget()
                },
            )
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.WALLPAPER, R.string.overview_dock_wallpaper) {
                    dismiss(notifyDismissed = false)
                    callbacks.onChangeWallpaper()
                },
            )
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.SETTINGS, R.string.overview_dock_settings) {
                    dismiss(notifyDismissed = false)
                    callbacks.onOpenSettings()
                },
            )
        } else {
            val space = focused.spaceConfig ?: return
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.APPS, R.string.overview_dock_apps) {
                    dismiss(notifyDismissed = false)
                    callbacks.onSpaceAddApp(space.id)
                },
            )
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.WIDGET, R.string.overview_dock_widgets) {
                    dismiss(notifyDismissed = false)
                    callbacks.onSpaceAddWidget(space.id)
                },
            )
            val isSnap = space.placementMode == PlacementMode.SNAP_GRID
            dockContainer.addView(
                buildDockItem(
                    if (isSnap) NiagaraIcons.Kind.SNAP_GRID else NiagaraIcons.Kind.FREEFORM,
                    if (isSnap) R.string.overview_dock_snap else R.string.overview_dock_freeform,
                ) {
                    callbacks.onSpaceToggleMode(space.id)
                },
            )
            if (isSnap) {
                dockContainer.addView(
                    buildDockItemText(
                        NiagaraIcons.Kind.GRID_SIZE,
                        context.getString(R.string.overview_dock_grid_fmt, space.gridCols, space.gridRows),
                    ) {
                        callbacks.onSpaceConfigureGrid(space.id)
                    },
                )
            }
            dockContainer.addView(
                buildDockItem(NiagaraIcons.Kind.SETTINGS, R.string.overview_dock_settings) {
                    dismiss(notifyDismissed = false)
                    callbacks.onOpenSettings()
                },
            )
        }
    }

    private fun buildDockItem(kind: NiagaraIcons.Kind, labelRes: Int, onClick: () -> Unit): LinearLayout =
        buildDockItemText(kind, context.getString(labelRes), onClick)

    private fun buildDockItemText(kind: NiagaraIcons.Kind, labelText: String, onClick: () -> Unit): LinearLayout {
        val ui = palette.ui
        val item = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(Color.TRANSPARENT, ui.ripple, context.dpFloat(18))
            minimumWidth = context.dp(72)
            setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )

            val iconBadge = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ui.surfaceChip)
                }
                layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40))
                val iconView = ImageView(context).apply {
                    setImageDrawable(NiagaraIcons.create(kind, ui.onSurface))
                    layoutParams = LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER)
                }
                addView(iconView)
            }
            val labelView = TextView(context).apply {
                text = labelText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurfaceMuted)
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, context.dp(5), 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            addView(iconBadge)
            addView(labelView)
            setOnClickListener { onClick() }
        }
        NiagaraMotion.attachPressScale(item, 0.94f)
        return item
    }

    // --------------------------------------------------------- Overview Carousel

    private inner class OverviewCarousel(context: Context) : ViewGroup(context) {

        private val viewConfig = ViewConfiguration.get(context)
        private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
        private val minFlingVelocity = viewConfig.scaledMinimumFlingVelocity.coerceAtLeast((280f * density).toInt())
        private val longPressTimeout = (ViewConfiguration.getLongPressTimeout() * 0.8f).toLong().coerceIn(280L, 380L)
        private val scroller = OverScroller(context, DecelerateInterpolator())

        private lateinit var addLeftSlot: View
        private lateinit var addRightSlot: View
        private val pageSlots = ArrayList<PageCardSlot>()
        private val heldBitmaps = HashSet<Bitmap>()

        private var slotWidth = 0
        private var slotGap = context.dp(16)
        private var stride = 1
        private var sidePad = 0
        private var currentSlotIndex = 1

        private var velocityTracker: VelocityTracker? = null
        private var activePointerId = MotionEvent.INVALID_POINTER_ID
        private var downX = 0f
        private var downY = 0f
        private var lastMotionX = 0f
        private var downScrollX = 0
        private var isScrolling = false

        // Reorder state
        private var candidatePageSlotIndex = -1
        private var isReordering = false
        private var draggingSlotIndex = -1
        private var dragFingerOffsetFromLeft = 0f
        private var autoScrollDirection = 0
        private var reorderOriginalPages: List<OverviewPage> = emptyList()
        private var reorderOriginalSlots: List<PageCardSlot> = emptyList()
        private var reorderOriginalOrder: List<String> = emptyList()
        private var reorderOriginalSlotIndex = -1

        private val initialSnapRunnable = Runnable {
            if (width > 0) {
                snapImmediatelyToSlot(currentSlotIndex)
            }
        }

        private val holdRunnable = Runnable {
            val slotIdx = candidatePageSlotIndex
            if (slotIdx in 1..pages.size && !isScrolling) {
                startReorder(slotIdx)
            }
        }

        private val autoScrollRunnable = object : Runnable {
            override fun run() {
                if (!isReordering || autoScrollDirection == 0) return
                val minScroll = stride
                val maxScroll = pages.size * stride
                val step = (8f * density * autoScrollDirection).roundToInt()
                val next = (scrollX + step).coerceIn(minScroll, maxScroll)
                if (next != scrollX) {
                    scrollTo(next, 0)
                    updateDraggedCardPosition(lastMotionX)
                }
                mainHandler.postDelayed(this, 16L)
            }
        }

        init {
            setWillNotDraw(false)
            clipChildren = false
            clipToPadding = false
        }

        fun bindPages(newPages: List<OverviewPage>, targetFocusKey: String?) {
            cancelAllInteractions()
            val nextBitmaps = newPages.mapNotNull { it.preview }.toSet()
            for (slot in pageSlots) {
                slot.previewImage.setImageBitmap(null)
            }
            pageSlots.clear()
            removeAllViews()
            releaseUnusedBitmaps(nextBitmaps)
            heldBitmaps.addAll(nextBitmaps)

            pages.clear()
            pages.addAll(newPages)

            addLeftSlot = buildAddCard(SpaceSide.LEFT)
            addView(addLeftSlot)

            for (page in pages) {
                val slot = buildPageSlot(page)
                pageSlots.add(slot)
                addView(slot.root)
            }

            addRightSlot = buildAddCard(SpaceSide.RIGHT)
            addView(addRightSlot)

            val pageIdx = pages.indexOfFirst { it.key == targetFocusKey }
                .takeIf { it >= 0 }
                ?: pages.indexOfFirst { it.isHome }.takeIf { it >= 0 }
                ?: 0
            currentSlotIndex = (pageIdx + 1).coerceIn(1, pages.size.coerceAtLeast(1))
            focusedPageKey = pages.getOrNull(currentSlotIndex - 1)?.key

            scroller.abortAnimation()
            updateSlotSelectionChrome()
            requestLayout()
            post(initialSnapRunnable)
        }

        fun clearAllAndReleaseBitmaps() {
            removeCallbacks(initialSnapRunnable)
            for (slot in pageSlots) {
                slot.previewImage.setImageBitmap(null)
            }
            pageSlots.clear()
            removeAllViews()
            releaseUnusedBitmaps(emptySet())
        }

        fun releaseUnusedBitmaps(keep: Set<Bitmap>) {
            val iter = heldBitmaps.iterator()
            while (iter.hasNext()) {
                val bmp = iter.next()
                if (bmp !in keep && !bmp.isRecycled) {
                    bmp.recycle()
                }
                if (bmp !in keep) {
                    iter.remove()
                }
            }
        }

        fun cancelAllInteractions() {
            removeCallbacks(initialSnapRunnable)
            mainHandler.removeCallbacks(holdRunnable)
            mainHandler.removeCallbacks(autoScrollRunnable)
            scroller.abortAnimation()
            autoScrollDirection = 0
            candidatePageSlotIndex = -1
            if (isReordering && draggingSlotIndex in 1..pageSlots.size) {
                val slot = pageSlots[draggingSlotIndex - 1]
                slot.root.animate().cancel()
                slot.root.translationX = 0f
                slot.root.scaleX = 1f
                slot.root.scaleY = 1f
                slot.root.elevation = 0f
            }
            for (slot in pageSlots) {
                slot.root.animate().cancel()
                slot.root.translationX = 0f
            }
            isReordering = false
            draggingSlotIndex = -1
            reorderOriginalPages = emptyList()
            reorderOriginalSlots = emptyList()
            reorderOriginalOrder = emptyList()
            reorderOriginalSlotIndex = -1
            resetScrollTouch()
        }

        private fun slotViewAt(slotIdx: Int): View? = when {
            slotIdx == 0 && ::addLeftSlot.isInitialized -> addLeftSlot
            slotIdx in 1..pageSlots.size -> pageSlots[slotIdx - 1].root
            slotIdx == pageSlots.size + 1 && ::addRightSlot.isInitialized -> addRightSlot
            else -> null
        }

        private val totalSlots: Int
            get() = if (::addLeftSlot.isInitialized) pageSlots.size + 2 else 0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(w, h)

            slotWidth = (w * 0.62f).roundToInt().coerceAtLeast(context.dp(180))
            slotGap = context.dp(16)
            stride = slotWidth + slotGap
            sidePad = ((w - slotWidth) / 2f).roundToInt()

            val cardH = (h - context.dp(16)).coerceAtLeast(context.dp(240))
            val cwSpec = MeasureSpec.makeMeasureSpec(slotWidth, MeasureSpec.EXACTLY)
            val chSpec = MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY)
            for (i in 0 until childCount) {
                getChildAt(i).measure(cwSpec, chSpec)
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            val h = b - t
            layoutSlots(w, h)
            if (w > 0 && !isScrolling && !isReordering && scroller.isFinished) {
                val targetX = currentSlotIndex * stride
                if (scrollX != targetX) {
                    scrollTo(targetX, 0)
                }
                applySlotParallaxAndScale()
            }
        }

        private fun layoutSlots(w: Int, h: Int) {
            if (!::addLeftSlot.isInitialized) return
            val topY = context.dp(8)
            val cardH = (h - context.dp(16)).coerceAtLeast(context.dp(240))

            addLeftSlot.layout(sidePad, topY, sidePad + slotWidth, topY + cardH)
            for (i in pageSlots.indices) {
                val xLeft = sidePad + (i + 1) * stride
                pageSlots[i].root.layout(xLeft, topY, xLeft + slotWidth, topY + cardH)
            }
            val rightLeft = sidePad + (pageSlots.size + 1) * stride
            addRightSlot.layout(rightLeft, topY, rightLeft + slotWidth, topY + cardH)
        }

        private fun snapImmediatelyToSlot(slotIdx: Int) {
            if (totalSlots == 0 || width <= 0) return
            currentSlotIndex = slotIdx.coerceIn(0, totalSlots - 1)
            scroller.abortAnimation()
            scrollTo(currentSlotIndex * stride, 0)
            updateFocusedFromSlot(currentSlotIndex)
            applySlotParallaxAndScale()
        }

        private fun snapSmoothlyToSlot(slotIdx: Int) {
            if (totalSlots == 0 || width <= 0) return
            currentSlotIndex = slotIdx.coerceIn(0, totalSlots - 1)
            val targetX = currentSlotIndex * stride
            scroller.abortAnimation()
            if (abs(targetX - scrollX) > 1) {
                scroller.startScroll(scrollX, 0, targetX - scrollX, 0, 220)
                postInvalidateOnAnimation()
            } else {
                scrollTo(targetX, 0)
                applySlotParallaxAndScale()
            }
            updateFocusedFromSlot(currentSlotIndex)
        }

        override fun computeScroll() {
            if (scroller.computeScrollOffset()) {
                scrollTo(scroller.currX, scroller.currY)
                applySlotParallaxAndScale()
                postInvalidateOnAnimation()
            }
        }

        private fun applySlotParallaxAndScale() {
            if (width <= 0 || totalSlots == 0) return
            val viewCenterContent = scrollX + width / 2f
            for (slotIdx in 0 until totalSlots) {
                val view = slotViewAt(slotIdx) ?: continue
                if (isReordering && slotIdx == draggingSlotIndex) continue
                val slotCenter = sidePad + slotIdx * stride + slotWidth / 2f
                val signedDistNorm = ((slotCenter - viewCenterContent) / stride.toFloat()).coerceIn(-1.5f, 1.5f)
                NiagaraMotion.applyCarousel3DTilt(
                    view = view,
                    signedDistNorm = signedDistNorm,
                    maxAngleDeg = 7.5f,
                    minScale = 0.90f,
                    minAlpha = 0.78f,
                )
            }
        }

        private fun updateFocusedFromSlot(slotIdx: Int) {
            if (slotIdx in 1..pages.size) {
                val newKey = pages[slotIdx - 1].key
                if (newKey != focusedPageKey) {
                    focusedPageKey = newKey
                    updateSlotSelectionChrome()
                    rebuildDock()
                }
            }
        }

        private fun updateSlotSelectionChrome() {
            val ui = palette.ui
            for (i in pageSlots.indices) {
                val slot = pageSlots[i]
                val page = pages[i]
                val isFocused = page.key == focusedPageKey
                val isDragged = isReordering && (i + 1) == draggingSlotIndex
                val strokeColor = when {
                    isDragged -> ui.accent
                    isFocused -> ui.accent
                    else -> ui.surfaceStroke
                }
                val strokeW = context.dpFloat(if (isDragged || isFocused) 2f else 1.2f).roundToInt()
                slot.frameCard.background = GradientDrawable().apply {
                    cornerRadius = context.dpFloat(22)
                    setColor(if (ui.isDark) 0x58191B23 else 0x66FDFBFF)
                    setStroke(strokeW, strokeColor)
                }
                slot.headerLabel.setTextColor(if (isFocused) ui.accent else ui.onSurfaceMuted)
                if (page.isHome) {
                    slot.homeIcon?.setImageDrawable(
                        NiagaraIcons.create(
                            NiagaraIcons.Kind.HOME,
                            if (isFocused) ui.accent else ui.onSurface,
                        ),
                    )
                }
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (isReordering) {
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                    finishReorder(cancelled = ev.actionMasked == MotionEvent.ACTION_CANCEL)
                }
                return true
            }

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!scroller.isFinished) scroller.abortAnimation()
                    activePointerId = ev.getPointerId(0)
                    downX = ev.x
                    downY = ev.y
                    lastMotionX = ev.x
                    downScrollX = scrollX
                    isScrolling = false
                    initVelocityTracker(ev)

                    val hitIdx = findSlotAtContentX(ev.x + scrollX)
                    candidatePageSlotIndex = if (hitIdx in 1..pages.size) {
                        val slot = pageSlots[hitIdx - 1]
                        val onDelete = slot.deleteBtn?.let { btn ->
                            isPointOverDescendant(slot.root, btn, ev.x + scrollX - slot.root.left, ev.y - slot.root.top)
                        } ?: false
                        if (onDelete) -1 else hitIdx
                    } else {
                        -1
                    }
                    mainHandler.removeCallbacks(holdRunnable)
                    if (candidatePageSlotIndex in 1..pages.size) {
                        mainHandler.postDelayed(holdRunnable, longPressTimeout)
                    }
                    return false
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    candidatePageSlotIndex = -1
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    onSecondaryPointerUp(ev)
                }

                MotionEvent.ACTION_MOVE -> {
                    if (isScrolling || isReordering) return true
                    val idx = ev.findPointerIndex(activePointerId)
                    if (idx < 0) return false
                    val x = ev.getX(idx)
                    val y = ev.getY(idx)
                    val dx = x - downX
                    val dy = y - downY
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.1f) {
                        mainHandler.removeCallbacks(holdRunnable)
                        candidatePageSlotIndex = -1
                        isScrolling = true
                        lastMotionX = x
                        addVelocityMovement(ev)
                        return true
                    } else if (hypot(dx, dy) > touchSlop) {
                        mainHandler.removeCallbacks(holdRunnable)
                        candidatePageSlotIndex = -1
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    candidatePageSlotIndex = -1
                    if (!isScrolling && !isReordering) {
                        resetScrollTouch()
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            initVelocityTracker(event)

            if (isReordering) {
                return handleReorderTouch(event)
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> return true

                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx < 0) return true
                    val x = event.getX(idx)
                    val dxFromDown = x - downX
                    if (!isScrolling && abs(dxFromDown) > touchSlop) {
                        mainHandler.removeCallbacks(holdRunnable)
                        candidatePageSlotIndex = -1
                        isScrolling = true
                    }
                    if (isScrolling) {
                        val delta = lastMotionX - x
                        lastMotionX = x
                        val maxScroll = (totalSlots - 1).coerceAtLeast(0) * stride
                        val nextScroll = (scrollX + delta.roundToInt()).coerceIn(0, maxScroll)
                        scrollTo(nextScroll, 0)
                        applySlotParallaxAndScale()
                        val nearest = if (stride > 0) {
                            ((scrollX + stride / 2f) / stride).toInt().coerceIn(0, totalSlots - 1)
                        } else {
                            currentSlotIndex
                        }
                        if (nearest in 1..pages.size) {
                            updateFocusedFromSlot(nearest)
                        }
                    }
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    onSecondaryPointerUp(event)
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    candidatePageSlotIndex = -1
                    if (isScrolling) {
                        val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                        val targetSlot = if (stride > 0) {
                            if (!isCancel) {
                                val tracker = velocityTracker
                                tracker?.computeCurrentVelocity(1000)
                                val vx = tracker?.xVelocity ?: 0f
                                if (abs(vx) >= minFlingVelocity) {
                                    if (vx < 0f) {
                                        val floorSlot = scrollX / stride
                                        (floorSlot + 1).coerceIn(0, totalSlots - 1)
                                    } else {
                                        val ceilSlot = (scrollX + stride - 1) / stride
                                        (ceilSlot - 1).coerceIn(0, totalSlots - 1)
                                    }
                                } else {
                                    ((scrollX + stride / 2f) / stride).toInt().coerceIn(0, totalSlots - 1)
                                }
                            } else {
                                ((scrollX + stride / 2f) / stride).toInt().coerceIn(0, totalSlots - 1)
                            }
                        } else {
                            currentSlotIndex
                        }
                        resetScrollTouch()
                        snapSmoothlyToSlot(targetSlot)
                    } else {
                        resetScrollTouch()
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            val hitIdx = findSlotAtContentX(event.x + scrollX)
                            if (hitIdx < 0) {
                                dismiss(notifyDismissed = true)
                            }
                        }
                    }
                }
            }
            return true
        }

        private fun startReorder(slotIdx: Int) {
            val slot = pageSlots.getOrNull(slotIdx - 1) ?: return
            isReordering = true
            draggingSlotIndex = slotIdx
            isScrolling = false
            reorderOriginalPages = ArrayList(pages)
            reorderOriginalSlots = ArrayList(pageSlots)
            reorderOriginalOrder = pages.map { it.key }
            reorderOriginalSlotIndex = slotIdx
            dragFingerOffsetFromLeft = (downX + downScrollX) - slot.root.left
            lastMotionX = downX

            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            slot.root.bringToFront()
            slot.root.elevation = context.dpFloat(16)
            if (NiagaraMotion.areAnimationsEnabled(slot.root)) {
                NiagaraMotion.ensureCameraDistance(slot.root)
                slot.root.animate()
                    .scaleX(1.05f)
                    .scaleY(1.05f)
                    .rotationY(0f)
                    .alpha(1f)
                    .setDuration(130L)
                    .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
                    .start()
            } else {
                slot.root.scaleX = 1.05f
                slot.root.scaleY = 1.05f
                slot.root.rotationY = 0f
                slot.root.alpha = 1f
            }
            focusedPageKey = pages[slotIdx - 1].key
            updateSlotSelectionChrome()
            rebuildDock()
        }

        private fun handleReorderTouch(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val idx = ev.findPointerIndex(activePointerId)
                    val x = if (idx >= 0) ev.getX(idx) else ev.x
                    lastMotionX = x
                    updateDraggedCardPosition(x)
                    updateEdgeAutoScroll(x)
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    val pointerIdx = ev.actionIndex
                    if (ev.getPointerId(pointerIdx) == activePointerId) {
                        val newIdx = if (pointerIdx == 0) 1 else 0
                        if (newIdx < ev.pointerCount) {
                            val slot = pageSlots.getOrNull(draggingSlotIndex - 1)
                            val newX = ev.getX(newIdx)
                            if (slot != null) {
                                val currentLeftContent = slot.root.left + slot.root.translationX
                                dragFingerOffsetFromLeft = (newX + scrollX) - currentLeftContent
                            }
                            lastMotionX = newX
                            activePointerId = ev.getPointerId(newIdx)
                        }
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    finishReorder(cancelled = ev.actionMasked == MotionEvent.ACTION_CANCEL)
                }
            }
            return true
        }

        private fun updateDraggedCardPosition(fingerX: Float) {
            val slot = pageSlots.getOrNull(draggingSlotIndex - 1) ?: return
            val desiredLeftContent = (fingerX + scrollX) - dragFingerOffsetFromLeft
            val minLeft = sidePad + stride - slotWidth * 0.25f
            val maxLeft = sidePad + pages.size * stride + slotWidth * 0.25f
            val clampedLeft = desiredLeftContent.coerceIn(minLeft, maxLeft)
            slot.root.translationX = clampedLeft - slot.root.left
            if (NiagaraMotion.areAnimationsEnabled(slot.root)) {
                NiagaraMotion.ensureCameraDistance(slot.root)
                val velocityTilt = ((clampedLeft - slot.root.left) / (slotWidth.coerceAtLeast(1) * 0.45f))
                    .coerceIn(-1f, 1f)
                slot.root.rotation = velocityTilt * 2.2f
                slot.root.rotationY = velocityTilt * 4.5f
            }

            val dragCenter = clampedLeft + slotWidth / 2f
            val currentSlotCenter = sidePad + draggingSlotIndex * stride + slotWidth / 2f
            val threshold = stride * 0.45f
            val leftNeighbor = draggingSlotIndex - 1
            val rightNeighbor = draggingSlotIndex + 1

            if (leftNeighbor >= 1 && dragCenter < currentSlotCenter - threshold) {
                swapPageSlots(draggingSlotIndex, leftNeighbor, clampedLeft)
                return
            }
            if (rightNeighbor <= pages.size && dragCenter > currentSlotCenter + threshold) {
                swapPageSlots(draggingSlotIndex, rightNeighbor, clampedLeft)
            }
        }

        private fun swapPageSlots(fromSlotIdx: Int, toSlotIdx: Int, dragCardLeftContent: Float) {
            val fromPageIdx = fromSlotIdx - 1
            val toPageIdx = toSlotIdx - 1
            if (fromPageIdx !in pages.indices || toPageIdx !in pages.indices) return

            val displacedSlot = pageSlots[toPageIdx]
            val displacedOldLeft = displacedSlot.root.left

            val movedPage = pages.removeAt(fromPageIdx)
            pages.add(toPageIdx, movedPage)

            val movedSlot = pageSlots.removeAt(fromPageIdx)
            pageSlots.add(toPageIdx, movedSlot)

            draggingSlotIndex = toSlotIdx
            currentSlotIndex = toSlotIdx
            focusedPageKey = movedPage.key

            layoutSlots(width, height)

            // Keep dragged card glued smoothly under finger without flicker
            movedSlot.root.translationX = dragCardLeftContent - movedSlot.root.left
            movedSlot.root.bringToFront()

            // Smoothly slide displaced neighbor into its new slot
            val shift = (displacedOldLeft - displacedSlot.root.left).toFloat()
            displacedSlot.root.animate().cancel()
            displacedSlot.root.translationX = shift
            displacedSlot.root.animate()
                .translationX(0f)
                .setDuration(160L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        private fun updateEdgeAutoScroll(fingerX: Float) {
            val edgeZone = context.dpFloat(56)
            val newDir = when {
                fingerX < edgeZone && scrollX > stride -> -1
                fingerX > width - edgeZone && scrollX < pages.size * stride -> 1
                else -> 0
            }
            if (newDir != autoScrollDirection) {
                autoScrollDirection = newDir
                mainHandler.removeCallbacks(autoScrollRunnable)
                if (newDir != 0) {
                    mainHandler.post(autoScrollRunnable)
                }
            }
        }

        private fun finishReorder(cancelled: Boolean) {
            mainHandler.removeCallbacks(autoScrollRunnable)
            autoScrollDirection = 0
            val origPages = reorderOriginalPages
            val origSlots = reorderOriginalSlots
            val origOrder = reorderOriginalOrder
            val origSlotIdx = reorderOriginalSlotIndex
            reorderOriginalPages = emptyList()
            reorderOriginalSlots = emptyList()
            reorderOriginalOrder = emptyList()
            reorderOriginalSlotIndex = -1

            var finalSlotIdx = draggingSlotIndex
            isReordering = false
            draggingSlotIndex = -1
            resetScrollTouch()

            val shouldRevert = cancelled && origPages.size == pages.size && origSlots.size == pageSlots.size
            if (shouldRevert) {
                pages.clear()
                pages.addAll(origPages)
                pageSlots.clear()
                pageSlots.addAll(origSlots)
                for (slot in pageSlots) {
                    slot.root.animate().cancel()
                    slot.root.translationX = 0f
                    slot.root.rotationY = 0f
                    slot.root.rotation = 0f
                    slot.root.elevation = 0f
                }
                layoutSlots(width, height)
                finalSlotIdx = origSlotIdx.coerceIn(1, pages.size.coerceAtLeast(1))
                focusedPageKey = pages.getOrNull(finalSlotIdx - 1)?.key
            }

            val slot = pageSlots.getOrNull(finalSlotIdx - 1)
            if (slot != null) {
                slot.root.elevation = 0f
                slot.root.animate()
                    .translationX(0f)
                    .rotationY(0f)
                    .rotation(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(NiagaraMotion.SPRING_SETTLE)
                    .start()
            }

            updateCardContentDescriptions()
            snapSmoothlyToSlot(finalSlotIdx)
            updateSlotSelectionChrome()
            rebuildDock()

            if (!shouldRevert) {
                val newOrder = pages.map { it.key }
                if (newOrder != origOrder) {
                    callbacks.onPagesReordered(newOrder)
                }
            }
        }

        private fun updateCardContentDescriptions() {
            val homeIdx = pages.indexOfFirst { it.isHome }
            for (i in pages.indices) {
                val page = pages[i]
                val updatedTitle = when {
                    page.isHome -> context.getString(R.string.overview_home_label)
                    homeIdx >= 0 -> context.getString(
                        if (i < homeIdx) R.string.space_title_left else R.string.space_title_right,
                    )
                    else -> page.title
                }
                if (updatedTitle != page.title) {
                    pages[i] = page.copy(title = updatedTitle)
                }
                pageSlots.getOrNull(i)?.root?.contentDescription =
                    context.getString(R.string.overview_card_desc_fmt, updatedTitle)
            }
        }

        private fun onSecondaryPointerUp(ev: MotionEvent) {
            val pointerIdx = ev.actionIndex
            if (ev.getPointerId(pointerIdx) == activePointerId) {
                val newIdx = if (pointerIdx == 0) 1 else 0
                if (newIdx < ev.pointerCount) {
                    val newX = ev.getX(newIdx)
                    downX = newX
                    downY = ev.getY(newIdx)
                    lastMotionX = newX
                    activePointerId = ev.getPointerId(newIdx)
                    velocityTracker?.clear()
                }
            }
        }

        private fun findSlotAtContentX(contentX: Float): Int {
            for (slotIdx in 0 until totalSlots) {
                val view = slotViewAt(slotIdx) ?: continue
                val left = view.left + view.translationX
                val right = view.right + view.translationX
                if (contentX in left..right) return slotIdx
            }
            return -1
        }

        private fun isPointOverDescendant(root: ViewGroup, target: View, localX: Float, localY: Float): Boolean {
            if (target.visibility != View.VISIBLE) return false
            var xOffset = 0f
            var yOffset = 0f
            var cur: View? = target
            while (cur != null && cur !== root) {
                xOffset += cur.left
                yOffset += cur.top
                cur = cur.parent as? View
            }
            if (cur !== root) return false
            return localX in xOffset..(xOffset + target.width) &&
                localY in yOffset..(yOffset + target.height)
        }

        private fun initVelocityTracker(ev: MotionEvent) {
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain()
            }
            velocityTracker?.addMovement(ev)
        }

        private fun addVelocityMovement(ev: MotionEvent) {
            velocityTracker?.addMovement(ev)
        }

        private fun resetScrollTouch() {
            isScrolling = false
            activePointerId = MotionEvent.INVALID_POINTER_ID
            velocityTracker?.recycle()
            velocityTracker = null
        }

        private fun buildPageSlot(page: OverviewPage): PageCardSlot {
            val ui = palette.ui

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = context.getString(R.string.overview_card_desc_fmt, page.title)
            }

            val topChrome = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(6), 0, context.dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(36),
                ).apply {
                    bottomMargin = context.dp(6)
                }
            }

            var homeIconView: ImageView? = null
            var deleteBtn: ImageView? = null
            val headerLabel: TextView

            if (page.isHome) {
                homeIconView = ImageView(context).apply {
                    contentDescription = context.getString(R.string.overview_home_badge_desc)
                    setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.HOME, ui.onSurface))
                    layoutParams = LinearLayout.LayoutParams(context.dp(18), context.dp(18)).apply {
                        marginEnd = context.dp(6)
                    }
                }
                headerLabel = TextView(context).apply {
                    setText(R.string.overview_home_label)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurface)
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                topChrome.addView(homeIconView)
                topChrome.addView(headerLabel)
            } else {
                val space = page.spaceConfig
                val badgeText = if (space?.placementMode == PlacementMode.FREEFORM) {
                    context.getString(R.string.overview_dock_freeform)
                } else {
                    val cols = space?.gridCols ?: SpacePageConfig.DEFAULT_GRID_COLS
                    val rows = space?.gridRows ?: SpacePageConfig.DEFAULT_GRID_ROWS
                    "${context.getString(R.string.overview_dock_snap)} \u00B7 $cols\u00D7$rows"
                }
                headerLabel = TextView(context).apply {
                    text = badgeText
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                deleteBtn = ImageView(context).apply {
                    contentDescription = context.getString(R.string.overview_remove_space_desc)
                    setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.TRASH, ui.danger))
                    background = NiagaraChrome.ripplePill(
                        fillColor = Color.TRANSPARENT,
                        rippleColor = ui.ripple,
                        radiusPx = context.dpFloat(20),
                        focusColor = ui.danger,
                    )
                    setPadding(context.dp(9), context.dp(9), context.dp(9), context.dp(9))
                    layoutParams = LinearLayout.LayoutParams(context.dp(38), context.dp(38))
                    setOnClickListener {
                        if (space != null && !isReordering) {
                            callbacks.onRemoveSpace(space.id)
                        }
                    }
                }.also { NiagaraMotion.attachPressScale(it, 0.90f) }
                topChrome.addView(headerLabel)
                topChrome.addView(deleteBtn)
            }
            root.addView(topChrome)

            val cornerPx = context.dpFloat(22)
            val frameCard = FrameLayout(context).apply {
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                    }
                }
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
                setOnClickListener {
                    if (!isReordering && !isScrolling) {
                        dismiss(notifyDismissed = false)
                        callbacks.onSelectPage(page.key)
                    }
                }
            }

            val previewImage = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(page.preview)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            frameCard.addView(previewImage)
            root.addView(frameCard)

            return PageCardSlot(root, frameCard, previewImage, headerLabel, homeIconView, deleteBtn)
        }

        private fun buildAddCard(side: SpaceSide): View {
            val ui = palette.ui
            val strokeColor = if (ui.isDark) 0x52B2C5FF else 0x423859B4
            val fillColor = if (ui.isDark) 0x2E191B23 else 0x52FDFBFF

            val wrapper = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = context.getString(
                    if (side == SpaceSide.LEFT) R.string.action_add_space_left else R.string.action_add_space_right,
                )
            }
            wrapper.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(1, context.dp(42))
                },
            )

            val cornerPx = context.dpFloat(22)
            val card = object : FrameLayout(context) {
                private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = context.dpFloat(1.5)
                    color = strokeColor
                    pathEffect = DashPathEffect(floatArrayOf(context.dpFloat(8), context.dpFloat(6)), 0f)
                }
                private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = fillColor
                }
                private val rect = RectF()

                override fun onDraw(canvas: Canvas) {
                    val inset = context.dpFloat(1)
                    rect.set(inset, inset, width - inset, height - inset)
                    canvas.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                    canvas.drawRoundRect(rect, cornerPx, cornerPx, dashPaint)
                    super.onDraw(canvas)
                }
            }.apply {
                setWillNotDraw(false)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
                setOnClickListener {
                    if (!isReordering && !isScrolling) {
                        callbacks.onAddSpace(side)
                    }
                }
            }.also { NiagaraMotion.attach3DTilt(it, maxTiltDeg = 4.5f, pressedScale = 0.975f) }

            val centerCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                )
            }
            val plusCircle = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ui.accentContainer)
                }
                layoutParams = LinearLayout.LayoutParams(context.dp(52), context.dp(52))
                addView(
                    ImageView(context).apply {
                        setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.PLUS, ui.accent))
                        layoutParams = FrameLayout.LayoutParams(context.dp(24), context.dp(24), Gravity.CENTER)
                    },
                )
            }
            val label = TextView(context).apply {
                setText(if (side == SpaceSide.LEFT) R.string.overview_add_left else R.string.overview_add_right)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                gravity = Gravity.CENTER
                setPadding(0, context.dp(12), 0, 0)
            }
            centerCol.addView(plusCircle)
            centerCol.addView(label)
            card.addView(centerCol)
            wrapper.addView(card)
            return wrapper
        }
    }

    private class PageCardSlot(
        val root: LinearLayout,
        val frameCard: FrameLayout,
        val previewImage: ImageView,
        val headerLabel: TextView,
        val homeIcon: ImageView?,
        val deleteBtn: ImageView?,
    )
}
