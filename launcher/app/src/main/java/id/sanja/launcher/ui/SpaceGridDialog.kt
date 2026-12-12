/*
 * Header Doc:
 * - Purpose: System Light/Dark Niagara-style scrollable dialog allowing custom selection of Space grid Columns and Rows with min/max disabled stepper feedback.
 * - Used by: HomeActivity (from WidgetMenuView / WorkspaceOverviewView Space Grid size action).
 * - Dependencies: SpacePageConfig, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, strings.xml.
 * - Public entries: SpaceGridDialog.show.
 * - Side effects: Displays a modal Dialog, disables and dims +/- stepper controls at min/max bounds, invokes onSave(cols, rows) on save, and notifies onDismiss callback.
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
import id.sanja.launcher.model.SpacePageConfig

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

object SpaceGridDialog {

    private data class StepperRowViews(
        val row: LinearLayout,
        val decBtn: View,
        val valueView: TextView,
        val incBtn: View,
    )

    fun show(
        context: Context,
        currentCols: Int,
        currentRows: Int,
        palette: WallpaperTheme.Palette,
        onDismiss: ((Dialog) -> Unit)? = null,
        onSave: (Int, Int) -> Unit,
    ): Dialog {
        val ui = palette.ui
        var cols = currentCols.coerceIn(SpacePageConfig.MIN_GRID_COLS, SpacePageConfig.MAX_GRID_COLS)
        var rows = currentRows.coerceIn(SpacePageConfig.MIN_GRID_ROWS, SpacePageConfig.MAX_GRID_ROWS)

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
            setPadding(context.dp(22), context.dp(22), context.dp(22), context.dp(18))
        }

        val title = TextView(context).apply {
            setText(R.string.space_grid_dialog_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
            setPadding(context.dp(2), 0, 0, context.dp(12))
        }
        card.addView(title)

        val section = NiagaraChrome.buildSectionCard(context, ui)
        section.setPadding(context.dp(14), context.dp(8), context.dp(12), context.dp(8))

        lateinit var colsValueView: TextView
        lateinit var colsDecBtn: View
        lateinit var colsIncBtn: View
        lateinit var rowsValueView: TextView
        lateinit var rowsDecBtn: View
        lateinit var rowsIncBtn: View

        fun syncCounts() {
            colsValueView.text = cols.toString()
            rowsValueView.text = rows.toString()

            val canDecCols = cols > SpacePageConfig.MIN_GRID_COLS
            val canIncCols = cols < SpacePageConfig.MAX_GRID_COLS
            colsDecBtn.isEnabled = canDecCols
            colsDecBtn.alpha = if (canDecCols) 1f else 0.35f
            colsIncBtn.isEnabled = canIncCols
            colsIncBtn.alpha = if (canIncCols) 1f else 0.35f

            val canDecRows = rows > SpacePageConfig.MIN_GRID_ROWS
            val canIncRows = rows < SpacePageConfig.MAX_GRID_ROWS
            rowsDecBtn.isEnabled = canDecRows
            rowsDecBtn.alpha = if (canDecRows) 1f else 0.35f
            rowsIncBtn.isEnabled = canIncRows
            rowsIncBtn.alpha = if (canIncRows) 1f else 0.35f
        }

        fun buildStepperRow(
            labelRes: Int,
            decDescRes: Int,
            incDescRes: Int,
            onDec: () -> Unit,
            onInc: () -> Unit,
        ): StepperRowViews {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(52)
            }
            val label = TextView(context).apply {
                setText(labelRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val decBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.MINUS, ui, 36, 16) {
                onDec()
                syncCounts()
            }.apply {
                contentDescription = context.getString(decDescRes)
            }
            val valueView = TextView(context).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.accent)
                layoutParams = LinearLayout.LayoutParams(context.dp(42), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val incBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.PLUS, ui, 36, 16) {
                onInc()
                syncCounts()
            }.apply {
                contentDescription = context.getString(incDescRes)
            }
            row.addView(label)
            row.addView(decBtn)
            row.addView(valueView)
            row.addView(incBtn)
            return StepperRowViews(row, decBtn, valueView, incBtn)
        }

        val colsStepper = buildStepperRow(
            labelRes = R.string.space_grid_columns,
            decDescRes = R.string.space_grid_dec_cols_desc,
            incDescRes = R.string.space_grid_inc_cols_desc,
            onDec = { cols = (cols - 1).coerceAtLeast(SpacePageConfig.MIN_GRID_COLS) },
            onInc = { cols = (cols + 1).coerceAtMost(SpacePageConfig.MAX_GRID_COLS) },
        )
        colsDecBtn = colsStepper.decBtn
        colsValueView = colsStepper.valueView
        colsIncBtn = colsStepper.incBtn
        section.addView(colsStepper.row)

        section.addView(View(context).apply {
            setBackgroundColor(ui.divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                topMargin = context.dp(4)
                bottomMargin = context.dp(4)
            }
        })

        val rowsStepper = buildStepperRow(
            labelRes = R.string.space_grid_rows,
            decDescRes = R.string.space_grid_dec_rows_desc,
            incDescRes = R.string.space_grid_inc_rows_desc,
            onDec = { rows = (rows - 1).coerceAtLeast(SpacePageConfig.MIN_GRID_ROWS) },
            onInc = { rows = (rows + 1).coerceAtMost(SpacePageConfig.MAX_GRID_ROWS) },
        )
        rowsDecBtn = rowsStepper.decBtn
        rowsValueView = rowsStepper.valueView
        rowsIncBtn = rowsStepper.incBtn
        section.addView(rowsStepper.row)
        card.addView(section)
        syncCounts()

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(18)
            }
        }
        val resetBtn = NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.action_reset),
            ui = ui,
            icon = NiagaraIcons.Kind.RESET,
        ) {
            cols = SpacePageConfig.DEFAULT_GRID_COLS
            rows = SpacePageConfig.DEFAULT_GRID_ROWS
            syncCounts()
        }
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val cancelBtn = NiagaraChrome.buildPillButton(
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
        }
        val saveBtn = NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.action_save),
            ui = ui,
            primary = true,
            icon = NiagaraIcons.Kind.CHECK,
        ) {
            if (!dialog.isShowing) return@buildPillButton
            dialog.dismiss()
            onSave(cols, rows)
        }
        actions.addView(resetBtn)
        actions.addView(spacer)
        actions.addView(cancelBtn)
        actions.addView(saveBtn)
        card.addView(actions)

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
            val maxW = (context.resources.displayMetrics.widthPixels - context.dp(44))
                .coerceAtMost(context.dp(348))
            setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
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
