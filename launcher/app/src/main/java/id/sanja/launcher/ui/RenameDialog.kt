/*
 * Header Doc:
 * - Purpose: System Light/Dark Niagara-style scrollable dialog for renaming a favorite app or resetting its custom label.
 * - Used by: HomeActivity (from AppPopupView Rename action and SettingsSheetView favorite long-press).
 * - Dependencies: WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, strings.xml.
 * - Public entries: RenameDialog.show.
 * - Side effects: Displays a modal Dialog with soft keyboard, invokes onSave callback, and notifies onDismiss callback.
 */
package id.sanja.launcher.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.sanja.launcher.R

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

object RenameDialog {

    fun show(
        context: Context,
        originalLabel: String,
        currentCustomLabel: String?,
        palette: WallpaperTheme.Palette,
        onDismiss: ((Dialog) -> Unit)? = null,
        onSave: (String?) -> Unit,
    ): Dialog {
        val ui = palette.ui
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
            setPadding(context.dp(24), context.dp(22), context.dp(24), context.dp(18))
        }

        val title = TextView(context).apply {
            setText(R.string.rename_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
        }
        card.addView(title)

        if (currentCustomLabel != null) {
            val subtitle = TextView(context).apply {
                text = context.getString(R.string.rename_original_fmt, originalLabel)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurfaceMuted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = context.dp(4)
                }
            }
            card.addView(subtitle)
        }

        val inputBg = GradientDrawable().apply {
            cornerRadius = context.dpFloat(16)
            setColor(ui.surfaceElevated)
            setStroke(maxOf(1, context.dp(1)), ui.surfaceStroke)
        }

        val input = EditText(context).apply {
            setText(currentCustomLabel ?: originalLabel)
            selectAll()
            setHint(R.string.rename_hint)
            setHintTextColor(ui.onSurfaceMuted)
            setTextColor(ui.onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = LauncherFonts.ui(context)
            background = inputBg
            isSingleLine = true
            maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setPadding(context.dp(16), context.dp(13), context.dp(16), context.dp(13))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(16)
            }
        }
        card.addView(input)

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(18)
            }
        }

        if (currentCustomLabel != null) {
            actions.addView(
                NiagaraChrome.buildPillButton(
                    ctx = context,
                    label = context.getString(R.string.action_reset),
                    ui = ui,
                    icon = NiagaraIcons.Kind.RESET,
                ) {
                    if (!dialog.isShowing) return@buildPillButton
                    dialog.dismiss()
                    onSave(null)
                },
            )
        }

        actions.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })

        actions.addView(
            NiagaraChrome.buildPillButton(
                ctx = context,
                label = context.getString(R.string.action_cancel),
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
                label = context.getString(R.string.action_save),
                ui = ui,
                primary = true,
                icon = NiagaraIcons.Kind.CHECK,
            ) {
                if (!dialog.isShowing) return@buildPillButton
                val text = input.text?.toString()
                dialog.dismiss()
                onSave(text)
            },
        )

        card.addView(actions)

        input.setOnEditorActionListener { _, actionId, event ->
            val isDone = actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isDone) {
                if (dialog.isShowing) {
                    val text = input.text?.toString()
                    dialog.dismiss()
                    onSave(text)
                }
                true
            } else {
                false
            }
        }

        if (onDismiss != null) {
            dialog.setOnDismissListener { onDismiss(dialog) }
        }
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
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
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
        input.requestFocus()
        return dialog
    }
}
