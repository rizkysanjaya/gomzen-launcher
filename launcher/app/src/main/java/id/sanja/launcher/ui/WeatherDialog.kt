/*
 * Header Doc:
 * - Purpose: System Light/Dark Niagara-style weather detail card and location picker modal dialogs with scrollable content and cancellable async jobs.
 * - Used by: HomeActivity (on inline weather chip click or Settings weather location action).
 * - Dependencies: WeatherRepository, WeatherSnapshot, WeatherIconDrawable, WallpaperTheme, UiTheme, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, strings.xml, kotlinx.coroutines.
 * - Public entries: WeatherDialog (showDetails, showLocationPicker).
 * - Side effects: Displays modal Dialogs (focusing city input with SOFT_INPUT_STATE_VISIBLE in location picker), triggers/cancels network and location coroutines asynchronously, notifies onDismiss callback.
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
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.weather.WeatherRepository
import id.sanja.launcher.weather.WeatherSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

object WeatherDialog {

    fun showDetails(
        context: Context,
        snapshot: WeatherSnapshot,
        useFahrenheit: Boolean,
        palette: WallpaperTheme.Palette,
        onRefresh: () -> Unit,
        onChangeLocation: () -> Unit,
        onDismiss: ((Dialog) -> Unit)? = null,
    ): Dialog {
        val ui = palette.ui
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
            setPadding(context.dp(22), context.dp(22), context.dp(22), context.dp(18))
        }

        val heroCard = NiagaraChrome.buildSectionCard(context, ui).apply {
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        }
        val heroRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconView = ImageView(context).apply {
            setImageDrawable(
                WeatherIconDrawable().apply {
                    update(snapshot.weatherCode, snapshot.isDay, ui.accent)
                },
            )
            layoutParams = LinearLayout.LayoutParams(context.dp(36), context.dp(36))
        }
        val tempView = TextView(context).apply {
            text = WeatherRepository.formatTempWithUnit(snapshot.tempC, useFahrenheit)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = context.dp(14)
            }
        }
        val metaCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(14)
            }
        }
        val conditionTv = TextView(context).apply {
            text = WeatherRepository.conditionLabel(snapshot.weatherCode)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val cityTv = TextView(context).apply {
            text = snapshot.cityName
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurfaceMuted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaCol.addView(conditionTv)
        metaCol.addView(cityTv)
        heroRow.addView(iconView)
        heroRow.addView(tempView)
        heroRow.addView(metaCol)
        heroCard.addView(heroRow)

        val feelsText = context.getString(
            R.string.weather_feels_like_fmt,
            WeatherRepository.formatTemp(snapshot.apparentTempC, useFahrenheit),
        )
        val highLowText = context.getString(
            R.string.weather_high_low_fmt,
            WeatherRepository.formatTemp(snapshot.highC, useFahrenheit),
            WeatherRepository.formatTemp(snapshot.lowC, useFahrenheit),
        )
        val detailLine = TextView(context).apply {
            text = "$feelsText  ·  $highLowText"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurfaceMuted)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(12)
            }
        }
        heroCard.addView(detailLine)

        val ageLine = TextView(context).apply {
            text = formatAge(context, snapshot.fetchedAtMs)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurfaceMuted)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(4)
            }
        }
        heroCard.addView(ageLine)
        card.addView(heroCard)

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

        actions.addView(
            NiagaraChrome.buildPillButton(
                ctx = context,
                label = context.getString(R.string.weather_action_location),
                ui = ui,
                icon = NiagaraIcons.Kind.LOCATION,
            ) {
                if (!dialog.isShowing) return@buildPillButton
                dialog.dismiss()
                onChangeLocation()
            },
        )
        actions.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })
        actions.addView(
            NiagaraChrome.buildIconCircleButton(
                ctx = context,
                kind = NiagaraIcons.Kind.REFRESH,
                ui = ui,
                sizeDp = 38,
                iconDp = 18,
            ) {
                if (!dialog.isShowing) return@buildIconCircleButton
                dialog.dismiss()
                onRefresh()
            }.apply {
                contentDescription = context.getString(R.string.weather_action_refresh)
                layoutParams = LinearLayout.LayoutParams(context.dp(38), context.dp(38)).apply {
                    marginEnd = context.dp(8)
                }
            },
        )
        actions.addView(
            NiagaraChrome.buildPillButton(
                ctx = context,
                label = context.getString(R.string.weather_action_close),
                ui = ui,
                primary = true,
            ) {
                if (dialog.isShowing) dialog.dismiss()
            },
        )
        card.addView(actions)

        if (onDismiss != null) {
            dialog.setOnDismissListener { onDismiss(dialog) }
        }
        configureDialogWindow(context, dialog, card, showKeyboard = false)
        dialog.show()
        animateCardIn(card)
        return dialog
    }

    fun showLocationPicker(
        context: Context,
        currentCity: String?,
        palette: WallpaperTheme.Palette,
        coroutineScope: CoroutineScope,
        onUseGps: suspend () -> Result<WeatherSnapshot>,
        onSaveCity: suspend (String) -> Result<WeatherSnapshot>,
        onDismiss: ((Dialog) -> Unit)? = null,
    ): Dialog {
        val ui = palette.ui
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
            setPadding(context.dp(22), context.dp(22), context.dp(22), context.dp(18))
        }

        val title = TextView(context).apply {
            setText(R.string.weather_location_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
        }
        card.addView(title)

        if (!currentCity.isNullOrBlank()) {
            val subtitle = TextView(context).apply {
                text = currentCity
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
            if (!currentCity.isNullOrBlank()) {
                setText(currentCity)
                selectAll()
            }
            setHint(R.string.weather_city_hint)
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

        val statusView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurfaceMuted)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(8)
            }
        }
        card.addView(statusView)

        lateinit var gpsBtn: LinearLayout
        lateinit var saveBtn: LinearLayout
        gpsBtn = NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.weather_use_gps),
            ui = ui,
            icon = NiagaraIcons.Kind.LOCATION,
        ) {}
        gpsBtn.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = context.dp(12)
        }
        card.addView(gpsBtn)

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
        actions.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })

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
        saveBtn = NiagaraChrome.buildPillButton(
            ctx = context,
            label = context.getString(R.string.action_save),
            ui = ui,
            primary = true,
            icon = NiagaraIcons.Kind.CHECK,
        ) {}

        var busy = false
        var activeJob: Job? = null

        dialog.setOnDismissListener {
            activeJob?.cancel()
            activeJob = null
            onDismiss?.invoke(dialog)
        }

        fun setBusy(active: Boolean) {
            busy = active
            saveBtn.isEnabled = !active
            gpsBtn.isEnabled = !active
            saveBtn.alpha = if (active) 0.45f else 1f
            gpsBtn.alpha = if (active) 0.45f else 1f
            if (active) {
                statusView.setText(R.string.weather_loading)
                statusView.setTextColor(ui.onSurfaceMuted)
                statusView.visibility = View.VISIBLE
            }
        }

        fun submitCity() {
            if (busy || !dialog.isShowing) return
            val query = input.text?.toString().orEmpty().trim()
            if (query.isEmpty()) {
                statusView.setText(R.string.weather_city_not_found)
                statusView.setTextColor(ui.danger)
                statusView.visibility = View.VISIBLE
                return
            }
            setBusy(true)
            activeJob?.cancel()
            activeJob = coroutineScope.launch {
                var dismissed = false
                try {
                    val res = onSaveCity(query)
                    if (!dialog.isShowing) return@launch
                    if (res.isSuccess) {
                        dismissed = true
                        dialog.dismiss()
                    } else {
                        val err = res.exceptionOrNull()
                        statusView.setText(
                            if (err is WeatherRepository.CityNotFoundException) {
                                R.string.weather_city_not_found
                            } else {
                                R.string.weather_fetch_failed
                            },
                        )
                        statusView.setTextColor(ui.danger)
                        statusView.visibility = View.VISIBLE
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    if (dialog.isShowing) {
                        statusView.setText(R.string.weather_fetch_failed)
                        statusView.setTextColor(ui.danger)
                        statusView.visibility = View.VISIBLE
                    }
                } finally {
                    activeJob = null
                    if (!dismissed && dialog.isShowing) {
                        setBusy(false)
                    }
                }
            }
        }

        saveBtn.setOnClickListener { submitCity() }

        gpsBtn.setOnClickListener {
            if (busy || !dialog.isShowing) return@setOnClickListener
            setBusy(true)
            activeJob?.cancel()
            activeJob = coroutineScope.launch {
                var dismissed = false
                try {
                    val res = onUseGps()
                    if (!dialog.isShowing) return@launch
                    if (res.isSuccess) {
                        dismissed = true
                        dialog.dismiss()
                    } else {
                        val err = res.exceptionOrNull()
                        if (err is SecurityException) {
                            statusView.visibility = View.GONE
                        } else {
                            statusView.setText(R.string.weather_gps_unavailable)
                            statusView.setTextColor(ui.danger)
                            statusView.visibility = View.VISIBLE
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    if (dialog.isShowing) {
                        statusView.setText(R.string.weather_gps_unavailable)
                        statusView.setTextColor(ui.danger)
                        statusView.visibility = View.VISIBLE
                    }
                } finally {
                    activeJob = null
                    if (!dismissed && dialog.isShowing) {
                        setBusy(false)
                    }
                }
            }
        }

        input.setOnEditorActionListener { _, actionId, event ->
            val isDone = actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isDone) {
                submitCity()
                true
            } else {
                false
            }
        }

        actions.addView(cancelBtn)
        actions.addView(saveBtn)
        card.addView(actions)

        configureDialogWindow(context, dialog, card, showKeyboard = true)
        dialog.show()
        animateCardIn(card)
        input.requestFocus()
        return dialog
    }

    private fun animateCardIn(card: View) {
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
    }

    private fun configureDialogWindow(
        context: Context,
        dialog: Dialog,
        card: View,
        showKeyboard: Boolean,
    ) {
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
            if (showKeyboard) {
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }
        }
    }

    private fun formatAge(context: Context, fetchedAtMs: Long): String {
        val diffMin = ((System.currentTimeMillis() - fetchedAtMs).coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            diffMin < 1 -> context.getString(R.string.weather_updated_just_now)
            diffMin < 60 -> context.getString(R.string.weather_updated_min_fmt, diffMin)
            else -> context.getString(R.string.weather_updated_hr_fmt, diffMin / 60)
        }
    }
}
