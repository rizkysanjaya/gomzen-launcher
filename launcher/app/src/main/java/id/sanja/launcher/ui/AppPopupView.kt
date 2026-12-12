/*
 * Header Doc:
 * - Purpose: Niagara-style tonal in-place app pop-up card showing grouped pop-up folder apps, app shortcuts, and core actions (including Rename for all apps and Edit pop-up folder for favorites) with dismiss-safe click guards.
 * - Used by: HomeActivity (on long-press or swipe-right of any app row).
 * - Dependencies: AppRepository, IconLoader, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: AppPopupView (PopupAction, isOpen, updateInsets, show, dismiss).
 * - Side effects: Animates card presentation with emphasized curves; dispatches PopupAction callbacks to HomeActivity.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.pm.ShortcutInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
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
        data class LaunchFolderApp(val app: AppRepository.InstalledApp, val source: View) : PopupAction
        data class EditPopupFolder(val app: AppRepository.InstalledApp) : PopupAction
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
    private var isDismissing = false

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply {
                val maxW = context.dp(348)
                val screenW = resources.displayMetrics.widthPixels
                val hMargin = ((screenW - maxW) / 2).coerceAtLeast(context.dp(22))
                leftMargin = hMargin
                rightMargin = hMargin
            }
        }

        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(14)
            setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(10))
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
        appTypeface: Typeface = LauncherFonts.ui(context),
        folderApps: List<AppRepository.InstalledApp> = emptyList(),
    ) {
        isDismissing = false
        val ui = palette.ui
        setBackgroundColor(ui.scrim)
        card.background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
        rowsContainer.removeAllViews()

        // Header row: icon + title
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(12))
        }
        val appIcon = ImageView(context).apply {
            setImageDrawable(iconLoader.iconFor(app))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40))
        }
        val title = TextView(context).apply {
            text = displayLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = appTypeface
            setTextColor(ui.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(14)
            }
        }
        header.addView(appIcon)
        header.addView(title)
        rowsContainer.addView(header)
        rowsContainer.addView(divider(ui.divider))

        if (folderApps.isNotEmpty()) {
            val folderCard = NiagaraChrome.buildSectionCard(
                ctx = context,
                ui = ui,
                title = context.getString(R.string.popup_folder_header),
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = context.dp(6)
                    marginEnd = context.dp(6)
                    topMargin = context.dp(4)
                    bottomMargin = context.dp(6)
                }
            }
            for (folderApp in folderApps) {
                folderCard.addView(
                    buildFolderAppRow(folderApp, appTypeface, ui) { rowView ->
                        dismiss()
                        onAction(PopupAction.LaunchFolderApp(folderApp, rowView))
                    },
                )
            }
            rowsContainer.addView(folderCard)
            rowsContainer.addView(divider(ui.divider))
        }

        if (shortcuts.isNotEmpty()) {
            val sectionHeader = TextView(context).apply {
                setText(R.string.popup_shortcuts_header)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.accent)
                setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(4))
            }
            rowsContainer.addView(sectionHeader)

            shortcuts.forEachIndexed { idx, shortcut ->
                val iconDrawable = shortcutIcons.getOrNull(idx)
                val label = shortcut.shortLabel?.toString() ?: shortcut.longLabel?.toString() ?: ""
                rowsContainer.addView(
                    buildShortcutRow(label, iconDrawable, ui) { rowView ->
                        dismiss()
                        onAction(PopupAction.LaunchShortcut(shortcut, rowView))
                    },
                )
            }
            rowsContainer.addView(divider(ui.divider))
        }

        rowsContainer.addView(
            actionRow(
                icon = if (isFavorite) NiagaraIcons.Kind.STAR_FILLED else NiagaraIcons.Kind.STAR_OUTLINE,
                label = context.getString(if (isFavorite) R.string.action_remove_favorite else R.string.action_add_favorite),
                ui = ui,
                accented = true,
            ) {
                dismiss()
                onAction(PopupAction.ToggleFavorite(app))
            },
        )

        if (isFavorite && canMoveUp) {
            rowsContainer.addView(
                actionRow(NiagaraIcons.Kind.ARROW_UP, context.getString(R.string.action_move_up), ui) {
                    dismiss()
                    onAction(PopupAction.MoveFavorite(app, -1))
                },
            )
        }

        if (isFavorite && canMoveDown) {
            rowsContainer.addView(
                actionRow(NiagaraIcons.Kind.ARROW_DOWN, context.getString(R.string.action_move_down), ui) {
                    dismiss()
                    onAction(PopupAction.MoveFavorite(app, +1))
                },
            )
        }

        rowsContainer.addView(
            actionRow(NiagaraIcons.Kind.EDIT, context.getString(R.string.action_rename), ui) {
                dismiss()
                onAction(PopupAction.RenameApp(app))
            },
        )

        if (isFavorite) {
            rowsContainer.addView(
                actionRow(NiagaraIcons.Kind.FOLDER, context.getString(R.string.action_edit_popup_folder), ui) {
                    dismiss()
                    onAction(PopupAction.EditPopupFolder(app))
                },
            )
        }

        rowsContainer.addView(
            actionRow(
                icon = if (isHidden) NiagaraIcons.Kind.EYE_ON else NiagaraIcons.Kind.EYE_OFF,
                label = context.getString(if (isHidden) R.string.action_unhide_app else R.string.action_hide_app),
                ui = ui,
            ) {
                dismiss()
                onAction(PopupAction.ToggleHidden(app))
            },
        )

        rowsContainer.addView(
            actionRow(NiagaraIcons.Kind.INFO, context.getString(R.string.action_app_info), ui) {
                dismiss()
                onAction(PopupAction.OpenAppInfo(app))
            },
        )

        if (!app.isSystemApp) {
            rowsContainer.addView(
                actionRow(NiagaraIcons.Kind.TRASH, context.getString(R.string.action_uninstall), ui, danger = true) {
                    dismiss()
                    onAction(PopupAction.UninstallApp(app))
                },
            )
        }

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

    private fun divider(color: Int): View = View(context).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
            marginStart = context.dp(10)
            marginEnd = context.dp(10)
            topMargin = context.dp(4)
            bottomMargin = context.dp(4)
        }
    }

    private fun actionRow(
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

    private fun buildFolderAppRow(
        folderApp: AppRepository.InstalledApp,
        appTypeface: Typeface,
        ui: UiTheme.Palette,
        onClick: (View) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(Color.TRANSPARENT, ui.ripple, context.dpFloat(16))
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            setPadding(context.dp(10), context.dp(6), context.dp(12), context.dp(6))
        }
        val icon = ImageView(context).apply {
            setImageDrawable(iconLoader.iconFor(folderApp))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34))
        }
        val text = TextView(context).apply {
            text = folderApp.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = appTypeface
            setTextColor(ui.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(14)
            }
        }
        row.addView(icon)
        row.addView(text)
        row.setOnClickListener {
            if (isDismissing) return@setOnClickListener
            onClick(row)
        }
        NiagaraMotion.attachPressScale(row, 0.98f)
        return row
    }

    private fun buildShortcutRow(
        label: String,
        iconDrawable: Drawable?,
        ui: UiTheme.Palette,
        onClick: (View) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(Color.TRANSPARENT, ui.ripple, context.dpFloat(16))
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            setPadding(context.dp(14), context.dp(8), context.dp(16), context.dp(8))
        }
        val icon = ImageView(context).apply {
            setImageDrawable(iconDrawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(30), context.dp(30))
        }
        val text = TextView(context).apply {
            this.text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(14)
            }
        }
        row.addView(icon)
        row.addView(text)
        row.setOnClickListener {
            if (isDismissing) return@setOnClickListener
            onClick(row)
        }
        NiagaraMotion.attachPressScale(row, 0.98f)
        return row
    }
}
