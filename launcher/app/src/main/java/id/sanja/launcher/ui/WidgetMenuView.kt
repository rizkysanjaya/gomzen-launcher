/*
 * Header Doc:
 * - Purpose: Compact Niagara-style popup card shown on Clock/Media/Empty-space or Custom Widget long-press.
 * - Used by: HomeActivity (onClockLongClick, onMediaLongClick, onCustomWidgetLongClick).
 * - Dependencies: CustomWidgetItem, WallpaperTheme, Tokens, strings.xml.
 * - Public entries: WidgetMenuView (Callbacks, isOpen, updateInsets, show, showForCustomWidget, dismiss).
 * - Side effects: Animates card presentation; dispatches layout, custom widget add/resize/reorder/remove, and settings callbacks.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.model.CustomWidgetItem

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
        fun onOpenSettings()
        fun onAddCustomWidget()
        fun onResizeCustomWidget(item: CustomWidgetItem)
        fun onMoveCustomWidget(item: CustomWidgetItem, delta: Int)
        fun onRemoveCustomWidget(item: CustomWidgetItem)
    }

    private val card: LinearLayout
    private var topInset = 0
    private var bottomInset = 0

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Tokens.scrim(150))
        setOnClickListener { dismiss() }

        val maxW = (resources.displayMetrics.widthPixels - context.dp(48))
            .coerceAtMost(context.dp(Tokens.POPUP_MAX_WIDTH_DP))
        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(12)
            layoutParams = LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        addView(card)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        setPadding(context.dp(24), topInset + context.dp(24), context.dp(24), bottomInset + context.dp(24))
    }

    fun show(palette: WallpaperTheme.Palette) {
        val isDark = palette.isDarkWallpaper
        val bgColor = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val divider = if (isDark) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT

        card.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(Tokens.POPUP_CORNER_RADIUS_DP)
            setColor(bgColor)
        }
        card.removeAllViews()
        card.setPadding(0, context.dp(14), 0, context.dp(10))

        val header = TextView(context).apply {
            setText(R.string.widget_menu_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(muted)
            setPadding(context.dp(22), context.dp(2), context.dp(22), context.dp(8))
        }
        card.addView(header)

        card.addView(View(context).apply {
            setBackgroundColor(divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                bottomMargin = context.dp(4)
            }
        })

        card.addView(buildActionRow(R.string.settings_move_widget, primary, isDark) {
            dismiss()
            callbacks.onMoveWidget()
        })
        card.addView(buildActionRow(R.string.action_add_widget, primary, isDark) {
            dismiss()
            callbacks.onAddCustomWidget()
        })
        card.addView(buildActionRow(R.string.search_menu_desc, primary, isDark) {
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
        val isDark = palette.isDarkWallpaper
        val bgColor = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val divider = if (isDark) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT
        val removeColor = if (isDark) 0xFFFF6B6B.toInt() else 0xFFD32F2F.toInt()

        card.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(Tokens.POPUP_CORNER_RADIUS_DP)
            setColor(bgColor)
        }
        card.removeAllViews()
        card.setPadding(0, context.dp(14), 0, context.dp(10))

        val header = TextView(context).apply {
            text = item.label.ifBlank { context.getString(R.string.widget_menu_item_title) }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(muted)
            setPadding(context.dp(22), context.dp(2), context.dp(22), context.dp(8))
        }
        card.addView(header)

        card.addView(View(context).apply {
            setBackgroundColor(divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                bottomMargin = context.dp(4)
            }
        })

        card.addView(buildActionRow(R.string.widget_action_resize, primary, isDark) {
            dismiss()
            callbacks.onResizeCustomWidget(item)
        })
        if (canMoveUp) {
            card.addView(buildActionRow(R.string.widget_action_move_up, primary, isDark) {
                dismiss()
                callbacks.onMoveCustomWidget(item, -1)
            })
        }
        if (canMoveDown) {
            card.addView(buildActionRow(R.string.widget_action_move_down, primary, isDark) {
                dismiss()
                callbacks.onMoveCustomWidget(item, +1)
            })
        }
        card.addView(buildActionRow(R.string.action_add_widget, primary, isDark) {
            dismiss()
            callbacks.onAddCustomWidget()
        })
        card.addView(buildActionRow(R.string.widget_action_remove, removeColor, isDark) {
            dismiss()
            callbacks.onRemoveCustomWidget(item)
        })

        animateCardIn()
    }

    private fun animateCardIn() {
        animate().cancel()
        card.animate().cancel()
        alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        visibility = View.VISIBLE

        animate().alpha(1f).setDuration(140L).setInterpolator(DecelerateInterpolator()).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(160L).setInterpolator(DecelerateInterpolator()).start()
    }

    fun dismiss() {
        if (!isOpen) return
        animate().cancel()
        card.animate().cancel()
        visibility = View.GONE
    }

    private fun buildActionRow(
        labelRes: Int,
        primary: Int,
        isDark: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        setText(labelRes)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
        setTextColor(primary)
        gravity = Gravity.CENTER_VERTICAL
        background = rowRipple(isDark)
        minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
        setPadding(context.dp(22), context.dp(10), context.dp(22), context.dp(10))
        setOnClickListener { onClick() }
    }

    private fun rowRipple(isDark: Boolean): RippleDrawable {
        val color = if (isDark) 0x26FFFFFF else 0x1A000000
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dpFloat(12)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(color), null, mask)
    }
}
