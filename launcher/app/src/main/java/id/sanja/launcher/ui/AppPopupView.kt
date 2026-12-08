/*
 * Header Doc:
 * - Purpose: Niagara-style in-place app pop-up card showing app shortcuts and core actions (including favorite rename).
 * - Used by: HomeActivity (on long-press of any app row).
 * - Dependencies: AppRepository, IconLoader, WallpaperTheme, Tokens, strings.xml.
 * - Public entries: AppPopupView (PopupAction, isOpen, updateInsets, show, dismiss).
 * - Side effects: Animates card presentation; dispatches PopupAction callbacks to HomeActivity.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class AppPopupView(
    context: Context,
    private val iconLoader: IconLoader,
    private val onAction: (PopupAction) -> Unit,
) : FrameLayout(context) {

    sealed interface PopupAction {
        data class LaunchShortcut(val shortcut: ShortcutInfo, val source: View) : PopupAction
        data class ToggleFavorite(val app: AppRepository.InstalledApp) : PopupAction
        data class MoveFavorite(val app: AppRepository.InstalledApp, val delta: Int) : PopupAction
        data class RenameApp(val app: AppRepository.InstalledApp) : PopupAction
        data class ToggleHidden(val app: AppRepository.InstalledApp) : PopupAction
        data class OpenAppInfo(val app: AppRepository.InstalledApp) : PopupAction
        data class UninstallApp(val app: AppRepository.InstalledApp) : PopupAction
    }

    private val card: LinearLayout
    private val rowsContainer: LinearLayout
    private var topInset = 0
    private var bottomInset = 0

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Tokens.scrim(140))
        setOnClickListener { dismiss() }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply {
                val maxW = context.dp(Tokens.POPUP_MAX_WIDTH_DP)
                val screenW = resources.displayMetrics.widthPixels
                val hMargin = ((screenW - maxW) / 2).coerceAtLeast(context.dp(24))
                leftMargin = hMargin
                rightMargin = hMargin
            }
        }

        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(12)
            setPadding(0, context.dp(10), 0, context.dp(10))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        rowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        card.addView(rowsContainer)
        scroll.addView(card)
        addView(scroll)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        setPadding(0, topInset + context.dp(16), 0, bottomInset + context.dp(16))
    }

    fun show(
        app: AppRepository.InstalledApp,
        displayLabel: String = app.label,
        isFavorite: Boolean,
        isHidden: Boolean,
        canMoveUp: Boolean,
        canMoveDown: Boolean,
        shortcuts: List<ShortcutInfo>,
        shortcutIcons: List<Drawable?>,
        palette: WallpaperTheme.Palette,
    ) {
        val isDarkSurface = palette.isDarkWallpaper
        val bgColor = if (isDarkSurface) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDarkSurface) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDarkSurface) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val dividerColor = if (isDarkSurface) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT

        card.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(Tokens.POPUP_CORNER_RADIUS_DP)
            setColor(bgColor)
        }

        rowsContainer.removeAllViews()

        // Header row: icon + label + info quick button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(20), context.dp(8), context.dp(12), context.dp(12))
        }
        val appIcon = ImageView(context).apply {
            setImageDrawable(iconLoader.iconFor(app))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40))
        }
        val title = TextView(context).apply {
            text = displayLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(16)
                marginEnd = context.dp(8)
            }
        }
        val infoBtn = TextView(context).apply {
            text = "\u24D8"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(muted)
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.action_app_info)
            background = cardRipple(isDarkSurface)
            layoutParams = LinearLayout.LayoutParams(context.dp(44), context.dp(44))
            setOnClickListener {
                dismiss()
                onAction(PopupAction.OpenAppInfo(app))
            }
        }
        header.addView(appIcon)
        header.addView(title)
        header.addView(infoBtn)
        rowsContainer.addView(header)
        rowsContainer.addView(divider(dividerColor))

        // App Shortcuts (when available)
        if (shortcuts.isNotEmpty()) {
            val sectionHeader = TextView(context).apply {
                setText(R.string.popup_shortcuts_header)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
                setTextColor(muted)
                setPadding(context.dp(20), context.dp(10), context.dp(20), context.dp(4))
            }
            rowsContainer.addView(sectionHeader)

            shortcuts.forEachIndexed { idx, shortcut ->
                val iconDrawable = shortcutIcons.getOrNull(idx)
                val label = shortcut.shortLabel?.toString() ?: shortcut.longLabel?.toString() ?: ""
                rowsContainer.addView(
                    buildShortcutRow(label, iconDrawable, primary, isDarkSurface) { rowView ->
                        dismiss()
                        onAction(PopupAction.LaunchShortcut(shortcut, rowView))
                    },
                )
            }
            rowsContainer.addView(divider(dividerColor))
        }

        // Core Niagara actions
        rowsContainer.addView(
            buildActionRow(
                symbol = if (isFavorite) "\u2605" else "\u2606",
                label = context.getString(if (isFavorite) R.string.action_remove_favorite else R.string.action_add_favorite),
                primary = primary,
                accent = Tokens.ACCENT_BLUE,
                isDarkSurface = isDarkSurface,
            ) {
                dismiss()
                onAction(PopupAction.ToggleFavorite(app))
            },
        )

        if (isFavorite && canMoveUp) {
            rowsContainer.addView(
                buildActionRow(
                    symbol = "\u2191",
                    label = context.getString(R.string.action_move_up),
                    primary = primary,
                    accent = muted,
                    isDarkSurface = isDarkSurface,
                ) {
                    dismiss()
                    onAction(PopupAction.MoveFavorite(app, -1))
                },
            )
        }

        if (isFavorite && canMoveDown) {
            rowsContainer.addView(
                buildActionRow(
                    symbol = "\u2193",
                    label = context.getString(R.string.action_move_down),
                    primary = primary,
                    accent = muted,
                    isDarkSurface = isDarkSurface,
                ) {
                    dismiss()
                    onAction(PopupAction.MoveFavorite(app, +1))
                },
            )
        }

        if (isFavorite) {
            rowsContainer.addView(
                buildActionRow(
                    symbol = "\u270E",
                    label = context.getString(R.string.action_rename),
                    primary = primary,
                    accent = muted,
                    isDarkSurface = isDarkSurface,
                ) {
                    dismiss()
                    onAction(PopupAction.RenameApp(app))
                },
            )
        }

        rowsContainer.addView(
            buildActionRow(
                symbol = if (isHidden) "\u25CE" else "\u2298",
                label = context.getString(if (isHidden) R.string.action_unhide_app else R.string.action_hide_app),
                primary = primary,
                accent = muted,
                isDarkSurface = isDarkSurface,
            ) {
                dismiss()
                onAction(PopupAction.ToggleHidden(app))
            },
        )

        rowsContainer.addView(
            buildActionRow(
                symbol = "\u24D8",
                label = context.getString(R.string.action_app_info),
                primary = primary,
                accent = muted,
                isDarkSurface = isDarkSurface,
            ) {
                dismiss()
                onAction(PopupAction.OpenAppInfo(app))
            },
        )

        if (!app.isSystemApp) {
            rowsContainer.addView(
                buildActionRow(
                    symbol = "\u2715",
                    label = context.getString(R.string.action_uninstall),
                    primary = primary,
                    accent = muted,
                    isDarkSurface = isDarkSurface,
                ) {
                    dismiss()
                    onAction(PopupAction.UninstallApp(app))
                },
            )
        }

        animate().cancel()
        card.animate().cancel()
        alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        visibility = View.VISIBLE

        animate()
            .alpha(1f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        card.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun dismiss() {
        if (!isOpen) return
        animate().cancel()
        card.animate().cancel()
        visibility = View.GONE
    }

    private fun divider(color: Int): View = View(context).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
            topMargin = context.dp(4)
            bottomMargin = context.dp(4)
        }
    }

    private fun buildShortcutRow(
        label: String,
        iconDrawable: Drawable?,
        primary: Int,
        isDarkSurface: Boolean,
        onClick: (View) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = cardRipple(isDarkSurface)
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            setPadding(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
        }
        val icon = ImageView(context).apply {
            setImageDrawable(iconDrawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                context.dp(Tokens.POPUP_ICON_SIZE_DP),
                context.dp(Tokens.POPUP_ICON_SIZE_DP),
            )
        }
        val text = TextView(context).apply {
            this.text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(Tokens.POPUP_TEXT_GAP_DP)
            }
        }
        row.addView(icon)
        row.addView(text)
        row.setOnClickListener { onClick(row) }
        return row
    }

    private fun buildActionRow(
        symbol: String,
        label: String,
        primary: Int,
        accent: Int,
        isDarkSurface: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = cardRipple(isDarkSurface)
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            setPadding(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
        }
        val iconText = TextView(context).apply {
            text = symbol
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(accent)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                context.dp(Tokens.POPUP_ICON_SIZE_DP),
                context.dp(Tokens.POPUP_ICON_SIZE_DP),
            )
        }
        val text = TextView(context).apply {
            this.text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(Tokens.POPUP_TEXT_GAP_DP)
            }
        }
        row.addView(iconText)
        row.addView(text)
        row.setOnClickListener { onClick() }
        return row
    }

    private fun cardRipple(isDarkSurface: Boolean): RippleDrawable {
        val color = if (isDarkSurface) 0x26FFFFFF else 0x1A000000
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dpFloat(12)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(color), null, mask)
    }
}
