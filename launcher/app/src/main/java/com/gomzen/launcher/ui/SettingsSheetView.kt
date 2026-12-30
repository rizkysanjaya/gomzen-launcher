/*
 * Header Doc:
 * - Purpose: System Light/Dark Niagara settings bottom sheet with grouped tonal cards, custom switches, vector icons, Search shortcut, BuildConfig flavor gating for restricted services (Media/Gestures), API-gated lock toggle, and drag-down dismissal.
 * - Used by: HomeActivity (opened from Search menu button, WidgetMenuView, or Clock/Media long-press).
 * - Dependencies: BuildConfig, AppRepository, IconLoader, HomeLayoutConfig, SpaceSide, WallpaperTheme, UiTheme, UiDimensions, LauncherFonts, NiagaraControls, NiagaraIcons, NiagaraMotion, Tokens, android.os.Build, strings.xml.
 * - Public entries: SettingsSheetView (SettingsState, Callbacks, isOpen, updateViewportSize, updateInsets, open, refresh, dismiss).
 * - Side effects: Animates sheet visibility (cancelling in-flight exit on reopen, resetting scroll position, and clearing body views on dismiss to release app rows); applies bottomInset + 28dp body clearance for landscape nav pill; gates Media Player rows and Gestures card behind BuildConfig.ENABLE_RESTRICTED_SERVICES and double-tap lock row to API 28+; exposes TalkBack labels; dispatches live/commit slider and preference/search/icon-style/backup/update-check/favorite/hidden/weather/calendar/media/gesture/widget/wallpaper/space callbacks.
 */
package com.gomzen.launcher.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.gomzen.launcher.BuildConfig
import com.gomzen.launcher.R
import com.gomzen.launcher.data.AppRepository
import com.gomzen.launcher.data.IconLoader
import com.gomzen.launcher.model.HomeLayoutConfig
import com.gomzen.launcher.model.SpaceSide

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
        val clockStyleSummary: String,
        val appFontLabel: String,
        val iconSizeDp: Int,
        val use24Hour: Boolean,
        val showWeather: Boolean,
        val weatherLocationLabel: String,
        val useFahrenheit: Boolean,
        val showMediaPlayer: Boolean,
        val hasMediaAccess: Boolean,
        val doubleTapToLock: Boolean,
        val swipeDownStatusBar: Boolean,
        val hasAccessibilityAccess: Boolean,
        val palette: WallpaperTheme.Palette,
        val showCalendarAgenda: Boolean = true,
        val hasCalendarAccess: Boolean = false,
        val iconStyleSummary: String = "System",
        val appVersionLabel: String = "",
    )

    interface Callbacks {
        fun onSetDefaultHome()
        fun onOpenSearch() {}
        fun onChangeWallpaper()
        fun onOpenMoveWidget()
        fun onOpenClockStyle()
        fun onOpenAppFont()
        fun onIconSizeChanged(sizeDp: Int, liveOnly: Boolean)
        fun onOpenIconStyle() = Unit
        fun onOpenAddWidget()
        fun onAddSpace(side: SpaceSide)
        fun onToggleHideFavoriteLabels(hide: Boolean)
        fun onClock24HourChanged(use24Hour: Boolean)
        fun onToggleShowWeather(show: Boolean)
        fun onConfigureWeatherLocation()
        fun onToggleFahrenheit(fahrenheit: Boolean)
        fun onToggleShowCalendarAgenda(show: Boolean) {}
        fun onGrantCalendarAccess() {}
        fun onToggleShowMediaPlayer(show: Boolean)
        fun onGrantMediaAccess()
        fun onToggleDoubleTapLock(enabled: Boolean)
        fun onToggleSwipeDownStatusBar(enabled: Boolean)
        fun onOpenAccessibilitySettings()
        fun onToggleFavorite(app: AppRepository.InstalledApp)
        fun onRenameFavorite(app: AppRepository.InstalledApp)
        fun onToggleHidden(app: AppRepository.InstalledApp)
        fun onExportBackup() = Unit
        fun onImportBackup() = Unit
        fun onCheckForUpdates() = Unit
        fun onResetDefaults()
        fun onDismissed()
    }

    private val sheet: LinearLayout
    private val dragArea: LinearLayout
    private val dragHandle: View
    private val titleRow: LinearLayout
    private val titleView: TextView
    private var closeBtn: FrameLayout
    private val scrollView: ScrollView
    private val body: LinearLayout
    private var bottomInset = 0
    private var isDismissing = false

    val isOpen: Boolean
        get() = visibility == View.VISIBLE && !isDismissing

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }

        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = context.dpFloat(16)
        }
        updateViewportSize()

        dragArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        dragHandle = NiagaraChrome.buildDragHandle(context, UiTheme.DARK)
        dragArea.addView(dragHandle)

        titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(24), context.dp(6), context.dp(18), context.dp(10))
        }
        titleView = TextView(context).apply {
            setText(R.string.settings_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = LauncherFonts.ui(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        closeBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, UiTheme.DARK, 34, 16) {
            dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
        }
        titleRow.addView(titleView)
        titleRow.addView(closeBtn)
        dragArea.addView(titleRow)
        sheet.addView(dragArea)

        NiagaraMotion.attachSheetDragDismiss(this, sheet, dragArea) { dismiss() }

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(4), context.dp(16), context.dp(28))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        scrollView.addView(body)
        sheet.addView(scrollView)
        addView(sheet)
    }

    fun updateViewportSize() {
        val dm = resources.displayMetrics
        val targetW = if (dm.widthPixels > context.dp(560)) {
            context.dp(540)
        } else {
            ViewGroup.LayoutParams.MATCH_PARENT
        }
        val targetH = (dm.heightPixels * 0.82f).toInt()
        val targetGravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        val lp = sheet.layoutParams as? LayoutParams
        if (lp == null) {
            sheet.layoutParams = LayoutParams(targetW, targetH, targetGravity)
        } else if (lp.width != targetW || lp.height != targetH || lp.gravity != targetGravity) {
            lp.width = targetW
            lp.height = targetH
            lp.gravity = targetGravity
            sheet.layoutParams = lp
        }
    }

    fun updateInsets(bottom: Int) {
        bottomInset = bottom
        body.setPadding(context.dp(16), context.dp(4), context.dp(16), bottomInset + context.dp(28))
    }

    fun open(state: SettingsState) {
        updateViewportSize()
        val wasDismissing = isDismissing
        val wasVisible = visibility == View.VISIBLE
        isDismissing = false
        refresh(state)
        if (wasVisible && !wasDismissing) return
        scrollView.scrollTo(0, 0)
        visibility = View.VISIBLE
        NiagaraMotion.animateSheetEnter(this, sheet)
    }

    fun refresh(state: SettingsState) {
        val ui = state.palette.ui
        setBackgroundColor(ui.scrim)
        sheet.background = NiagaraChrome.sheetDrawable(ui, context)
        (dragHandle.background as? GradientDrawable)?.setColor(
            Color.argb(110, Color.red(ui.onSurfaceMuted), Color.green(ui.onSurfaceMuted), Color.blue(ui.onSurfaceMuted)),
        )
        titleView.setTextColor(ui.onSurface)

        titleRow.removeView(closeBtn)
        closeBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.CLOSE, ui, 34, 16) {
            dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
        }
        titleRow.addView(closeBtn)

        body.removeAllViews()

        // Home & Layout section card
        val homeCard = NiagaraChrome.buildSectionCard(context, ui, null)
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.HOME, context.getString(R.string.settings_default_home), ui, accented = true) {
                callbacks.onSetDefaultHome()
            },
        )
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.SEARCH, context.getString(R.string.settings_search_apps), ui) {
                callbacks.onOpenSearch()
            },
        )
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.MOVE, context.getString(R.string.settings_move_widget), ui) {
                callbacks.onOpenMoveWidget()
            },
        )
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.WIDGET, context.getString(R.string.action_add_widget), ui) {
                callbacks.onOpenAddWidget()
            },
        )
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.WALLPAPER, context.getString(R.string.action_change_wallpaper), ui) {
                callbacks.onChangeWallpaper()
            },
        )
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.SPACE_LEFT, context.getString(R.string.action_add_space_left), ui) {
                callbacks.onAddSpace(SpaceSide.LEFT)
            },
        )
        homeCard.addView(
            NiagaraChrome.buildActionRow(context, NiagaraIcons.Kind.SPACE_RIGHT, context.getString(R.string.action_add_space_right), ui) {
                callbacks.onAddSpace(SpaceSide.RIGHT)
            },
        )
        body.addView(homeCard, sectionCardLp())

        // Features & Display section card
        val featuresCard = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.widget_menu_title))
        featuresCard.addView(
            buildValueRow(
                icon = NiagaraIcons.Kind.CLOCK,
                label = context.getString(R.string.settings_clock_style),
                value = state.clockStyleSummary,
                ui = ui,
            ) { callbacks.onOpenClockStyle() },
        )
        featuresCard.addView(
            buildValueRow(
                icon = NiagaraIcons.Kind.FONT,
                label = context.getString(R.string.settings_app_font),
                value = state.appFontLabel,
                ui = ui,
            ) { callbacks.onOpenAppFont() },
        )
        featuresCard.addView(
            buildIconSizeRow(
                currentSizeDp = state.iconSizeDp,
                ui = ui,
            ),
        )
        featuresCard.addView(
            buildValueRow(
                icon = NiagaraIcons.Kind.APPS,
                label = context.getString(R.string.settings_icon_style),
                value = state.iconStyleSummary,
                ui = ui,
            ) { callbacks.onOpenIconStyle() },
        )
        featuresCard.addView(
            buildSwitchRow(
                icon = NiagaraIcons.Kind.LABEL,
                label = context.getString(R.string.settings_hide_fav_labels),
                checked = state.hideFavoriteLabels,
                ui = ui,
            ) { callbacks.onToggleHideFavoriteLabels(it) },
        )
        featuresCard.addView(
            buildSwitchRow(
                icon = NiagaraIcons.Kind.CLOCK,
                label = context.getString(R.string.settings_24h_clock),
                checked = state.use24Hour,
                ui = ui,
            ) { callbacks.onClock24HourChanged(it) },
        )
        featuresCard.addView(
            buildSwitchRow(
                icon = NiagaraIcons.Kind.WEATHER,
                label = context.getString(R.string.settings_show_weather),
                checked = state.showWeather,
                ui = ui,
            ) { callbacks.onToggleShowWeather(it) },
        )
        if (state.showWeather) {
            featuresCard.addView(
                buildValueRow(
                    icon = NiagaraIcons.Kind.LOCATION,
                    label = context.getString(R.string.settings_weather_location),
                    value = state.weatherLocationLabel,
                    ui = ui,
                ) { callbacks.onConfigureWeatherLocation() },
            )
            featuresCard.addView(
                buildSwitchRow(
                    icon = NiagaraIcons.Kind.WEATHER,
                    label = context.getString(R.string.settings_weather_fahrenheit),
                    checked = state.useFahrenheit,
                    ui = ui,
                ) { callbacks.onToggleFahrenheit(it) },
            )
        }
        featuresCard.addView(
            buildSwitchRow(
                icon = NiagaraIcons.Kind.CALENDAR,
                label = context.getString(R.string.settings_show_calendar_agenda),
                checked = state.showCalendarAgenda,
                ui = ui,
            ) { callbacks.onToggleShowCalendarAgenda(it) },
        )
        if (state.showCalendarAgenda && !state.hasCalendarAccess) {
            featuresCard.addView(
                NiagaraChrome.buildActionRow(
                    context,
                    NiagaraIcons.Kind.CALENDAR,
                    context.getString(R.string.settings_calendar_grant_access),
                    ui,
                    accented = true,
                ) { callbacks.onGrantCalendarAccess() },
            )
        }
        if (BuildConfig.ENABLE_RESTRICTED_SERVICES) {
            featuresCard.addView(
                buildSwitchRow(
                    icon = NiagaraIcons.Kind.MEDIA,
                    label = context.getString(R.string.settings_show_media_player),
                    checked = state.showMediaPlayer,
                    ui = ui,
                ) { callbacks.onToggleShowMediaPlayer(it) },
            )
            if (state.showMediaPlayer && !state.hasMediaAccess) {
                featuresCard.addView(
                    NiagaraChrome.buildActionRow(
                        context,
                        NiagaraIcons.Kind.MEDIA,
                        context.getString(R.string.settings_media_grant_access),
                        ui,
                        accented = true,
                    ) { callbacks.onGrantMediaAccess() },
                )
            }
        }
        body.addView(featuresCard, sectionCardLp())

        // Gestures section card
        if (BuildConfig.ENABLE_RESTRICTED_SERVICES) {
            val gesturesCard = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.settings_gestures_section))
            val supportsDoubleTapLock = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            if (supportsDoubleTapLock) {
                gesturesCard.addView(
                    buildSwitchRow(
                        icon = NiagaraIcons.Kind.LOCK,
                        label = context.getString(R.string.settings_double_tap_lock),
                        checked = state.doubleTapToLock,
                        ui = ui,
                    ) { callbacks.onToggleDoubleTapLock(it) },
                )
            }
            gesturesCard.addView(
                buildSwitchRow(
                    icon = NiagaraIcons.Kind.SWIPE_DOWN,
                    label = context.getString(R.string.settings_swipe_down_status_bar),
                    checked = state.swipeDownStatusBar,
                    ui = ui,
                ) { callbacks.onToggleSwipeDownStatusBar(it) },
            )
            if (((supportsDoubleTapLock && state.doubleTapToLock) || state.swipeDownStatusBar) && !state.hasAccessibilityAccess) {
                gesturesCard.addView(
                    NiagaraChrome.buildActionRow(
                        context,
                        NiagaraIcons.Kind.SETTINGS,
                        context.getString(R.string.settings_enable_accessibility),
                        ui,
                        accented = true,
                    ) { callbacks.onOpenAccessibilitySettings() },
                )
            }
            body.addView(gesturesCard, sectionCardLp())
        }

        // Hidden apps section card
        val hiddenCard = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.settings_hidden_apps))
        val hiddenApps = state.apps.filter { it.key in state.hiddenKeys }
        if (hiddenApps.isEmpty()) {
            hiddenCard.addView(TextView(context).apply {
                setText(R.string.settings_no_hidden)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurfaceMuted)
                setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(8))
            })
        } else {
            for (app in hiddenApps) {
                hiddenCard.addView(
                    buildAppToggleRow(
                        app = app,
                        displayLabel = app.label,
                        trailingText = context.getString(R.string.action_unhide_app),
                        trailingIcon = null,
                        active = true,
                        ui = ui,
                        onLongClick = null,
                    ) { callbacks.onToggleHidden(app) },
                )
            }
        }
        body.addView(hiddenCard, sectionCardLp())

        // Favorites curation section card
        val favCard = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.settings_manage_favorites))
        val visibleApps = state.apps.filter { it.key !in state.hiddenKeys }
        for (app in visibleApps) {
            val isFav = app.key in state.favoriteKeys
            val display = if (isFav) state.customLabels[app.key] ?: app.label else app.label
            favCard.addView(
                buildAppToggleRow(
                    app = app,
                    displayLabel = display,
                    trailingText = null,
                    trailingIcon = if (isFav) NiagaraIcons.Kind.STAR_FILLED else NiagaraIcons.Kind.STAR_OUTLINE,
                    active = isFav,
                    ui = ui,
                    onLongClick = if (isFav) {
                        { callbacks.onRenameFavorite(app) }
                    } else {
                        null
                    },
                ) { callbacks.onToggleFavorite(app) },
            )
        }
        body.addView(favCard, sectionCardLp())

        // Backup & restore section card
        val backupCard = NiagaraChrome.buildSectionCard(context, ui, context.getString(R.string.settings_backup_section))
        backupCard.addView(
            NiagaraChrome.buildActionRow(
                context,
                NiagaraIcons.Kind.EXPORT,
                context.getString(R.string.settings_export_backup),
                ui,
            ) { callbacks.onExportBackup() },
        )
        backupCard.addView(
            NiagaraChrome.buildActionRow(
                context,
                NiagaraIcons.Kind.IMPORT,
                context.getString(R.string.settings_import_backup),
                ui,
            ) { callbacks.onImportBackup() },
        )
        backupCard.addView(
            buildValueRow(
                icon = NiagaraIcons.Kind.REFRESH,
                label = context.getString(R.string.settings_check_updates),
                value = state.appVersionLabel,
                ui = ui,
            ) { callbacks.onCheckForUpdates() },
        )
        body.addView(backupCard, sectionCardLp())

        // Reset defaults card
        val resetCard = NiagaraChrome.buildSectionCard(context, ui, null)
        resetCard.addView(
            NiagaraChrome.buildActionRow(
                context,
                NiagaraIcons.Kind.RESET,
                context.getString(R.string.settings_reset),
                ui,
                danger = true,
            ) { callbacks.onResetDefaults() },
        )
        body.addView(resetCard, sectionCardLp())
    }

    fun dismiss() {
        if (visibility != View.VISIBLE || isDismissing) return
        isDismissing = true
        NiagaraMotion.animateSheetExit(this, sheet) {
            isDismissing = false
            visibility = View.GONE
            body.removeAllViews()
            callbacks.onDismissed()
        }
    }

    private fun sectionCardLp() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        bottomMargin = context.dp(12)
    }

    private fun buildValueRow(
        icon: NiagaraIcons.Kind,
        label: String,
        value: String,
        ui: UiTheme.Palette,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(
                fillColor = Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, context.dp(2)),
            )
            minimumHeight = context.dp(52)
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
        }
        row.addView(iconBadge(icon, ui))
        row.addView(
            TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        row.addView(
            TextView(context).apply {
                text = value
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.accent)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = context.dp(10)
                }
            },
        )
        row.setOnClickListener { onClick() }
        NiagaraMotion.attachPressScale(row, 0.98f)
        return row
    }

    private fun buildIconSizeRow(
        currentSizeDp: Int,
        ui: UiTheme.Palette,
    ): LinearLayout {
        val clamped = currentSizeDp.coerceIn(HomeLayoutConfig.MIN_ICON_SIZE_DP, HomeLayoutConfig.MAX_ICON_SIZE_DP)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconBadge(NiagaraIcons.Kind.APPS, ui))
        header.addView(
            TextView(context).apply {
                setText(R.string.settings_app_icon_size)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        val valueTv = TextView(context).apply {
            text = "${clamped}dp"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.accent)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(context.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = context.dp(6)
            }
        }
        lateinit var slider: NiagaraSliderView
        lateinit var resetBtn: FrameLayout
        resetBtn = NiagaraChrome.buildIconCircleButton(context, NiagaraIcons.Kind.RESET, ui, 34, 16) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val def = HomeLayoutConfig.DEFAULT_ICON_SIZE_DP
            slider.setValue(def)
            valueTv.text = "${def}dp"
            resetBtn.visibility = View.GONE
            callbacks.onIconSizeChanged(def, liveOnly = false)
        }.apply {
            contentDescription = context.getString(R.string.action_reset)
            visibility = if (clamped != HomeLayoutConfig.DEFAULT_ICON_SIZE_DP) View.VISIBLE else View.GONE
        }
        header.addView(resetBtn)
        header.addView(valueTv)
        container.addView(header)

        slider = NiagaraSliderView(context).apply {
            contentDescription = context.getString(R.string.settings_app_icon_size)
            applyTheme(ui)
            setRange(HomeLayoutConfig.MIN_ICON_SIZE_DP, HomeLayoutConfig.MAX_ICON_SIZE_DP, clamped)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = context.dp(42)
                topMargin = context.dp(2)
            }
            onValueChanged = { v ->
                valueTv.text = "${v}dp"
                resetBtn.visibility = if (v != HomeLayoutConfig.DEFAULT_ICON_SIZE_DP) View.VISIBLE else View.GONE
                callbacks.onIconSizeChanged(v, liveOnly = true)
            }
            onDragFinished = { v ->
                valueTv.text = "${v}dp"
                resetBtn.visibility = if (v != HomeLayoutConfig.DEFAULT_ICON_SIZE_DP) View.VISIBLE else View.GONE
                callbacks.onIconSizeChanged(v, liveOnly = false)
            }
        }
        container.addView(slider)
        return container
    }

    private fun buildSwitchRow(
        icon: NiagaraIcons.Kind,
        label: String,
        checked: Boolean,
        ui: UiTheme.Palette,
        onChanged: (Boolean) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(
                fillColor = Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, context.dp(2)),
            )
            minimumHeight = context.dp(52)
            setPadding(context.dp(14), context.dp(8), context.dp(12), context.dp(8))
        }
        row.addView(iconBadge(icon, ui))
        row.addView(
            TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(10)
                }
            },
        )
        val toggle = NiagaraSwitchView(context).apply {
            contentDescription = label
            applyTheme(ui)
            setChecked(checked, animate = false)
            onCheckedChange = onChanged
        }
        row.setOnClickListener {
            toggle.setChecked(!toggle.isChecked, animate = true)
            onChanged(toggle.isChecked)
        }
        row.addView(toggle)
        return row
    }

    private fun iconBadge(kind: NiagaraIcons.Kind, ui: UiTheme.Palette): FrameLayout = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            setColor(ui.surfaceChip)
            cornerRadius = context.dpFloat(11)
        }
        layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
            marginEnd = context.dp(12)
        }
        addView(
            ImageView(context).apply {
                setImageDrawable(NiagaraIcons.create(kind, ui.onSurface))
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER),
        )
    }

    private fun buildAppToggleRow(
        app: AppRepository.InstalledApp,
        displayLabel: String,
        trailingText: String?,
        trailingIcon: NiagaraIcons.Kind?,
        active: Boolean,
        ui: UiTheme.Palette,
        onLongClick: (() -> Unit)?,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = NiagaraChrome.ripplePill(
                fillColor = Color.TRANSPARENT,
                rippleColor = ui.ripple,
                radiusPx = context.dpFloat(16),
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, context.dp(2)),
            )
            minimumHeight = context.dp(52)
            setPadding(context.dp(12), context.dp(6), context.dp(14), context.dp(6))
        }
        row.addView(
            ImageView(context).apply {
                setImageDrawable(iconLoader.iconFor(app))
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(context.dp(32), context.dp(32))
            },
        )
        row.addView(
            TextView(context).apply {
                text = displayLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = LauncherFonts.ui(context)
                setTextColor(ui.onSurface)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = context.dp(14)
                    marginEnd = context.dp(10)
                }
            },
        )
        if (trailingIcon != null) {
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(
                        NiagaraIcons.create(
                            trailingIcon,
                            if (active) ui.accent else ui.onSurfaceMuted,
                        ),
                    )
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(context.dp(20), context.dp(20))
                },
            )
        } else if (trailingText != null) {
            row.addView(
                TextView(context).apply {
                    text = trailingText
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.accent)
                },
            )
        }
        row.setOnClickListener { onClick() }
        if (onLongClick != null) {
            row.setOnLongClickListener {
                onLongClick()
                true
            }
        }
        NiagaraMotion.attachPressScale(row, 0.985f)
        return row
    }
}
