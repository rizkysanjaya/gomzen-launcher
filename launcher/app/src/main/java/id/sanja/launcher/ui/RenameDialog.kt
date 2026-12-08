/*
 * Header Doc:
 * - Purpose: Adaptive Niagara-style dialog for renaming a favorite app or resetting its custom label.
 * - Used by: HomeActivity (from AppPopupView Rename action and SettingsSheetView favorite long-press).
 * - Dependencies: Tokens, WallpaperTheme, strings.xml.
 * - Public entries: RenameDialog.show.
 * - Side effects: Displays a modal Dialog with soft keyboard and invokes onSave callback.
 */
package id.sanja.launcher.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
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
        onSave: (String?) -> Unit,
    ): Dialog {
        val isDark = palette.isDarkWallpaper
        val bgColor = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val borderColor = if (isDark) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = context.dpFloat(Tokens.POPUP_CORNER_RADIUS_DP)
                setColor(bgColor)
            }
            setPadding(context.dp(24), context.dp(20), context.dp(24), context.dp(16))
        }

        val title = TextView(context).apply {
            setText(R.string.rename_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
        }
        card.addView(title)

        if (currentCustomLabel != null) {
            val subtitle = TextView(context).apply {
                text = context.getString(R.string.rename_original_fmt, originalLabel)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(muted)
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
            cornerRadius = context.dpFloat(12)
            setColor(if (isDark) 0x1AFFFFFF else 0x0F000000)
            setStroke(context.dp(1), borderColor)
        }

        val input = EditText(context).apply {
            setText(currentCustomLabel ?: originalLabel)
            selectAll()
            setHint(R.string.rename_hint)
            setHintTextColor(muted)
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Tokens.FONT_REGULAR, Typeface.NORMAL)
            background = inputBg
            isSingleLine = true
            maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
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
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(16)
            }
        }

        fun pillRipple(): RippleDrawable {
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = context.dpFloat(10)
                setColor(Color.BLACK)
            }
            return RippleDrawable(ColorStateList.valueOf(if (isDark) 0x26FFFFFF else 0x1A000000), null, mask)
        }

        fun actionButton(labelRes: Int, color: Int, bold: Boolean, onClick: () -> Unit): TextView =
            TextView(context).apply {
                setText(labelRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create(if (bold) Tokens.FONT_MEDIUM else Tokens.FONT_REGULAR, Typeface.NORMAL)
                setTextColor(color)
                gravity = Gravity.CENTER
                background = pillRipple()
                minimumHeight = context.dp(40)
                setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                setOnClickListener { onClick() }
            }

        if (currentCustomLabel != null) {
            actions.addView(
                actionButton(R.string.action_reset, muted, bold = false) {
                    dialog.dismiss()
                    onSave(null)
                },
            )
        }

        actions.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })

        actions.addView(
            actionButton(R.string.action_cancel, muted, bold = false) {
                dialog.dismiss()
            },
        )

        actions.addView(
            actionButton(R.string.action_save, Tokens.ACCENT_BLUE, bold = true) {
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
                val text = input.text?.toString()
                dialog.dismiss()
                onSave(text)
                true
            } else {
                false
            }
        }

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxW = context.dp(Tokens.POPUP_MAX_WIDTH_DP)
            val targetW = (context.resources.displayMetrics.widthPixels - context.dp(48)).coerceAtMost(maxW)
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
        dialog.show()
        input.requestFocus()
        return dialog
    }
}
