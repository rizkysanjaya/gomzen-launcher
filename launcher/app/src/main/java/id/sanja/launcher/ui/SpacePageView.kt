/*
 * Header Doc:
 * - Purpose: Customizable Left/Right Space canvas supporting hold-to-add apps/widgets, drag-and-drop icons, and interactive 4-handle Move/Resize in Snap-to-grid or Freeform mode.
 * - Used by: HomeActivity (inside HomeWorkspacePager).
 * - Dependencies: SpacePageModel, HomeLayoutConfig, AppRepository, IconLoader, WidgetHostManager, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, Tokens, strings.xml.
 * - Public entries: SpacePageView (Callbacks, spaceId, isEditingOrDragging, updateConfig, updateApps, applyPalette, applyAppTypeface, applyAppIconSizeDp, updateInsets, enterEditMode, exitEditMode, onSizeChanged).
 * - Side effects: Renders hosted AppWidgets and app icons (with friendly fallback labels for uninstalled apps); recomputes icon sizing on layout/rotation size changes; dynamically docks editBar top/bottom based on edited item bounds; skips updateAppWidgetSize IPC while actively editing and caches last-sent widget pixel size; reuses scratch RectFs during draw/touch; clears widget long-press callbacks and handlers/animators on detach.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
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
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.model.HomeLayoutConfig
import id.sanja.launcher.model.PlacementMode
import id.sanja.launcher.model.SpaceItem
import id.sanja.launcher.model.SpacePageConfig
import id.sanja.launcher.widget.LauncherWidgetHostView
import id.sanja.launcher.widget.WidgetHostManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class SpacePageView(
    context: Context,
    private var config: SpacePageConfig,
    private val iconLoader: IconLoader,
    private val widgetHostManager: WidgetHostManager,
    private val isDoubleTapLockEnabled: () -> Boolean,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onEmptySpaceLongPress(spaceId: String, tapXFrac: Float, tapYFrac: Float)
        fun onSpaceItemLongPress(spaceId: String, item: SpaceItem)
        fun onItemUpdated(spaceId: String, item: SpaceItem)
        fun onRemoveItem(spaceId: String, item: SpaceItem)
        fun onTogglePlacementMode(spaceId: String)
        fun onAppClick(app: AppRepository.InstalledApp, source: View)
        fun onDoubleTapEmptySpace()
    }

    private enum class HandleEdge {
        NONE,
        BODY,
        LEFT,
        TOP,
        RIGHT,
        BOTTOM,
    }

    val spaceId: String
        get() = config.id

    val isEditingOrDragging: Boolean
        get() = draggingItem != null || editingItemId != null

    private val density = resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val doubleTapSlop = viewConfig.scaledDoubleTapSlop.toFloat()
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var palette = WallpaperTheme.Palette(
        isDarkWallpaper = true,
        primary = Tokens.TEXT_LIGHT,
        muted = Tokens.TEXT_LIGHT_MUTED,
        shadowColor = Tokens.SHADOW_FOR_LIGHT_TEXT,
        shadowDy = Tokens.SHADOW_DY,
        shadowRadius = Tokens.SHADOW_RADIUS,
    )
    private var appsByKey: Map<String, AppRepository.InstalledApp> = emptyMap()
    private var appTypeface: Typeface = LauncherFonts.ui(context)
    private var appIconSizeDp: Int = HomeLayoutConfig.DEFAULT_ICON_SIZE_DP
    private var topInset = 0
    private var bottomInset = 0

    private val itemViews = LinkedHashMap<String, View>()
    private val lastWidgetSizePx = HashMap<Int, Long>()

    private val scratchCanvasRect = RectF()
    private val scratchItemRect = RectF()
    private val scratchRawRect = RectF()
    private val scratchFrameRect = RectF()
    private val scratchNormalizedRect = RectF()

    private val dropRemovePill: TextView
    private val editBar: LinearLayout
    private val editModeToggle: TextView
    private val editDoneBtn: TextView
    private val gridGuideView: GridGuideView

    // Empty-space long-press & double-tap tracking
    private var emptyDownX = 0f
    private var emptyDownY = 0f
    private var emptyDownTime = 0L
    private var emptyPending = false
    private var emptyLongPressFired = false
    private var lastEmptyTapTime = 0L
    private var lastEmptyTapX = 0f
    private var lastEmptyTapY = 0f

    // Direct icon hold-and-drag state
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var iconCandidateItem: SpaceItem? = null
    private var iconCandidateView: View? = null
    private var iconDownX = 0f
    private var iconDownY = 0f
    private var draggingItem: SpaceItem? = null
    private var draggingView: View? = null
    private var dragMoved = false
    private var dragStartLeftPx = 0f
    private var dragStartTopPx = 0f
    private var dragPreviewRect = RectF()
    private var overDropRemove = false

    // Interactive Move / Resize frame state
    private var editingItemId: String? = null
    private var editWorkingRect = RectF() // fractional 0..1 inside canvasRect
    private var editDragEdge = HandleEdge.NONE
    private var editDownX = 0f
    private var editDownY = 0f
    private var editStartRect = RectF()
    private var touchingEditBar = false

    private val emptyLongPressRunnable = Runnable {
        if (!emptyPending) return@Runnable
        emptyPending = false
        emptyLongPressFired = true
        val canvas = computeCanvasRect()
        val xFrac = ((emptyDownX - canvas.left) / canvas.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
        val yFrac = ((emptyDownY - canvas.top) / canvas.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        callbacks.onEmptySpaceLongPress(config.id, xFrac, yFrac)
    }

    private val iconHoldRunnable = Runnable {
        val item = iconCandidateItem ?: return@Runnable
        val view = iconCandidateView ?: return@Runnable
        iconCandidateItem = null
        iconCandidateView = null
        startIconDrag(item, view)
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        gridGuideView = GridGuideView(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        addView(gridGuideView)

        dropRemovePill = TextView(context).apply {
            setText(R.string.space_drop_remove)
            visibility = View.GONE
            elevation = context.dpFloat(12)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(22), context.dp(10), context.dp(22), context.dp(10))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            )
        }
        addView(dropRemovePill)

        editBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            isClickable = true
            elevation = context.dpFloat(12)
            setPadding(context.dp(14), context.dp(8), context.dp(10), context.dp(8))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            )
        }
        editModeToggle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = context.dp(4)
            }
            setOnClickListener { callbacks.onTogglePlacementMode(config.id) }
        }
        editDoneBtn = TextView(context).apply {
            setText(R.string.move_widget_done)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(context)
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
            setOnClickListener { exitEditMode(commit = true) }
        }
        editBar.addView(editModeToggle)
        editBar.addView(editDoneBtn)
        addView(editBar)

        syncViews()
    }

    fun updateConfig(newConfig: SpacePageConfig) {
        val editingId = editingItemId
        config = newConfig
        if (editingId != null) {
            val found = config.items.firstOrNull { it.id == editingId }
            if (found == null) {
                exitEditMode(commit = false)
            } else if (editDragEdge == HandleEdge.NONE) {
                editWorkingRect.set(
                    found.xFrac,
                    found.yFrac,
                    found.xFrac + found.wFrac,
                    found.yFrac + found.hFrac,
                )
            }
        }
        syncViews()
        refreshEditChrome()
        requestLayout()
    }

    fun updateApps(apps: List<AppRepository.InstalledApp>) {
        appsByKey = apps.associateBy { it.key }
        syncViews()
        requestLayout()
    }

    fun applyPalette(newPalette: WallpaperTheme.Palette) {
        palette = newPalette
        syncViews()
        refreshEditChrome()
        gridGuideView.invalidate()
    }

    fun applyAppTypeface(tf: Typeface) {
        if (appTypeface === tf) return
        appTypeface = tf
        syncViews()
    }

    fun applyAppIconSizeDp(sizeDp: Int) {
        val clamped = sizeDp.coerceIn(HomeLayoutConfig.MIN_ICON_SIZE_DP, HomeLayoutConfig.MAX_ICON_SIZE_DP)
        if (appIconSizeDp == clamped) return
        appIconSizeDp = clamped
        syncViews()
        requestLayout()
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        (dropRemovePill.layoutParams as? LayoutParams)?.let {
            it.topMargin = topInset + context.dp(10)
            dropRemovePill.layoutParams = it
        }
        (editBar.layoutParams as? LayoutParams)?.let {
            it.bottomMargin = bottomInset + context.dp(28)
            editBar.layoutParams = it
        }
        requestLayout()
        gridGuideView.invalidate()
    }

    fun enterEditMode(itemId: String) {
        val item = config.items.firstOrNull { it.id == itemId } ?: return
        cancelAllPending()
        editingItemId = itemId
        editWorkingRect.set(
            item.xFrac,
            item.yFrac,
            item.xFrac + item.wFrac,
            item.yFrac + item.hFrac,
        )
        editDragEdge = HandleEdge.NONE
        refreshEditChrome()
        requestLayout()
        gridGuideView.invalidate()
    }

    fun exitEditMode(commit: Boolean) {
        val itemId = editingItemId ?: return
        editingItemId = null
        editDragEdge = HandleEdge.NONE
        val item = config.items.firstOrNull { it.id == itemId }
        if (commit && item != null) {
            val finalized = normalizeRectForMode(editWorkingRect)
            val updated = item.withBounds(
                xFrac = finalized.left,
                yFrac = finalized.top,
                wFrac = finalized.width(),
                hFrac = finalized.height(),
            )
            callbacks.onItemUpdated(config.id, updated)
        } else {
            syncViews()
            requestLayout()
        }
        refreshEditChrome()
        gridGuideView.invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rebindWidgetLongPress()
    }

    override fun onDetachedFromWindow() {
        cancelAllPending()
        activePointerId = MotionEvent.INVALID_POINTER_ID
        draggingView?.animate()?.cancel()
        draggingView?.apply {
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
        }
        draggingItem = null
        draggingView = null
        dragMoved = false
        overDropRemove = false
        dropRemovePill.visibility = View.GONE
        editingItemId = null
        editDragEdge = HandleEdge.NONE
        touchingEditBar = false
        editBar.visibility = View.GONE
        for (v in itemViews.values) {
            v.animate().cancel()
            val hostView = (v as? ViewGroup)?.getChildAt(0) as? LauncherWidgetHostView
            hostView?.onWidgetLongPress = null
        }
        lastWidgetSizePx.clear()
        super.onDetachedFromWindow()
    }

    private fun rebindWidgetLongPress() {
        for (item in config.items) {
            if (item is SpaceItem.Widget) {
                val container = itemViews[item.id] as? ViewGroup ?: continue
                val hostView = container.getChildAt(0) as? LauncherWidgetHostView ?: continue
                hostView.onWidgetLongPress = {
                    if (editingItemId == null && draggingItem == null) {
                        callbacks.onSpaceItemLongPress(config.id, item)
                    }
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && (w != oldw || h != oldh)) {
            syncViews()
            post { requestLayout() }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val canvas = computeCanvasRectForSize(w, h)
        val cw = canvas.width().coerceAtLeast(1f)
        val ch = canvas.height().coerceAtLeast(1f)

        for (item in config.items) {
            val view = itemViews[item.id] ?: continue
            val fracRect = activeRectForItem(item)
            val iw = (fracRect.width() * cw).roundToInt().coerceAtLeast(context.dp(32))
            val ih = (fracRect.height() * ch).roundToInt().coerceAtLeast(context.dp(32))
            view.measure(
                MeasureSpec.makeMeasureSpec(iw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(ih, MeasureSpec.EXACTLY),
            )
        }

        val wrapW = MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST)
        val wrapH = MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST)
        dropRemovePill.measure(wrapW, wrapH)
        editBar.measure(wrapW, wrapH)
        gridGuideView.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = right - left
        val h = bottom - top
        val canvas = computeCanvasRectForSize(w, h)
        val cw = canvas.width().coerceAtLeast(1f)
        val ch = canvas.height().coerceAtLeast(1f)

        gridGuideView.layout(0, 0, w, h)

        for (item in config.items) {
            val view = itemViews[item.id] ?: continue
            if (draggingItem?.id == item.id) continue
            val fracRect = activeRectForItem(item)
            val il = (canvas.left + fracRect.left * cw).roundToInt()
            val it = (canvas.top + fracRect.top * ch).roundToInt()
            val ir = (canvas.left + fracRect.right * cw).roundToInt()
            val ib = (canvas.top + fracRect.bottom * ch).roundToInt()
            view.layout(il, it, ir, ib)

            if (item is SpaceItem.Widget && editingItemId != item.id) {
                val hostView = (view as? ViewGroup)?.getChildAt(0) as? LauncherWidgetHostView
                if (hostView != null) {
                    val iw = ir - il
                    val ih = ib - it
                    val packed = (iw.toLong() shl 32) or (ih.toLong() and 0xFFFFFFFFL)
                    if (lastWidgetSizePx[item.appWidgetId] != packed) {
                        lastWidgetSizePx[item.appWidgetId] = packed
                        widgetHostManager.updateViewSize(hostView, iw, ih)
                    }
                }
            }
        }

        val pw = dropRemovePill.measuredWidth
        val ph = dropRemovePill.measuredHeight
        val pl = ((w - pw) / 2f).roundToInt()
        val pt = topInset + context.dp(10)
        dropRemovePill.layout(pl, pt, pl + pw, pt + ph)

        val bw = editBar.measuredWidth
        val bh = editBar.measuredHeight
        val bl = ((w - bw) / 2f).roundToInt()
        val bt = if (editingItemId != null && editWorkingRect.bottom > 0.72f) {
            topInset + context.dp(12)
        } else {
            h - bottomInset - context.dp(28) - bh
        }
        editBar.layout(bl, bt, bl + bw, bt + bh)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (editingItemId != null) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchingEditBar = isPointInsideView(editBar, ev.x, ev.y)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasBar = touchingEditBar
                    touchingEditBar = false
                    if (wasBar) return false
                }
            }
            return !touchingEditBar
        }
        if (draggingItem != null) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                finishIconDrag(isCancel = ev.actionMasked == MotionEvent.ACTION_CANCEL)
            }
            return true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                emptyLongPressFired = false
                val hitEntry = findItemAt(ev.x, ev.y)
                if (hitEntry == null) {
                    cancelIconHold()
                    emptyPending = true
                    emptyDownX = ev.x
                    emptyDownY = ev.y
                    emptyDownTime = ev.eventTime
                    mainHandler.postDelayed(emptyLongPressRunnable, longPressTimeout)
                } else {
                    cancelEmptyPending()
                    val (item, view) = hitEntry
                    if (item is SpaceItem.AppIcon) {
                        iconCandidateItem = item
                        iconCandidateView = view
                        iconDownX = ev.x
                        iconDownY = ev.y
                        mainHandler.postDelayed(iconHoldRunnable, longPressTimeout)
                    } else {
                        cancelIconHold()
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelAllPending()
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                if (emptyPending && hypot(x - emptyDownX, y - emptyDownY) > touchSlop) {
                    cancelEmptyPending()
                }
                if (iconCandidateItem != null && hypot(x - iconDownX, y - iconDownY) > touchSlop) {
                    cancelIconHold()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                val wasEmpty = emptyPending
                cancelEmptyPending()
                cancelIconHold()
                if (ev.actionMasked == MotionEvent.ACTION_UP && wasEmpty && !emptyLongPressFired) {
                    handleEmptyTapUp(ev)
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (editingItemId != null) {
            return handleEditTouch(event)
        }
        if (draggingItem != null) {
            return handleIconDragTouch(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (emptyPending && hypot(x - emptyDownX, y - emptyDownY) > touchSlop) {
                    cancelEmptyPending()
                }
                if (iconCandidateItem != null && hypot(x - iconDownX, y - iconDownY) > touchSlop) {
                    cancelIconHold()
                }
            }

            MotionEvent.ACTION_UP -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                val wasEmpty = emptyPending
                cancelEmptyPending()
                cancelIconHold()
                if (wasEmpty && !emptyLongPressFired) {
                    handleEmptyTapUp(event)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                cancelEmptyPending()
                cancelIconHold()
            }
        }
        return true
    }

    private fun handleEmptyTapUp(ev: MotionEvent) {
        val isShortTap = (ev.eventTime - emptyDownTime) < longPressTimeout &&
            hypot(ev.x - emptyDownX, ev.y - emptyDownY) <= touchSlop
        if (!isDoubleTapLockEnabled() || !isShortTap) {
            lastEmptyTapTime = 0L
            return
        }
        val dt = ev.eventTime - lastEmptyTapTime
        val dist = hypot(ev.x - lastEmptyTapX, ev.y - lastEmptyTapY)
        if (lastEmptyTapTime > 0L && dt in 0..doubleTapTimeout && dist <= doubleTapSlop) {
            lastEmptyTapTime = 0L
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            callbacks.onDoubleTapEmptySpace()
        } else {
            lastEmptyTapTime = ev.eventTime
            lastEmptyTapX = ev.x
            lastEmptyTapY = ev.y
        }
    }

    private fun startIconDrag(item: SpaceItem, view: View) {
        draggingItem = item
        draggingView = view
        dragMoved = false
        dragStartLeftPx = view.left.toFloat()
        dragStartTopPx = view.top.toFloat()
        dragPreviewRect.set(item.xFrac, item.yFrac, item.xFrac + item.wFrac, item.yFrac + item.hFrac)
        overDropRemove = false

        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        view.bringToFront()
        gridGuideView.bringToFront()
        dropRemovePill.bringToFront()
        updateDropRemoveStyle(active = false)
        dropRemovePill.visibility = View.VISIBLE

        view.animate().scaleX(1.08f).scaleY(1.08f).alpha(0.92f).setDuration(100L).start()
        gridGuideView.invalidate()
    }

    private fun handleIconDragTouch(ev: MotionEvent): Boolean {
        val item = draggingItem ?: return false
        val view = draggingView ?: return false
        val canvas = computeCanvasRect()
        val cw = canvas.width().coerceAtLeast(1f)
        val ch = canvas.height().coerceAtLeast(1f)

        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                val dx = x - iconDownX
                val dy = y - iconDownY
                if (!dragMoved && hypot(dx, dy) > touchSlop) {
                    dragMoved = true
                }
                val newLeft = (dragStartLeftPx + dx).roundToInt()
                val newTop = (dragStartTopPx + dy).roundToInt()
                view.layout(newLeft, newTop, newLeft + view.width, newTop + view.height)

                val rawX = (newLeft - canvas.left) / cw
                val rawY = (newTop - canvas.top) / ch
                scratchRawRect.set(rawX, rawY, rawX + item.wFrac, rawY + item.hFrac)
                normalizeRectForModeInto(scratchRawRect, dragPreviewRect)

                val nowOverRemove = y <= dropRemovePill.bottom + context.dp(20)
                if (nowOverRemove != overDropRemove) {
                    overDropRemove = nowOverRemove
                    updateDropRemoveStyle(active = nowOverRemove)
                    if (nowOverRemove) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                gridGuideView.invalidate()
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIdx = ev.actionIndex
                if (ev.getPointerId(pointerIdx) == activePointerId) {
                    val newIdx = if (pointerIdx == 0) 1 else 0
                    if (newIdx < ev.pointerCount) {
                        iconDownX = ev.getX(newIdx) - (view.left - dragStartLeftPx)
                        iconDownY = ev.getY(newIdx) - (view.top - dragStartTopPx)
                        activePointerId = ev.getPointerId(newIdx)
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                finishIconDrag(isCancel = ev.actionMasked == MotionEvent.ACTION_CANCEL)
            }
        }
        return true
    }

    private fun finishIconDrag(isCancel: Boolean) {
        val item = draggingItem ?: return
        val view = draggingView ?: return
        val moved = dragMoved
        val dropRemove = overDropRemove && !isCancel
        val finalRect = RectF(dragPreviewRect)

        activePointerId = MotionEvent.INVALID_POINTER_ID
        draggingItem = null
        draggingView = null
        dragMoved = false
        overDropRemove = false
        dropRemovePill.visibility = View.GONE
        view.animate().cancel()
        view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120L).start()
        gridGuideView.invalidate()

        when {
            isCancel -> requestLayout()
            !moved -> {
                requestLayout()
                callbacks.onSpaceItemLongPress(config.id, item)
            }
            dropRemove -> {
                callbacks.onRemoveItem(config.id, item)
            }
            else -> {
                val updated = item.withBounds(
                    xFrac = finalRect.left,
                    yFrac = finalRect.top,
                    wFrac = finalRect.width(),
                    hFrac = finalRect.height(),
                )
                callbacks.onItemUpdated(config.id, updated)
            }
        }
    }

    private fun handleEditTouch(ev: MotionEvent): Boolean {
        val canvas = computeCanvasRect()
        val cw = canvas.width().coerceAtLeast(1f)
        val ch = canvas.height().coerceAtLeast(1f)
        scratchFrameRect.set(
            canvas.left + editWorkingRect.left * cw,
            canvas.top + editWorkingRect.top * ch,
            canvas.left + editWorkingRect.right * cw,
            canvas.top + editWorkingRect.bottom * ch,
        )

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                val edge = hitTestEditHandle(scratchFrameRect, ev.x, ev.y)
                if (edge == HandleEdge.NONE) {
                    exitEditMode(commit = true)
                    return true
                }
                editDragEdge = edge
                editDownX = ev.x
                editDownY = ev.y
                editStartRect.set(editWorkingRect)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (editDragEdge == HandleEdge.NONE) return true
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val dxFrac = (ev.getX(idx) - editDownX) / cw
                val dyFrac = (ev.getY(idx) - editDownY) / ch
                val minW = if (config.placementMode == PlacementMode.SNAP_GRID) {
                    1f / config.gridCols.toFloat()
                } else {
                    (context.dpFloat(56) / cw).coerceIn(0.12f, 0.5f)
                }
                val minH = if (config.placementMode == PlacementMode.SNAP_GRID) {
                    1f / config.gridRows.toFloat()
                } else {
                    (context.dpFloat(56) / ch).coerceIn(0.08f, 0.5f)
                }

                when (editDragEdge) {
                    HandleEdge.BODY -> {
                        val w = editStartRect.width()
                        val h = editStartRect.height()
                        val nx = (editStartRect.left + dxFrac).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                        val ny = (editStartRect.top + dyFrac).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                        editWorkingRect.set(nx, ny, nx + w, ny + h)
                    }
                    HandleEdge.LEFT -> {
                        val nl = (editStartRect.left + dxFrac).coerceIn(0f, (editStartRect.right - minW).coerceAtLeast(0f))
                        editWorkingRect.set(nl, editStartRect.top, editStartRect.right, editStartRect.bottom)
                    }
                    HandleEdge.RIGHT -> {
                        val nr = (editStartRect.right + dxFrac).coerceIn((editStartRect.left + minW).coerceAtMost(1f), 1f)
                        editWorkingRect.set(editStartRect.left, editStartRect.top, nr, editStartRect.bottom)
                    }
                    HandleEdge.TOP -> {
                        val nt = (editStartRect.top + dyFrac).coerceIn(0f, (editStartRect.bottom - minH).coerceAtLeast(0f))
                        editWorkingRect.set(editStartRect.left, nt, editStartRect.right, editStartRect.bottom)
                    }
                    HandleEdge.BOTTOM -> {
                        val nb = (editStartRect.bottom + dyFrac).coerceIn((editStartRect.top + minH).coerceAtMost(1f), 1f)
                        editWorkingRect.set(editStartRect.left, editStartRect.top, editStartRect.right, nb)
                    }
                    HandleEdge.NONE -> Unit
                }
                requestLayout()
                gridGuideView.invalidate()
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIdx = ev.actionIndex
                if (ev.getPointerId(pointerIdx) == activePointerId) {
                    val newIdx = if (pointerIdx == 0) 1 else 0
                    if (newIdx < ev.pointerCount) {
                        editDownX = ev.getX(newIdx)
                        editDownY = ev.getY(newIdx)
                        editStartRect.set(editWorkingRect)
                        activePointerId = ev.getPointerId(newIdx)
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (editDragEdge != HandleEdge.NONE) {
                    normalizeRectForModeInto(editWorkingRect, scratchNormalizedRect)
                    editWorkingRect.set(scratchNormalizedRect)
                    editDragEdge = HandleEdge.NONE
                    requestLayout()
                    gridGuideView.invalidate()
                }
            }
        }
        return true
    }

    private fun hitTestEditHandle(frame: RectF, x: Float, y: Float): HandleEdge {
        val hitR = context.dpFloat(28)
        if (hypot(x - frame.left, y - frame.centerY()) <= hitR) return HandleEdge.LEFT
        if (hypot(x - frame.right, y - frame.centerY()) <= hitR) return HandleEdge.RIGHT
        if (hypot(x - frame.centerX(), y - frame.top) <= hitR) return HandleEdge.TOP
        if (hypot(x - frame.centerX(), y - frame.bottom) <= hitR) return HandleEdge.BOTTOM
        if (x in (frame.left - hitR * 0.4f)..(frame.right + hitR * 0.4f) &&
            y in (frame.top - hitR * 0.4f)..(frame.bottom + hitR * 0.4f)
        ) {
            return HandleEdge.BODY
        }
        return HandleEdge.NONE
    }

    private fun normalizeRectForMode(raw: RectF): RectF {
        return normalizeRectForModeInto(raw, scratchNormalizedRect)
    }

    private fun normalizeRectForModeInto(raw: RectF, out: RectF): RectF {
        if (config.placementMode == PlacementMode.SNAP_GRID) {
            val safeCols = config.gridCols.coerceIn(SpacePageConfig.MIN_GRID_COLS, SpacePageConfig.MAX_GRID_COLS)
            val safeRows = config.gridRows.coerceIn(SpacePageConfig.MIN_GRID_ROWS, SpacePageConfig.MAX_GRID_ROWS)
            val spanCols = (raw.width() * safeCols).roundToInt().coerceIn(1, safeCols)
            val spanRows = (raw.height() * safeRows).roundToInt().coerceIn(1, safeRows)
            val col = (raw.left * safeCols).roundToInt().coerceIn(0, safeCols - spanCols)
            val row = (raw.top * safeRows).roundToInt().coerceIn(0, safeRows - spanRows)
            out.set(
                col / safeCols.toFloat(),
                row / safeRows.toFloat(),
                (col + spanCols) / safeCols.toFloat(),
                (row + spanRows) / safeRows.toFloat(),
            )
            return out
        }
        val canvas = computeCanvasRect()
        val minW = (context.dpFloat(56) / canvas.width().coerceAtLeast(1f)).coerceIn(0.12f, 0.5f)
        val minH = (context.dpFloat(56) / canvas.height().coerceAtLeast(1f)).coerceIn(0.08f, 0.5f)
        val w = raw.width().coerceIn(minW.coerceIn(0.08f, 1f), 1f)
        val h = raw.height().coerceIn(minH.coerceIn(0.05f, 1f), 1f)
        val x = raw.left.coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val y = raw.top.coerceIn(0f, (1f - h).coerceAtLeast(0f))
        out.set(x, y, x + w, y + h)
        return out
    }

    private fun activeRectForItem(item: SpaceItem, out: RectF = scratchItemRect): RectF {
        if (item.id == editingItemId) return editWorkingRect
        out.set(item.xFrac, item.yFrac, item.xFrac + item.wFrac, item.yFrac + item.hFrac)
        return out
    }

    private fun syncViews() {
        val activeIds = config.items.mapTo(HashSet()) { it.id }
        val activeWidgetIds = config.items.filterIsInstance<SpaceItem.Widget>().mapTo(HashSet()) { it.appWidgetId }
        lastWidgetSizePx.keys.retainAll(activeWidgetIds)
        val toRemove = itemViews.keys.filterNot { it in activeIds }
        for (id in toRemove) {
            val view = itemViews.remove(id)
            if (view != null) {
                val hostView = (view as? ViewGroup)?.getChildAt(0) as? LauncherWidgetHostView
                hostView?.onWidgetLongPress = null
                removeView(view)
            }
        }

        for (item in config.items) {
            when (item) {
                is SpaceItem.AppIcon -> syncAppIconView(item)
                is SpaceItem.Widget -> syncWidgetView(item)
            }
        }

        gridGuideView.bringToFront()
        dropRemovePill.bringToFront()
        editBar.bringToFront()
    }

    private fun syncAppIconView(item: SpaceItem.AppIcon) {
        val app = appsByKey[item.appKey]
        val existing = itemViews[item.id] as? LinearLayout
        val view = existing ?: LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
            val icon = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val label = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = LauncherFonts.ui(context)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(context.dp(2), context.dp(4), context.dp(2), 0)
            }
            addView(icon)
            addView(label)
            itemViews[item.id] = this
            this@SpacePageView.addView(this)
        }

        val canvas = computeCanvasRect()
        val tileW = (item.wFrac * canvas.width().coerceAtLeast(context.dpFloat(280)))
        val tileH = (item.hFrac * canvas.height().coerceAtLeast(context.dpFloat(480)))
        val scale = appIconSizeDp.toFloat() / HomeLayoutConfig.DEFAULT_ICON_SIZE_DP
        val basePx = min(tileW * 0.68f, tileH * 0.56f) * scale
        val maxFitPx = min(
            tileW - context.dp(8),
            tileH - context.dp(if (item.showLabel) 24 else 8),
        ).roundToInt().coerceAtLeast(context.dp(24))
        val iconPx = basePx.roundToInt().coerceIn(context.dp(24), min(maxFitPx, context.dp(108)))

        val iconView = view.getChildAt(0) as ImageView
        val labelView = view.getChildAt(1) as TextView
        labelView.typeface = appTypeface
        (iconView.layoutParams as? LinearLayout.LayoutParams)?.let {
            if (it.width != iconPx || it.height != iconPx) {
                it.width = iconPx
                it.height = iconPx
                iconView.layoutParams = it
            }
        }
        val rippleColor = if (palette.isDarkWallpaper) 0x33FFFFFF else 0x22000000
        val mask = GradientDrawable().apply {
            cornerRadius = context.dpFloat(16)
            setColor(0xFF000000.toInt())
        }
        view.background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)

        if (app != null) {
            iconView.setImageDrawable(iconLoader.iconFor(app))
            labelView.text = app.label
            view.setOnClickListener {
                if (editingItemId != null || draggingItem != null) return@setOnClickListener
                callbacks.onAppClick(app, iconView)
            }
        } else {
            iconView.setImageDrawable(null)
            labelView.text = item.appKey
                .removePrefix("a:")
                .substringBefore('/')
                .substringAfterLast('.')
                .replaceFirstChar { it.uppercase() }
                .ifBlank { item.appKey }
            view.setOnClickListener(null)
        }

        labelView.visibility = if (item.showLabel) View.VISIBLE else View.GONE
        labelView.setTextColor(palette.primary)
        labelView.setShadowLayer(palette.shadowRadius, 0f, palette.shadowDy, palette.shadowColor)
    }

    private fun syncWidgetView(item: SpaceItem.Widget) {
        val radiusPx = context.dpFloat(Tokens.HOME_WIDGET_CORNER_RADIUS_DP)
        val container = (itemViews[item.id] as? FrameLayout) ?: FrameLayout(context).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            itemViews[item.id] = this
            this@SpacePageView.addView(this)
        }

        val hostView = widgetHostManager.getOrCreateView(item.appWidgetId)
        if (hostView == null) {
            container.removeAllViews()
            return
        }
        hostView.onWidgetLongPress = {
            if (editingItemId == null && draggingItem == null) {
                callbacks.onSpaceItemLongPress(config.id, item)
            }
        }
        if (hostView.parent !== container) {
            (hostView.parent as? ViewGroup)?.removeView(hostView)
            container.removeAllViews()
            container.addView(
                hostView,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
    }

    private fun refreshEditChrome() {
        val isEditing = editingItemId != null
        editBar.visibility = if (isEditing) View.VISIBLE else View.GONE
        if (!isEditing) return

        val ui = palette.ui
        editBar.background = NiagaraChrome.surfaceCardDrawable(ui, 24, context)
        editModeToggle.setText(
            if (config.placementMode == PlacementMode.SNAP_GRID) {
                R.string.space_action_mode_snap
            } else {
                R.string.space_action_mode_freeform
            },
        )
        editModeToggle.background = NiagaraChrome.ripplePill(Color.TRANSPARENT, ui.ripple, context.dpFloat(999))
        editModeToggle.setTextColor(ui.onSurface)

        editDoneBtn.background = NiagaraChrome.ripplePill(ui.accentContainer, ui.ripple, context.dpFloat(999))
        editDoneBtn.setTextColor(ui.accent)
        editBar.bringToFront()
    }

    private fun updateDropRemoveStyle(active: Boolean) {
        val ui = palette.ui
        val bgColor = if (active) ui.danger else ui.surfaceElevated
        val textColor = if (active) ui.onAccent else ui.danger
        dropRemovePill.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(999)
            setColor(bgColor)
            if (!active) {
                setStroke(maxOf(1, context.dp(1)), ui.surfaceStroke)
            }
        }
        dropRemovePill.setTextColor(textColor)
    }

    private fun findItemAt(x: Float, y: Float): Pair<SpaceItem, View>? {
        for (i in config.items.lastIndex downTo 0) {
            val item = config.items[i]
            val view = itemViews[item.id] ?: continue
            if (view.visibility == View.VISIBLE &&
                x >= view.left && x <= view.right &&
                y >= view.top && y <= view.bottom
            ) {
                return item to view
            }
        }
        return null
    }

    private fun isPointInsideView(view: View, x: Float, y: Float): Boolean =
        view.visibility == View.VISIBLE &&
            x >= view.left && x <= view.right &&
            y >= view.top && y <= view.bottom

    private fun cancelEmptyPending() {
        emptyPending = false
        mainHandler.removeCallbacks(emptyLongPressRunnable)
    }

    private fun cancelIconHold() {
        iconCandidateItem = null
        iconCandidateView = null
        mainHandler.removeCallbacks(iconHoldRunnable)
    }

    private fun cancelAllPending() {
        cancelEmptyPending()
        cancelIconHold()
    }

    private fun computeCanvasRect(out: RectF = scratchCanvasRect): RectF =
        computeCanvasRectForSize(width, height, out)

    private fun computeCanvasRectForSize(w: Int, h: Int, out: RectF = scratchCanvasRect): RectF {
        val padH = context.dpFloat(16)
        val padTop = topInset + context.dpFloat(56)
        val padBottom = bottomInset + context.dpFloat(44)
        val safeW = max(w.toFloat() - padH, padH + 1f)
        val safeH = max(h.toFloat() - padBottom, padTop + 1f)
        out.set(padH, padTop, safeW, safeH)
        return out
    }

    private inner class GridGuideView(context: Context) : View(context) {
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        private val previewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * density
            color = Tokens.ACCENT_BLUE
        }
        private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Tokens.ACCENT_BLUE
        }
        private val handleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            color = 0xFFFFFFFF.toInt()
        }
        private val drawRect = RectF()
        private val guideCanvasRect = RectF()
        private val guideSnapRect = RectF()

        init {
            isClickable = false
            isFocusable = false
        }

        override fun onDraw(canvas: Canvas) {
            val showOverlay = draggingItem != null || editingItemId != null
            if (!showOverlay || width <= 0 || height <= 0) return

            val area = computeCanvasRect(guideCanvasRect)
            val cw = area.width()
            val ch = area.height()

            val darkWp = palette.isDarkWallpaper
            val accentColor = if (darkWp) UiTheme.DARK.accent else UiTheme.LIGHT.accent
            framePaint.color = accentColor
            handleFillPaint.color = accentColor
            handleRingPaint.color = if (darkWp) 0xFF191B23.toInt() else 0xFFFFFFFF.toInt()
            gridPaint.color = if (darkWp) 0x48FFFFFF else 0x38191B23
            if (config.placementMode == PlacementMode.SNAP_GRID) {
                val cols = config.gridCols
                val rows = config.gridRows
                for (c in 0..cols) {
                    val x = area.left + (c / cols.toFloat()) * cw
                    canvas.drawLine(x, area.top, x, area.bottom, gridPaint)
                }
                for (r in 0..rows) {
                    val y = area.top + (r / rows.toFloat()) * ch
                    canvas.drawLine(area.left, y, area.right, y, gridPaint)
                }
            } else {
                canvas.drawRoundRect(area, 16f * density, 16f * density, gridPaint)
            }

            if (draggingItem != null && !overDropRemove) {
                drawRect.set(
                    area.left + dragPreviewRect.left * cw,
                    area.top + dragPreviewRect.top * ch,
                    area.left + dragPreviewRect.right * cw,
                    area.top + dragPreviewRect.bottom * ch,
                )
                previewFillPaint.color = (accentColor and 0x00FFFFFF) or 0x28000000
                canvas.drawRoundRect(drawRect, 14f * density, 14f * density, previewFillPaint)
                canvas.drawRoundRect(drawRect, 14f * density, 14f * density, framePaint)
            }

            if (editingItemId != null) {
                if (config.placementMode == PlacementMode.SNAP_GRID) {
                    val snapped = normalizeRectForModeInto(editWorkingRect, guideSnapRect)
                    drawRect.set(
                        area.left + snapped.left * cw,
                        area.top + snapped.top * ch,
                        area.left + snapped.right * cw,
                        area.top + snapped.bottom * ch,
                    )
                    previewFillPaint.color = (accentColor and 0x00FFFFFF) or 0x20000000
                    canvas.drawRoundRect(drawRect, 16f * density, 16f * density, previewFillPaint)
                }

                drawRect.set(
                    area.left + editWorkingRect.left * cw,
                    area.top + editWorkingRect.top * ch,
                    area.left + editWorkingRect.right * cw,
                    area.top + editWorkingRect.bottom * ch,
                )
                canvas.drawRoundRect(drawRect, 16f * density, 16f * density, framePaint)

                val knobR = 8f * density
                canvas.drawCircle(drawRect.left, drawRect.centerY(), knobR, handleFillPaint)
                canvas.drawCircle(drawRect.left, drawRect.centerY(), knobR, handleRingPaint)

                canvas.drawCircle(drawRect.right, drawRect.centerY(), knobR, handleFillPaint)
                canvas.drawCircle(drawRect.right, drawRect.centerY(), knobR, handleRingPaint)

                canvas.drawCircle(drawRect.centerX(), drawRect.top, knobR, handleFillPaint)
                canvas.drawCircle(drawRect.centerX(), drawRect.top, knobR, handleRingPaint)

                canvas.drawCircle(drawRect.centerX(), drawRect.bottom, knobR, handleFillPaint)
                canvas.drawCircle(drawRect.centerX(), drawRect.bottom, knobR, handleRingPaint)
            }
        }
    }
}
