/*
 * Header Doc:
 * - Purpose: Floating Niagara-style resize bar with custom slider and pill button for adjusting custom widget height.
 * - Used by: HomeActivity (opened when user picks "Resize widget" in WidgetMenuView).
 * - Dependencies: CustomWidgetItem, WallpaperTheme, UiTheme, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, strings.xml.
 * - Public entries: WidgetResizeBarView (Callbacks, isOpen, updateInsets, show, applyLiveTheme, commitAndDismiss, dismiss).
 * - Side effects: Emits live height updates while dragging NiagaraSliderView and final commit on Done; cancels animators on detach and skips theme rebuilds while GONE.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.model.CustomWidgetItem

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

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
    private val slider: NiagaraSliderView
    private val controlsRow: LinearLayout
    private var doneBtn: LinearLayout
    private var bottomInset = 0
    private var activeWidgetId = -1
    private var currentHeightDp = CustomWidgetItem.DEFAULT_HEIGHT_DP
    private var currentUi: UiTheme.Palette = UiTheme.DARK
    private var isDismissing = false

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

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
            elevation = context.dp(14).toFloat()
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
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        dpReadout = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(context)
        }
        headerRow.addView(titleView)
        headerRow.addView(dpReadout)

        controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        slider = NiagaraSliderView(context).apply {
            setRange(CustomWidgetItem.MIN_HEIGHT_DP, CustomWidgetItem.MAX_HEIGHT_DP, currentHeightDp)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(12)
            }
            onValueChanged = { newDp ->
                if (activeWidgetId >= 0) {
                    currentHeightDp = CustomWidgetItem.clampHeightDp(newDp)
                    dpReadout.text = context.getString(R.string.widget_resize_dp_fmt, currentHeightDp)
                    callbacks.onHeightChanged(activeWidgetId, currentHeightDp)
                }
            }
        }
        doneBtn = NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.move_widget_done),
            ui = currentUi,
            primary = true,
            icon = NiagaraIcons.Kind.CHECK,
        ) {
            commitAndDismiss()
        }
        controlsRow.addView(slider)
        controlsRow.addView(doneBtn)

        card.addView(headerRow)
        card.addView(controlsRow)
        addView(card)
    }

    fun updateInsets(bottom: Int) {
        bottomInset = bottom
        setPadding(context.dp(18), 0, context.dp(18), bottomInset + context.dp(16))
    }

    fun show(item: CustomWidgetItem, palette: WallpaperTheme.Palette) {
        isDismissing = false
        activeWidgetId = item.appWidgetId
        currentHeightDp = CustomWidgetItem.clampHeightDp(item.heightDp)
        titleView.text = item.label.ifBlank { context.getString(R.string.widget_resize_title) }
        dpReadout.text = context.getString(R.string.widget_resize_dp_fmt, currentHeightDp)
        slider.setRange(CustomWidgetItem.MIN_HEIGHT_DP, CustomWidgetItem.MAX_HEIGHT_DP, currentHeightDp)

        applyThemeInternal(palette)

        visibility = View.VISIBLE
        NiagaraMotion.animateSheetEnter(this, card)
    }

    fun applyLiveTheme(palette: WallpaperTheme.Palette) {
        currentUi = palette.ui
        if (visibility != View.VISIBLE) return
        applyThemeInternal(palette)
    }

    private fun applyThemeInternal(palette: WallpaperTheme.Palette) {
        currentUi = palette.ui
        card.background = NiagaraChrome.surfaceCardDrawable(currentUi, 24, context)
        titleView.setTextColor(currentUi.onSurface)
        dpReadout.setTextColor(currentUi.accent)
        slider.applyTheme(currentUi)

        controlsRow.removeView(doneBtn)
        doneBtn = NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.move_widget_done),
            ui = currentUi,
            primary = true,
            icon = NiagaraIcons.Kind.CHECK,
        ) {
            commitAndDismiss()
        }
        controlsRow.addView(doneBtn)
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        card.animate().cancel()
        isDismissing = false
        super.onDetachedFromWindow()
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
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        activeWidgetId = -1
        NiagaraMotion.animateSheetExit(this, card) {
            isDismissing = false
            visibility = View.GONE
        }
    }
}
