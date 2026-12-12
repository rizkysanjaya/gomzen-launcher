/*
 * Header Doc:
 * - Purpose: Compact Niagara-style scrollable tonal popup card shown on Clock/Empty-space, Custom Widget, or Space item/canvas long-press with dismiss-safe click guards.
 * - Used by: HomeActivity (onClockLongClick, onMediaLongClick, onCustomWidgetLongClick, Space empty/item long-press).
 * - Dependencies: CustomWidgetItem, SpacePageModel, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, strings.xml.
 * - Public entries: WidgetMenuView (Callbacks, isOpen, updateInsets, show, showForCustomWidget, showForSpace, showForSpaceItem, dismiss).
 * - Side effects: Animates card presentation with emphasized curves; wraps action rows in a vertical ScrollView to avoid clipping at large font scales or landscape; dispatches layout, custom widget, wallpaper, Space, and settings callbacks.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.model.CustomWidgetItem
import id.sanja.launcher.model.PlacementMode
import id.sanja.launcher.model.SpaceItem
import id.sanja.launcher.model.SpacePageConfig
import id.sanja.launcher.model.SpaceSide

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class WidgetMenuView(
    context: Context,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onMoveWidget()
        fun onOpenClockStyle()
        fun onOpenAppFont()
        fun onOpenSettings()
        fun onChangeWallpaper()
        fun onAddCustomWidget()
        fun onAddSpace(side: SpaceSide)
        fun onResizeCustomWidget(item: CustomWidgetItem)
        fun onMoveCustomWidget(item: CustomWidgetItem, delta: Int)
        fun onRemoveCustomWidget(item: CustomWidgetItem)
        fun onSpaceAddApp(spaceId: String, tapXFrac: Float, tapYFrac: Float)
        fun onSpaceAddWidget(spaceId: String, tapXFrac: Float, tapYFrac: Float)
        fun onSpaceTogglePlacementMode(spaceId: String)
        fun onSpaceConfigureGridSize(spaceId: String)
        fun onRemoveSpace(spaceId: String)
        fun onSpaceItemMoveResize(spaceId: String, item: SpaceItem)
        fun onSpaceItemToggleLabel(spaceId: String, item: SpaceItem.AppIcon)
        fun onSpaceItemAppInfo(appKey: String)
        fun onSpaceItemRemove(spaceId: String, item: SpaceItem)
    }

    private val card: LinearLayout
    private lateinit var rowsContainer: LinearLayout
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

        val maxW = (resources.displayMetrics.widthPixels - context.dp(44))
            .coerceAtMost(context.dp(348))
        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(14)
            layoutParams = LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        addView(card)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        setPadding(context.dp(22), topInset + context.dp(24), context.dp(22), bottomInset + context.dp(24))
    }

    fun show(palette: WallpaperTheme.Palette) {
        val ui = palette.ui
        prepareCardHeader(context.getString(R.string.widget_menu_title), ui)

        rowsContainer.addView(row(NiagaraIcons.Kind.MOVE, context.getString(R.string.settings_move_widget), ui) {
            dismiss()
            callbacks.onMoveWidget()
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.CLOCK, context.getString(R.string.settings_clock_style), ui) {
            dismiss()
            callbacks.onOpenClockStyle()
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.FONT, context.getString(R.string.settings_app_font), ui) {
            dismiss()
            callbacks.onOpenAppFont()
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.WIDGET, context.getString(R.string.action_add_widget), ui) {
            dismiss()
            callbacks.onAddCustomWidget()
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.SPACE_LEFT, context.getString(R.string.action_add_space_left), ui) {
            dismiss()
            callbacks.onAddSpace(SpaceSide.LEFT)
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.SPACE_RIGHT, context.getString(R.string.action_add_space_right), ui) {
            dismiss()
            callbacks.onAddSpace(SpaceSide.RIGHT)
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.WALLPAPER, context.getString(R.string.action_change_wallpaper), ui) {
            dismiss()
            callbacks.onChangeWallpaper()
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.SETTINGS, context.getString(R.string.search_menu_desc), ui) {
            dismiss()
            callbacks.onOpenSettings()
        })

        animateCardIn()
    }

    fun showForCustomWidget(
        item: CustomWidgetItem,
        canMoveUp: Boolean,
        canMoveDown: Boolean,
        palette: WallpaperTheme.Palette,
    ) {
        val ui = palette.ui
        val title = item.label.ifBlank { context.getString(R.string.widget_menu_item_title) }
        prepareCardHeader(title, ui)

        rowsContainer.addView(row(NiagaraIcons.Kind.RESIZE, context.getString(R.string.widget_action_resize), ui) {
            dismiss()
            callbacks.onResizeCustomWidget(item)
        })
        if (canMoveUp) {
            rowsContainer.addView(row(NiagaraIcons.Kind.ARROW_UP, context.getString(R.string.widget_action_move_up), ui) {
                dismiss()
                callbacks.onMoveCustomWidget(item, -1)
            })
        }
        if (canMoveDown) {
            rowsContainer.addView(row(NiagaraIcons.Kind.ARROW_DOWN, context.getString(R.string.widget_action_move_down), ui) {
                dismiss()
                callbacks.onMoveCustomWidget(item, +1)
            })
        }
        rowsContainer.addView(row(NiagaraIcons.Kind.WIDGET, context.getString(R.string.action_add_widget), ui) {
            dismiss()
            callbacks.onAddCustomWidget()
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.TRASH, context.getString(R.string.widget_action_remove), ui, danger = true) {
            dismiss()
            callbacks.onRemoveCustomWidget(item)
        })

        animateCardIn()
    }

    fun showForSpace(
        page: SpacePageConfig,
        tapXFrac: Float,
        tapYFrac: Float,
        palette: WallpaperTheme.Palette,
    ) {
        val ui = palette.ui
        val title = context.getString(
            if (page.side == SpaceSide.LEFT) R.string.space_title_left else R.string.space_title_right,
        )
        prepareCardHeader(title, ui)

        rowsContainer.addView(row(NiagaraIcons.Kind.APPS, context.getString(R.string.space_action_add_app), ui, accented = true) {
            dismiss()
            callbacks.onSpaceAddApp(page.id, tapXFrac, tapYFrac)
        })
        rowsContainer.addView(row(NiagaraIcons.Kind.WIDGET, context.getString(R.string.space_action_add_widget), ui) {
            dismiss()
            callbacks.onSpaceAddWidget(page.id, tapXFrac, tapYFrac)
        })
        val modeLabelRes = if (page.placementMode == PlacementMode.SNAP_GRID) {
            R.string.space_action_mode_snap
        } else {
            R.string.space_action_mode_freeform
        }
        rowsContainer.addView(row(NiagaraIcons.Kind.HOME, context.getString(modeLabelRes), ui) {
            dismiss()
            callbacks.onSpaceTogglePlacementMode(page.id)
        })
        if (page.placementMode == PlacementMode.SNAP_GRID) {
            val gridLabel = context.getString(R.string.space_action_grid_fmt, page.gridCols, page.gridRows)
            rowsContainer.addView(row(NiagaraIcons.Kind.RESIZE, gridLabel, ui) {
                dismiss()
                callbacks.onSpaceConfigureGridSize(page.id)
            })
        }
        rowsContainer.addView(row(NiagaraIcons.Kind.TRASH, context.getString(R.string.space_action_remove_space), ui, danger = true) {
            dismiss()
            callbacks.onRemoveSpace(page.id)
        })

        animateCardIn()
    }

    fun showForSpaceItem(
        spaceId: String,
        item: SpaceItem,
        displayTitle: String,
        palette: WallpaperTheme.Palette,
    ) {
        val ui = palette.ui
        prepareCardHeader(displayTitle, ui)

        rowsContainer.addView(row(NiagaraIcons.Kind.MOVE, context.getString(R.string.space_item_move_resize), ui, accented = true) {
            dismiss()
            callbacks.onSpaceItemMoveResize(spaceId, item)
        })
        if (item is SpaceItem.AppIcon) {
            val toggleRes = if (item.showLabel) {
                R.string.space_item_hide_label
            } else {
                R.string.space_item_show_label
            }
            rowsContainer.addView(row(NiagaraIcons.Kind.LABEL, context.getString(toggleRes), ui) {
                dismiss()
                callbacks.onSpaceItemToggleLabel(spaceId, item)
            })
            rowsContainer.addView(row(NiagaraIcons.Kind.INFO, context.getString(R.string.action_app_info), ui) {
                dismiss()
                callbacks.onSpaceItemAppInfo(item.appKey)
            })
        }
        rowsContainer.addView(row(NiagaraIcons.Kind.TRASH, context.getString(R.string.space_item_remove), ui, danger = true) {
            dismiss()
            callbacks.onSpaceItemRemove(spaceId, item)
        })

        animateCardIn()
    }

    private fun prepareCardHeader(title: String, ui: UiTheme.Palette) {
        isDismissing = false
        setBackgroundColor(ui.scrim)
        val maxW = (resources.displayMetrics.widthPixels - context.dp(44))
            .coerceAtMost(context.dp(348))
        (card.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.width != maxW) {
                lp.width = maxW
                card.layoutParams = lp
            }
        }
        card.background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
        card.removeAllViews()
        card.setPadding(context.dp(8), context.dp(14), context.dp(8), context.dp(10))

        val header = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.accent)
            setPadding(context.dp(16), context.dp(2), context.dp(16), context.dp(8))
        }
        card.addView(header)

        card.addView(View(context).apply {
            setBackgroundColor(ui.divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                marginStart = context.dp(10)
                marginEnd = context.dp(10)
                bottomMargin = context.dp(6)
            }
        })

        rowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val rowsScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(
                rowsContainer,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        card.addView(rowsScroll)
    }

    private fun row(
        icon: NiagaraIcons.Kind,
        label: String,
        ui: UiTheme.Palette,
        danger: Boolean = false,
        accented: Boolean = false,
        onClick: () -> Unit,
    ): LinearLayout = NiagaraChrome.buildActionRow(
        ctx = context,
        icon = icon,
        label = label,
        ui = ui,
        danger = danger,
        accented = accented,
        onClick = {
            if (isDismissing) return@buildActionRow
            onClick()
        },
    ).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = context.dp(2)
        }
    }

    private fun animateCardIn() {
        visibility = View.VISIBLE
        NiagaraMotion.animateCardEnter(this, card)
    }

    fun dismiss() {
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        NiagaraMotion.animateCardExit(this, card) {
            isDismissing = false
            visibility = View.GONE
        }
    }
}
