/*
 * Header Doc:
 * - Purpose: Minimal core Niagara settings bottom sheet (default home, move widget, custom widgets, label/clock/weather/media/gesture toggles, favorites & rename, hidden apps).
 * - Used by: HomeActivity (opened from Search menu button, WidgetMenuView, or Clock/Media long-press).
 * - Dependencies: AppRepository, IconLoader, WallpaperTheme, Tokens, strings.xml.
 * - Public entries: SettingsSheetView (SettingsState, Callbacks, isOpen, updateInsets, open, refresh, dismiss).
 * - Side effects: Animates sheet visibility; dispatches preference/favorites/hidden/weather/media/gesture/layout/widget callbacks to HomeActivity.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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
import android.widget.Switch
import android.widget.TextView
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class SettingsSheetView(
    context: Context,
    private val iconLoader: IconLoader,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    data class SettingsState(
        val apps: List<AppRepository.InstalledApp>,
        val favoriteKeys: Set<String>,
        val customLabels: Map<String, String>,
        val hiddenKeys: Set<String>,
        val hideFavoriteLabels: Boolean,
        val use24Hour: Boolean,
        val showWeather: Boolean,
        val weatherLocationLabel: String,
        val useFahrenheit: Boolean,
        val showMediaPlayer: Boolean,
        val hasMediaAccess: Boolean,
        val doubleTapToLock: Boolean,
        val swipeDownStatusBar: Boolean,
        val swipeUpSearch: Boolean,
        val hasAccessibilityAccess: Boolean,
        val palette: WallpaperTheme.Palette,
    )

    interface Callbacks {
        fun onSetDefaultHome()
        fun onOpenMoveWidget()
        fun onOpenAddWidget()
        fun onToggleHideFavoriteLabels(hide: Boolean)
        fun onClock24HourChanged(use24Hour: Boolean)
        fun onToggleShowWeather(show: Boolean)
        fun onConfigureWeatherLocation()
        fun onToggleFahrenheit(fahrenheit: Boolean)
        fun onToggleShowMediaPlayer(show: Boolean)
        fun onGrantMediaAccess()
        fun onToggleDoubleTapLock(enabled: Boolean)
        fun onToggleSwipeDownStatusBar(enabled: Boolean)
        fun onToggleSwipeUpSearch(enabled: Boolean)
        fun onOpenAccessibilitySettings()
        fun onToggleFavorite(app: AppRepository.InstalledApp)
        fun onRenameFavorite(app: AppRepository.InstalledApp)
        fun onToggleHidden(app: AppRepository.InstalledApp)
        fun onResetDefaults()
        fun onDismissed()
    }

    private val sheet: LinearLayout
    private val scrollView: ScrollView
    private val body: LinearLayout
    private var bottomInset = 0

    val isOpen: Boolean
        get() = visibility == View.VISIBLE

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Tokens.scrim(150))
        setOnClickListener { dismiss() }

        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(16)
            val maxH = (resources.displayMetrics.heightPixels * 0.78f).toInt()
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ).apply {
                height = maxH
            }
        }

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        scrollView.addView(body)
        sheet.addView(scrollView)
        addView(sheet)
    }

    fun updateInsets(bottom: Int) {
        bottomInset = bottom
        sheet.setPadding(0, context.dp(10), 0, bottomInset + context.dp(16))
    }

    fun open(state: SettingsState) {
        refresh(state)
        if (isOpen) return
        animate().cancel()
        sheet.animate().cancel()
        alpha = 0f
        sheet.translationY = context.dpFloat(64)
        visibility = View.VISIBLE

        animate()
            .alpha(1f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        sheet.animate()
            .translationY(0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun refresh(state: SettingsState) {
        val isDarkSurface = state.palette.isDarkWallpaper
        val bgColor = if (isDarkSurface) Tokens.SURFACE_DARK else Tokens.SURFACE_LIGHT
        val primary = if (isDarkSurface) Tokens.TEXT_LIGHT else Tokens.TEXT_DARK
        val muted = if (isDarkSurface) Tokens.TEXT_LIGHT_MUTED else Tokens.TEXT_DARK_MUTED
        val dividerColor = if (isDarkSurface) Tokens.SURFACE_DIVIDER_DARK else Tokens.SURFACE_DIVIDER_LIGHT

        val r = context.dpFloat(28)
        sheet.background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }

        body.removeAllViews()

        // Drag handle pill
        val handle = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = context.dpFloat(4)
                setColor(dividerColor)
            }
            layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = context.dp(4)
                bottomMargin = context.dp(10)
            }
        }
        body.addView(handle)

        // Title bar
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(24), context.dp(4), context.dp(12), context.dp(10))
        }
        val title = TextView(context).apply {
            setText(R.string.settings_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = TextView(context).apply {
            text = "\u2715"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(muted)
            gravity = Gravity.CENTER
            background = sheetRipple(isDarkSurface)
            layoutParams = LinearLayout.LayoutParams(context.dp(44), context.dp(44))
            setOnClickListener { dismiss() }
        }
        titleRow.addView(title)
        titleRow.addView(closeBtn)
        body.addView(titleRow)

        // Core controls
        body.addView(
            buildSimpleRow(
                label = context.getString(R.string.settings_default_home),
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { callbacks.onSetDefaultHome() },
        )

        body.addView(
            buildSimpleRow(
                label = context.getString(R.string.settings_move_widget),
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { callbacks.onOpenMoveWidget() },
        )

        body.addView(
            buildSimpleRow(
                label = context.getString(R.string.action_add_widget),
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { callbacks.onOpenAddWidget() },
        )

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_hide_fav_labels),
                checked = state.hideFavoriteLabels,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onToggleHideFavoriteLabels(isChecked) },
        )

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_24h_clock),
                checked = state.use24Hour,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onClock24HourChanged(isChecked) },
        )

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_show_weather),
                checked = state.showWeather,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onToggleShowWeather(isChecked) },
        )

        if (state.showWeather) {
            body.addView(
                buildValueRow(
                    label = context.getString(R.string.settings_weather_location),
                    value = state.weatherLocationLabel,
                    primary = primary,
                    muted = muted,
                    isDarkSurface = isDarkSurface,
                    indented = true,
                ) { callbacks.onConfigureWeatherLocation() },
            )
            body.addView(
                buildSwitchRow(
                    label = context.getString(R.string.settings_weather_fahrenheit),
                    checked = state.useFahrenheit,
                    primary = primary,
                    isDarkSurface = isDarkSurface,
                    indented = true,
                ) { isChecked -> callbacks.onToggleFahrenheit(isChecked) },
            )
        }

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_show_media_player),
                checked = state.showMediaPlayer,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onToggleShowMediaPlayer(isChecked) },
        )

        if (state.showMediaPlayer && !state.hasMediaAccess) {
            body.addView(
                buildSimpleRow(
                    label = context.getString(R.string.settings_media_grant_access),
                    primary = Tokens.ACCENT_BLUE,
                    isDarkSurface = isDarkSurface,
                    indented = true,
                ) { callbacks.onGrantMediaAccess() },
            )
        }

        body.addView(divider(dividerColor))

        // Home screen gestures section
        body.addView(sectionTitle(context.getString(R.string.settings_gestures_section), muted))

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_double_tap_lock),
                checked = state.doubleTapToLock,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onToggleDoubleTapLock(isChecked) },
        )

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_swipe_down_status_bar),
                checked = state.swipeDownStatusBar,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onToggleSwipeDownStatusBar(isChecked) },
        )

        body.addView(
            buildSwitchRow(
                label = context.getString(R.string.settings_swipe_up_search),
                checked = state.swipeUpSearch,
                primary = primary,
                isDarkSurface = isDarkSurface,
            ) { isChecked -> callbacks.onToggleSwipeUpSearch(isChecked) },
        )

        if ((state.doubleTapToLock || state.swipeDownStatusBar) && !state.hasAccessibilityAccess) {
            body.addView(
                buildSimpleRow(
                    label = context.getString(R.string.settings_enable_accessibility),
                    primary = Tokens.ACCENT_BLUE,
                    isDarkSurface = isDarkSurface,
                    indented = true,
                ) { callbacks.onOpenAccessibilitySettings() },
            )
        }

        body.addView(divider(dividerColor))

        body.addView(
            buildSimpleRow(
                label = context.getString(R.string.settings_reset),
                primary = Tokens.ACCENT_BLUE,
                isDarkSurface = isDarkSurface,
            ) { callbacks.onResetDefaults() },
        )

        body.addView(divider(dividerColor))

        // Hidden apps section
        body.addView(sectionTitle(context.getString(R.string.settings_hidden_apps), muted))
        val hiddenApps = state.apps.filter { it.key in state.hiddenKeys }
        if (hiddenApps.isEmpty()) {
            val none = TextView(context).apply {
                setText(R.string.settings_no_hidden)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(muted)
                setPadding(context.dp(24), context.dp(6), context.dp(24), context.dp(12))
            }
            body.addView(none)
        } else {
            for (app in hiddenApps) {
                body.addView(
                    buildAppToggleRow(
                        app = app,
                        displayLabel = app.label,
                        badge = context.getString(R.string.action_unhide_app),
                        badgeColor = Tokens.ACCENT_BLUE,
                        primary = primary,
                        isDarkSurface = isDarkSurface,
                        onLongClick = null,
                    ) { callbacks.onToggleHidden(app) },
                )
            }
        }

        body.addView(divider(dividerColor))

        // Favorites curation section (long-press starred favorite to rename)
        body.addView(sectionTitle(context.getString(R.string.settings_manage_favorites), muted))
        val visibleApps = state.apps.filter { it.key !in state.hiddenKeys }
        for (app in visibleApps) {
            val isFav = app.key in state.favoriteKeys
            val display = if (isFav) state.customLabels[app.key] ?: app.label else app.label
            body.addView(
                buildAppToggleRow(
                    app = app,
                    displayLabel = display,
                    badge = if (isFav) "\u2605" else "\u2606",
                    badgeColor = if (isFav) Tokens.ACCENT_BLUE else muted,
                    primary = primary,
                    isDarkSurface = isDarkSurface,
                    onLongClick = if (isFav) {
                        { callbacks.onRenameFavorite(app) }
                    } else {
                        null
                    },
                ) { callbacks.onToggleFavorite(app) },
            )
        }
    }

    fun dismiss() {
        if (!isOpen) return
        animate().cancel()
        sheet.animate().cancel()
        visibility = View.GONE
        callbacks.onDismissed()
    }

    private fun sectionTitle(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
        setTextColor(color)
        setPadding(context.dp(24), context.dp(10), context.dp(24), context.dp(6))
    }

    private fun divider(color: Int): View = View(context).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
            topMargin = context.dp(6)
            bottomMargin = context.dp(6)
        }
    }

    private fun buildSimpleRow(
        label: String,
        primary: Int,
        isDarkSurface: Boolean,
        indented: Boolean = false,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
        setTextColor(primary)
        gravity = Gravity.CENTER_VERTICAL
        background = sheetRipple(isDarkSurface)
        minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
        val startPad = context.dp(if (indented) 40 else 24)
        setPadding(startPad, context.dp(10), context.dp(24), context.dp(10))
        setOnClickListener { onClick() }
    }

    private fun buildValueRow(
        label: String,
        value: String,
        primary: Int,
        muted: Int,
        isDarkSurface: Boolean,
        indented: Boolean = false,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = sheetRipple(isDarkSurface)
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            val startPad = context.dp(if (indented) 40 else 24)
            setPadding(startPad, context.dp(10), context.dp(24), context.dp(10))
        }
        val labelTv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valueTv = TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = context.dp(12)
            }
        }
        row.addView(labelTv)
        row.addView(valueTv)
        row.setOnClickListener { onClick() }
        return row
    }

    private fun buildSwitchRow(
        label: String,
        checked: Boolean,
        primary: Int,
        isDarkSurface: Boolean,
        indented: Boolean = false,
        onChanged: (Boolean) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = sheetRipple(isDarkSurface)
            minimumHeight = context.dp(Tokens.POPUP_ITEM_MIN_HEIGHT_DP)
            val startPad = context.dp(if (indented) 40 else 24)
            setPadding(startPad, context.dp(8), context.dp(20), context.dp(8))
        }
        val tv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggle = Switch(context).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        }
        row.setOnClickListener { toggle.toggle() }
        row.addView(tv)
        row.addView(toggle)
        return row
    }

    private fun buildAppToggleRow(
        app: AppRepository.InstalledApp,
        displayLabel: String,
        badge: String,
        badgeColor: Int,
        primary: Int,
        isDarkSurface: Boolean,
        onLongClick: (() -> Unit)?,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = sheetRipple(isDarkSurface)
            minimumHeight = context.dp(52)
            setPadding(context.dp(24), context.dp(6), context.dp(24), context.dp(6))
        }
        val icon = ImageView(context).apply {
            setImageDrawable(iconLoader.iconFor(app))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34))
        }
        val label = TextView(context).apply {
            text = displayLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(primary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(16)
                marginEnd = context.dp(12)
            }
        }
        val action = TextView(context).apply {
            text = badge
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (badge.length == 1) 20f else 14f)
            typeface = Typeface.create(Tokens.FONT_MEDIUM, Typeface.NORMAL)
            setTextColor(badgeColor)
        }
        row.addView(icon)
        row.addView(label)
        row.addView(action)
        row.setOnClickListener { onClick() }
        if (onLongClick != null) {
            row.setOnLongClickListener {
                onLongClick()
                true
            }
        }
        return row
    }

    private fun sheetRipple(isDarkSurface: Boolean): RippleDrawable {
        val color = if (isDarkSurface) 0x26FFFFFF else 0x1A000000
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dpFloat(12)
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(color), null, mask)
    }
}
