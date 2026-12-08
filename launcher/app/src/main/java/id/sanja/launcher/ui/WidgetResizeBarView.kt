/*
 * Header Doc:
 * - Purpose: Floating bottom bar with live SeekBar for resizing an embedded custom AppWidget height on Home.
 * - Used by: HomeActivity (opened when user picks "Resize widget" in WidgetMenuView).
 * - Dependencies: CustomWidgetItem, WallpaperTheme, Tokens, strings.xml.
 * - Public entries: WidgetResizeBarView (Callbacks, isOpen, updateInsets, show, dismiss).
 * - Side effects: Emits live height updates while dragging SeekBar and final commit on Done.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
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
import android.widget.SeekBar
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.model.CustomWidgetItem

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class WidgetResizeBarView(
    context: Context,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onHeightChanged(appWidgetId: Int, heightDp: Int)
        fun onFinishResize(appWidgetId: Int, heightDp: Int)
    }

    private val card: LinearLayout
    private val titleView: TextView
    private val dpReadout: TextView
    private val seekBar: SeekBar
    private val doneBtn: TextView
    private var bottomInset = 0
    private var activeWidgetId = -1
    private var currentHeightDp = CustomWidgetItem.DEFAULT_HEIGHT_DP

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = false
        layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        )

        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(12)
            setPadding(context.dp(20), context.dp(14), context.dp(20), context.dp(14))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            )
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = context.dp(6)
            }
        }
        titleView = TextView(context).apply {
            setText(R.string.widget_resize_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        dpReadout = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
        }
        headerRow.addView(titleView)
        headerRow.addView(dpReadout)

        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        seekBar = SeekBar(context).apply {
            max = CustomWidgetItem.MAX_HEIGHT_DP - CustomWidgetItem.MIN_HEIGHT_DP
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(12)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || activeWidgetId < 0) return
                    currentHeightDp = CustomWidgetItem.clampHeightDp(CustomWidgetItem.MIN_HEIGHT_DP + progress)
                    dpReadout.text = context.getString(R.string.widget_resize_dp_fmt, currentHeightDp)
                    callbacks.onHeightChanged(activeWidgetId, currentHeightDp)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        doneBtn = TextView(context).apply {
            setText(R.string.move_widget_done)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
            setOnClickListener {
                commitAndDismiss()
            }
        }
        controlsRow.addView(seekBar)
        controlsRow.addView(doneBtn)

        card.addView(headerRow)
        card.addView(controlsRow)
        addView(card)
    }

    fun updateInsets(bottom: Int) {
        bottomInset = bottom
        setPadding(context.dp(20), 0, context.dp(20), bottomInset + context.dp(16))
    }

    fun show(item: CustomWidgetItem, palette: WallpaperTheme.Palette) {
        activeWidgetId = item.appWidgetId
        currentHeightDp = CustomWidgetItem.clampHeightDp(item.heightDp)

        val isDark = palette.isDarkWallpaper
        val bgColor = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED

        card.background = GradientDrawable().apply {
            cornerRadius = context.dpFloat(22)
            setColor(bgColor)
        }
        titleView.text = item.label.ifBlank { context.getString(R.string.widget_resize_title) }
        titleView.setTextColor(primary)
        dpReadout.text = context.getString(R.string.widget_resize_dp_fmt, currentHeightDp)
        dpReadout.setTextColor(muted)

        seekBar.progress = currentHeightDp - CustomWidgetItem.MIN_HEIGHT_DP
        seekBar.progressTintList = ColorStateList.valueOf(Tokens.ACCENT_BLUE)
        seekBar.thumbTintList = ColorStateList.valueOf(Tokens.ACCENT_BLUE)

        val doneBg = GradientDrawable().apply {
            cornerRadius = context.dpFloat(16)
            setColor(Tokens.ACCENT_BLUE)
        }
        doneBtn.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), doneBg, doneBg)
        doneBtn.setTextColor(0xFF0E1420.toInt())

        animate().cancel()
        alpha = 0f
        translationY = context.dpFloat(32)
        visibility = View.VISIBLE
        animate().alpha(1f).translationY(0f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
    }

    fun commitAndDismiss() {
        if (!isOpen) return
        val id = activeWidgetId
        val height = currentHeightDp
        dismiss()
        if (id >= 0) {
            callbacks.onFinishResize(id, height)
        }
    }

    fun dismiss() {
        if (!isOpen) return
        animate().cancel()
        visibility = View.GONE
        activeWidgetId = -1
    }
}
