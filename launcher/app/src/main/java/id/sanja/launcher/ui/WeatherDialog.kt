/*
 * Header Doc:
 * - Purpose: Adaptive Niagara-style weather detail card and location picker modal dialogs.
 * - Used by: HomeActivity (on inline weather chip click or Settings weather location action).
 * - Dependencies: WeatherRepository, WeatherSnapshot, WeatherIconDrawable, Tokens, WallpaperTheme, strings.xml, kotlinx.coroutines.
 * - Public entries: WeatherDialog (showDetails, showLocationPicker).
 * - Side effects: Displays modal Dialogs, triggers network/location callbacks asynchronously.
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.weather.WeatherRepository
import id.sanja.launcher.weather.WeatherSnapshot
import kotlinx.coroutines.CoroutineScope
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
    ): Dialog {
        val isDark = palette.isDarkWallpaper
        val bgColor = if (isDark) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDark) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDark) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = context.dpFloat(Tokens.POPUP_CORNER_RADIUS_DP)
                setColor(bgColor)
            }
            setPadding(context.dp(24), context.dp(22), context.dp(24), context.dp(16))
        }

        // Top summary row: icon + temp + condition/city
        val heroRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconView = ImageView(context).apply {
            setImageDrawable(
                WeatherIconDrawable().apply {
                    update(snapshot.weatherCode, snapshot.isDay, primary)
                },
            )
            layoutParams = LinearLayout.LayoutParams(context.dp(36), context.dp(36))
        }
        val tempView = TextView(context).apply {
            text = WeatherRepository.formatTempWithUnit(snapshot.tempC, useFahrenheit)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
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
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val cityTv = TextView(context).apply {
            text = snapshot.cityName
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaCol.addView(conditionTv)
        metaCol.addView(cityTv)
        heroRow.addView(iconView)
        heroRow.addView(tempView)
        heroRow.addView(metaCol)
        card.addView(heroRow)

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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(muted)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(14)
            }
        }
        card.addView(detailLine)

        val ageLine = TextView(context).apply {
            text = formatAge(context, snapshot.fetchedAtMs)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(muted)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(4)
            }
        }
        card.addView(ageLine)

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
            actionButton(context, R.string.weather_action_location, muted, isDark, bold = false) {
                dialog.dismiss()
                onChangeLocation()
            },
        )
        actions.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })
        actions.addView(
            actionButton(context, R.string.weather_action_refresh, muted, isDark, bold = false) {
                dialog.dismiss()
                onRefresh()
            },
        )
        actions.addView(
            actionButton(context, R.string.weather_action_close, Tokens.ACCENT_BLUE, isDark, bold = true) {
                dialog.dismiss()
            },
        )
        card.addView(actions)

        configureDialogWindow(context, dialog, card, showKeyboard = false)
        dialog.show()
        return dialog
    }

    fun showLocationPicker(
        context: Context,
        currentCity: String?,
        palette: WallpaperTheme.Palette,
        coroutineScope: CoroutineScope,
        onUseGps: suspend () -> Result<WeatherSnapshot>,
        onSaveCity: suspend (String) -> Result<WeatherSnapshot>,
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
            setText(R.string.weather_location_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
        }
        card.addView(title)

        if (!currentCity.isNullOrBlank()) {
            val subtitle = TextView(context).apply {
                text = currentCity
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
            if (!currentCity.isNullOrBlank()) {
                setText(currentCity)
                selectAll()
            }
            setHint(R.string.weather_city_hint)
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

        val statusView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(muted)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(8)
            }
        }
        card.addView(statusView)

        val gpsBtn = TextView(context).apply {
            setText(R.string.weather_use_gps)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(Tokens.ACCENT_BLUE)
            gravity = Gravity.CENTER_VERTICAL
            background = pillRipple(context, isDark)
            minimumHeight = context.dp(40)
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(10)
            }
        }
        card.addView(gpsBtn)

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(12)
            }
        }
        actions.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })

        lateinit var saveBtn: TextView
        val cancelBtn = actionButton(context, R.string.action_cancel, muted, isDark, bold = false) {
            dialog.dismiss()
        }
        saveBtn = actionButton(context, R.string.action_save, Tokens.ACCENT_BLUE, isDark, bold = true) {}

        var busy = false
        fun setBusy(active: Boolean) {
            busy = active
            saveBtn.isEnabled = !active
            gpsBtn.isEnabled = !active
            saveBtn.alpha = if (active) 0.45f else 1f
            gpsBtn.alpha = if (active) 0.45f else 1f
            if (active) {
                statusView.setText(R.string.weather_loading)
                statusView.setTextColor(muted)
                statusView.visibility = View.VISIBLE
            }
        }

        fun submitCity() {
            if (busy) return
            val query = input.text?.toString().orEmpty().trim()
            if (query.isEmpty()) {
                statusView.setText(R.string.weather_city_not_found)
                statusView.setTextColor(ERROR_COLOR)
                statusView.visibility = View.VISIBLE
                return
            }
            setBusy(true)
            coroutineScope.launch {
                val res = onSaveCity(query)
                if (!dialog.isShowing) return@launch
                if (res.isSuccess) {
                    dialog.dismiss()
                } else {
                    setBusy(false)
                    val err = res.exceptionOrNull()
                    statusView.setText(
                        if (err is WeatherRepository.CityNotFoundException) {
                            R.string.weather_city_not_found
                        } else {
                            R.string.weather_fetch_failed
                        },
                    )
                    statusView.setTextColor(ERROR_COLOR)
                    statusView.visibility = View.VISIBLE
                }
            }
        }

        saveBtn.setOnClickListener { submitCity() }

        gpsBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            setBusy(true)
            coroutineScope.launch {
                val res = onUseGps()
                if (!dialog.isShowing) return@launch
                if (res.isSuccess) {
                    dialog.dismiss()
                } else {
                    setBusy(false)
                    val err = res.exceptionOrNull()
                    if (err is SecurityException) {
                        // Permission prompt launched by caller; keep dialog clean so user can also enter a city.
                        statusView.visibility = View.GONE
                    } else {
                        statusView.setText(R.string.weather_gps_unavailable)
                        statusView.setTextColor(ERROR_COLOR)
                        statusView.visibility = View.VISIBLE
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

        configureDialogWindow(context, dialog, card, showKeyboard = false)
        dialog.show()
        return dialog
    }

    private fun configureDialogWindow(
        context: Context,
        dialog: Dialog,
        card: View,
        showKeyboard: Boolean,
    ) {
        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxW = context.dp(Tokens.POPUP_MAX_WIDTH_DP)
            val targetW = (context.resources.displayMetrics.widthPixels - context.dp(48)).coerceAtMost(maxW)
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (showKeyboard) {
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            }
        }
    }

    private fun pillRipple(context: Context, isDark: Boolean): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dpFloat(10)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(if (isDark) 0x26FFFFFF else 0x1A000000), null, mask)
    }

    private fun actionButton(
        context: Context,
        labelRes: Int,
        color: Int,
        isDark: Boolean,
        bold: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        setText(labelRes)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.create(if (bold) Tokens.FONT_MEDIUM else Tokens.FONT_REGULAR, Typeface.NORMAL)
        setTextColor(color)
        gravity = Gravity.CENTER
        background = pillRipple(context, isDark)
        minimumHeight = context.dp(40)
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        setOnClickListener { onClick() }
    }

    private fun formatAge(context: Context, fetchedAtMs: Long): String {
        val diffMin = ((System.currentTimeMillis() - fetchedAtMs).coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            diffMin < 1 -> context.getString(R.string.weather_updated_just_now)
            diffMin < 60 -> context.getString(R.string.weather_updated_min_fmt, diffMin)
            else -> context.getString(R.string.weather_updated_hr_fmt, diffMin / 60)
        }
    }

    private const val ERROR_COLOR = 0xFFE57373.toInt()
}
