/*
 * Header Doc:
 * - Purpose: Interactive Light/Dark Niagara bottom sheet for customizing icon shape, Material You themed icons, and third-party icon packs with a live 4-icon preview.
 * - Used by: HomeActivity (opened from SettingsSheetView).
 * - Dependencies: AppRepository, IconLoader, IconPackInfo, IconShape, IconStyleConfig, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: IconStyleSheetView (Callbacks, isOpen, updateViewportSize, updateInsets, open, refreshPreview, applyLiveTheme, dismiss).
 * - Side effects: Animates sheet visibility (cancelling in-flight exit on reopen), fetches live drawables from IconLoader for preview tiles, exposes TalkBack labels on controls, and dispatches icon-style change callbacks and haptics.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.IconPackInfo
import id.sanja.launcher.model.IconShape
import id.sanja.launcher.model.IconStyleConfig

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class IconStyleSheetView(
    context: Context,
    private val iconLoader: IconLoader,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onIconStyleChanged(style: IconStyleConfig)
        fun onDismissed()
    }

    private data class PackRowViews(
        val packageName: String?,
        val row: LinearLayout,
        val labelView: TextView,
        val checkView: ImageView,
        val defaultBadge: FrameLayout?,
        val defaultBadgeIcon: ImageView?,
    )

    private val sheet: LinearLayout
    private val dragArea: LinearLayout
    private val dragHandle: View
    private val headerRow: LinearLayout
    private val titleView: TextView
    private var resetBtn: FrameLayout
    private var closeBtn: FrameLayout
    private val scrollView: ScrollView
    private val body: LinearLayout

    private var ui: UiTheme.Palette = UiTheme.DARK
    private var currentStyle: IconStyleConfig = IconStyleConfig()
    private var previewApps: List<AppRepository.InstalledApp> = emptyList()
    private var availablePacks: List<IconPackInfo> = emptyList()

    private val previewIconViews = ArrayList<Pair<AppRepository.InstalledApp, ImageView>>()
    private val shapeChips = LinkedHashMap<IconShape, TextView>()
    private var themedSwitch: NiagaraSwitchView? = null
    private val packRows = ArrayList<PackRowViews>()

    private var topInset = 0
    private var bottomInset = 0
    private var isDismissing = false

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
            setText(R.string.settings_icon_style)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        resetBtn = buildResetButton()
        closeBtn = buildCloseButton()
        headerRow.addView(titleView)
        headerRow.addView(resetBtn)
        headerRow.addView(closeBtn)
        dragArea.addView(headerRow)
        sheet.addView(dragArea)

        NiagaraMotion.attachSheetDragDismiss(this, sheet, dragArea) { dismiss() }

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(4), context.dp(16), context.dp(20))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        scrollView.addView(body)
        sheet.addView(scrollView)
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
        body.setPadding(context.dp(16), context.dp(4), context.dp(16), bottomInset + context.dp(20))
    }

    fun open(
        current: IconStyleConfig,
        sampleApps: List<AppRepository.InstalledApp>,
        packs: List<IconPackInfo>,
        palette: WallpaperTheme.Palette,
    ) {
        updateViewportSize()
        val wasDismissing = isDismissing
        val wasVisible = visibility == View.VISIBLE
        isDismissing = false
        ui = palette.ui
        currentStyle = current
        previewApps = sampleApps.take(4)
        availablePacks = packs

        applyTheme()
        rebuildBody()

        if (wasVisible && !wasDismissing) return
        scrollView.scrollTo(0, 0)
        visibility = View.VISIBLE
        NiagaraMotion.animateSheetEnter(this, sheet)
    }

    fun refreshPreview() {
        for ((app, imageView) in previewIconViews) {
            imageView.setImageDrawable(iconLoader.iconFor(app))
        }
    }

    fun applyLiveTheme(palette: WallpaperTheme.Palette) {
        if (visibility != View.VISIBLE) return
        val savedScrollY = scrollView.scrollY
        ui = palette.ui
        applyTheme()
        rebuildBody()
        scrollView.post { scrollView.scrollTo(0, savedScrollY) }
    }

    fun dismiss() {
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        NiagaraMotion.animateSheetExit(this, sheet) {
            isDismissing = false
            visibility = View.GONE
            callbacks.onDismissed()
        }
    }

    private fun buildResetButton(): FrameLayout =
        NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.RESET, ui, 34, 16) {
            onResetClicked()
        }.apply {
            contentDescription = context.getString(R.string.action_reset)
            layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                marginEnd = context.dp(8)
            }
        }

    private fun buildCloseButton(): FrameLayout =
        NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
        }

    private fun applyTheme() {
        setBackgroundColor(ui.scrim)
        sheet.background = NiagaraChrome.sheetDrawable(ui, context)
        (dragHandle.background as? GradientDrawable)?.setColor(
            Color.argb(110, Color.red(ui.onSurfaceMuted), Color.green(ui.onSurfaceMuted), Color.blue(ui.onSurfaceMuted)),
        )
        titleView.setTextColor(ui.onSurface)

        headerRow.removeView(resetBtn)
        headerRow.removeView(closeBtn)
        resetBtn = buildResetButton()
        closeBtn = buildCloseButton()
        headerRow.addView(resetBtn)
        headerRow.addView(closeBtn)
    }

    private fun onResetClicked() {
        if (isDismissing) return
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        val defaults = IconStyleConfig()
        if (currentStyle == defaults) return
        currentStyle = defaults
        themedSwitch?.setChecked(false, animate = true)
        updateSelectionStates()
        dispatchStyleChanged()
    }

    private fun dispatchStyleChanged() {
        callbacks.onIconStyleChanged(currentStyle)
        refreshPreview()
    }

    private fun rebuildBody() {
        body.removeAllViews()
        previewIconViews.clear()
        shapeChips.clear()
        packRows.clear()
        themedSwitch = null

        body.addView(buildPreviewCard(), sectionCardLp())
        body.addView(buildShapeCard(), sectionCardLp())
        body.addView(buildThemedCard(), sectionCardLp())
        body.addView(buildIconPackCard(), sectionCardLp())
        updateSelectionStates()
    }

    private fun buildPreviewCard(): LinearLayout {
        val card = NiagaraChrome.buildSectionCard(context, ui, null).apply {
            setPadding(context.dp(12), context.dp(16), context.dp(12), context.dp(14))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        if (previewApps.isNotEmpty()) {
            for (app in previewApps) {
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(context.dp(4), 0, context.dp(4), 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val iv = ImageView(context).apply {
                    setImageDrawable(iconLoader.iconFor(app))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
                }
                val label = TextView(context).apply {
                    text = app.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = context.dp(6)
                    }
                }
                tile.addView(iv)
                tile.addView(label)
                row.addView(tile)
                previewIconViews.add(app to iv)
            }
        } else {
            val placeholderLabels = listOf("Phone", "Messages", "Camera", "Settings")
            for (name in placeholderLabels) {
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(context.dp(4), 0, context.dp(4), 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val badge = FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        setColor(ui.surfaceChip)
                        cornerRadius = context.dpFloat(14)
                    }
                    layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.APPS, ui.onSurfaceMuted))
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        },
                        FrameLayout.LayoutParams(context.dp(22), context.dp(22), Gravity.CENTER),
                    )
                }
                val label = TextView(context).apply {
                    text = name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = context.dp(6)
                    }
                }
                tile.addView(badge)
                tile.addView(label)
                row.addView(tile)
            }
        }

        card.addView(row)
        return card
    }

    private fun buildShapeCard(): LinearLayout {
        val card = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.icon_shape_label)).apply {
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(12))
        }

        val firstRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(2)
                bottomMargin = context.dp(8)
            }
        }
        val secondRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val row1Shapes = listOf(
            IconShape.SYSTEM to R.string.icon_shape_system,
            IconShape.CIRCLE to R.string.icon_shape_circle,
            IconShape.SQUIRCLE to R.string.icon_shape_squircle,
        )
        val row2Shapes = listOf(
            IconShape.ROUNDED_SQUARE to R.string.icon_shape_rounded,
            IconShape.TEARDROP to R.string.icon_shape_teardrop,
        )

        row1Shapes.forEachIndexed { idx, (shape, labelRes) ->
            firstRow.addView(buildShapeChip(shape, context.getString(labelRes), addEndMargin = idx < row1Shapes.lastIndex))
        }
        row2Shapes.forEachIndexed { idx, (shape, labelRes) ->
            secondRow.addView(buildShapeChip(shape, context.getString(labelRes), addEndMargin = idx < row2Shapes.lastIndex))
        }

        card.addView(firstRow)
        card.addView(secondRow)
        return card
    }

    private fun buildShapeChip(shape: IconShape, label: String, addEndMargin: Boolean): TextView {
        val chip = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(context)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = true
            setPadding(context.dp(10), context.dp(9), context.dp(10), context.dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (addEndMargin) marginEnd = context.dp(8)
            }
            setOnClickListener {
                if (isDismissing) return@setOnClickListener
                if (currentStyle.shape != shape) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    currentStyle = currentStyle.copy(shape = shape)
                    updateSelectionStates()
                    dispatchStyleChanged()
                }
            }
        }
        NiagaraMotion.attachPressScale(chip, 0.95f)
        shapeChips[shape] = chip
        return chip
    }

    private fun buildThemedCard(): LinearLayout {
        val card = NiagaraChrome.buildSectionCard(context, ui, null)
        val label = context.getString(R.string.icon_themed_label)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(Color.TRANSPARENT, ui.ripple, context.dpFloat(16))
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            setPadding(context.dp(14), context.dp(8), context.dp(12), context.dp(8))
        }
        row.addView(
            FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(ui.surfaceChip)
                    cornerRadius = context.dpFloat(11)
                }
                layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                    marginEnd = context.dp(12)
                }
                addView(
                    ImageView(context).apply {
                        setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.WALLPAPER, ui.onSurface))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER),
                )
            },
        )
        row.addView(
            TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(10)
                }
            },
        )
        val toggle = NiagaraSwitchView(context).apply {
            contentDescription = label
            applyTheme(ui)
            setChecked(currentStyle.themedIcons, animate = false)
            onCheckedChange = { checked ->
                if (!isDismissing && currentStyle.themedIcons != checked) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    currentStyle = currentStyle.copy(themedIcons = checked)
                    dispatchStyleChanged()
                }
            }
        }
        themedSwitch = toggle
        row.setOnClickListener {
            if (isDismissing) return@setOnClickListener
            val next = !toggle.isChecked
            toggle.setChecked(next, animate = true)
            if (currentStyle.themedIcons != next) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                currentStyle = currentStyle.copy(themedIcons = next)
                dispatchStyleChanged()
            }
        }
        row.addView(toggle)
        card.addView(row)
        return card
    }

    private fun buildIconPackCard(): LinearLayout {
        val card = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.icon_pack_section))

        card.addView(
            buildPackRow(
                packageName = null,
                label = context.getString(R.string.icon_pack_system),
                packIcon = null,
            ),
        )

        for (pack in availablePacks) {
            card.addView(
                buildPackRow(
                    packageName = pack.packageName,
                    label = pack.label,
                    packIcon = pack.icon,
                ),
            )
        }

        if (availablePacks.isEmpty()) {
            card.addView(
                TextView(context).apply {
                    setText(R.string.icon_pack_none_installed)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(8))
                },
            )
        }

        return card
    }

    private fun buildPackRow(
        packageName: String?,
        label: String,
        packIcon: Drawable?,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = context.dp(52)
            setPadding(context.dp(12), context.dp(8), context.dp(14), context.dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = context.dp(2)
            }
        }

        var defaultBadge: FrameLayout? = null
        var defaultBadgeIcon: ImageView? = null
        if (packIcon != null) {
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(packIcon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                        marginEnd = context.dp(12)
                    }
                },
            )
        } else {
            val iconIv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val badge = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                    marginEnd = context.dp(12)
                }
                addView(iconIv, FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER))
            }
            defaultBadge = badge
            defaultBadgeIcon = iconIv
            row.addView(badge)
        }

        val labelTv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(10)
            }
        }
        val checkIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(18), context.dp(18))
        }
        row.addView(labelTv)
        row.addView(checkIv)

        row.setOnClickListener {
            if (isDismissing) return@setOnClickListener
            if (currentStyle.iconPackPackage != packageName) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                currentStyle = currentStyle.copy(iconPackPackage = packageName)
                updateSelectionStates()
                dispatchStyleChanged()
            }
        }
        NiagaraMotion.attachPressScale(row, 0.985f)

        packRows.add(
            PackRowViews(
                packageName = packageName,
                row = row,
                labelView = labelTv,
                checkView = checkIv,
                defaultBadge = defaultBadge,
                defaultBadgeIcon = defaultBadgeIcon,
            ),
        )
        return row
    }

    private fun updateSelectionStates() {
        for ((shape, chip) in shapeChips) {
            val selected = currentStyle.shape == shape
            chip.setTextColor(if (selected) ui.accent else ui.onSurfaceMuted)
            chip.background = NiagaraChrome.ripplePill(
                fillColor = if (selected) ui.accentContainer else ui.surfaceChip,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(999),
            )
            chip.isSelected = selected
        }

        for (item in packRows) {
            val selected = currentStyle.iconPackPackage == item.packageName
            item.row.background = NiagaraChrome.ripplePill(
                fillColor = if (selected) ui.accentContainer else Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
            )
            item.labelView.setTextColor(if (selected) ui.accent else ui.onSurface)
            item.defaultBadge?.background = GradientDrawable().apply {
                setColor(if (selected) ui.surfaceElevated else ui.surfaceChip)
                cornerRadius = context.dpFloat(11)
            }
            item.defaultBadgeIcon?.setImageDrawable(
                NiagaraIcons.create(NiagaraIcons.Kind.APPS, if (selected) ui.accent else ui.onSurface),
            )
            if (selected) {
                item.checkView.visibility = View.VISIBLE
                item.checkView.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CHECK, ui.accent))
            } else {
                item.checkView.visibility = View.GONE
            }
        }
    }

    private fun sectionCardLp() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        bottomMargin = context.dp(12)
    }
}
