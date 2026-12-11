/*
 * Header Doc:
 * - Purpose: Hand-crafted Light/Dark Niagara tonal scrollable modal dialog for destructive confirmations and accessibility prominent disclosure.
 * - Used by: HomeActivity (reset defaults confirmation, remove space confirmation, accessibility gesture disclosure).
 * - Dependencies: WallpaperTheme, UiTheme, LauncherFonts, NiagaraChrome, NiagaraMotion, R.string.action_cancel.
 * - Public entries: ConfirmDialog.show.
 * - Side effects: Displays a modal Dialog with enter animation, invokes onConfirm on approval, and notifies onDismiss when dismissed.
 */
package id.sanja.launcher.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.sanja.launcher.R

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

object ConfirmDialog {

    fun show(
        context: Context,
        title: String,
        message: String,
        confirmLabel: String,
        cancelLabel: String = context.getString(R.string.action_cancel),
        danger: Boolean = false,
        palette: WallpaperTheme.Palette,
        onConfirm: () -> Unit,
        onDismiss: (Dialog) -> Unit = {},
    ): Dialog {
        val ui = palette.ui
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
            setPadding(context.dp(24), context.dp(22), context.dp(24), context.dp(18))
        }

        val titleView = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
        }
        card.addView(titleView)

        val messageView = TextView(context).apply {
            text = message
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurfaceMuted)
            setLineSpacing(0f, 1.25f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(10)
            }
        }
        card.addView(messageView)

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(20)
            }
        }

        actions.addView(
            NiagaraChrome.buildPillButton(
                ctx = context,
                label = cancelLabel,
                ui = ui,
            ) {
                if (dialog.isShowing) dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = context.dp(8)
                }
            },
        )

        actions.addView(
            NiagaraChrome.buildPillButton(
                ctx = context,
                label = confirmLabel,
                ui = ui,
                primary = !danger,
                danger = danger,
            ) {
                if (!dialog.isShowing) return@buildPillButton
                dialog.dismiss()
                onConfirm()
            },
        )

        card.addView(actions)

        dialog.setOnDismissListener { onDismiss(dialog) }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                card,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxW = context.dp(348)
            val targetW = (context.resources.displayMetrics.widthPixels - context.dp(44)).coerceAtMost(maxW)
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()

        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(NiagaraMotion.DURATION_ENTER_CARD)
            .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
            .start()

        return dialog
    }
}
