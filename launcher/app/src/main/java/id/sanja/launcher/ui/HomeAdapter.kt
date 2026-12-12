/*
 * Header Doc:
 * - Purpose: RecyclerView adapter rendering Niagara Home (long-pressable TopPadding with landscape height cap + Clock/locale-aware Date/Weather/Calendar Agenda using clock typeface + Media + Custom AppWidgets + mirrored Left/Right Favorites with dynamic app icon sizing, inline notification dots/previews, pop-up folder chevron indicator, and swipe-right pop-up gesture) and All Apps with custom app labels across both surfaces.
 * - Used by: HomeActivity, MoveWidgetOverlayView (live padding/gap updates), WidgetResizeBarView (live height updates).
 * - Dependencies: IconLoader, NotificationSummary, CalendarEvent, CalendarRepository, NiagaraIcons, WallpaperTheme, LauncherFonts, Tokens, ListRow, HomeLayoutConfig, CustomWidgetItem, WidgetHostManager, ClockView, WeatherIconDrawable, WeatherRepository, MediaPlayerRowView, MediaState.
 * - Public entries: HomeAdapter (submit, refreshClock, refreshMedia, refreshFavorites, updateLiveTopPaddingPx, updateLiveWidgetGapPx, updateLiveWidgetHeightPx, clockContentHeightPx, onViewRecycled).
 * - Side effects: Binds layout spacing/alignment/icons/custom labels/notification badges & previews/weather/calendar agenda/media/AppWidgets with cached locale-aware date formatters, landscape top-spacer capping, single-line ellipsized clock metadata, app-font empty hint, wide-screen label clamping, swipe-right pop-up gesture on Home favorites, shared press listener/interpolator, reused RippleDrawables, TalkBack content descriptions, and clean CustomWidgetHolder detachment on recycle.
 */
package id.sanja.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import id.sanja.launcher.R
import id.sanja.launcher.calendar.CalendarEvent
import id.sanja.launcher.calendar.CalendarRepository
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.NotificationSummary
import id.sanja.launcher.media.MediaState
import id.sanja.launcher.model.CustomWidgetItem
import id.sanja.launcher.model.HomeAlign
import id.sanja.launcher.model.HomeLayoutConfig
import id.sanja.launcher.model.ListRow
import id.sanja.launcher.weather.WeatherRepository
import id.sanja.launcher.weather.WeatherSnapshot
import id.sanja.launcher.widget.LauncherWidgetHostView
import id.sanja.launcher.widget.WidgetHostManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density

class HomeAdapter(
    private val iconLoader: IconLoader,
    private val widgetHostManager: WidgetHostManager,
    private val theme: () -> WallpaperTheme.Palette,
    private val layoutConfig: () -> HomeLayoutConfig,
    private val clockTypeface: () -> Typeface,
    private val appTypeface: () -> Typeface,
    private val use24Hour: () -> Boolean?,
    private val hideFavoriteLabels: () -> Boolean,
    private val favoriteLabel: (AppRepository.InstalledApp) -> String,
    private val showWeather: () -> Boolean,
    private val weatherSnapshot: () -> WeatherSnapshot?,
    private val weatherLoading: () -> Boolean,
    private val useFahrenheit: () -> Boolean,
    private val mediaState: () -> MediaState?,
    private val onClockClick: () -> Unit,
    private val onDateClick: () -> Unit,
    private val onClockLongClick: () -> Unit,
    private val onWeatherClick: () -> Unit,
    private val onMediaOpen: () -> Unit,
    private val onMediaPrev: () -> Unit,
    private val onMediaPlayPause: () -> Unit,
    private val onMediaNext: () -> Unit,
    private val onMediaLongClick: () -> Unit,
    private val onCustomWidgetLongClick: (CustomWidgetItem) -> Unit,
    private val onAppClick: (AppRepository.InstalledApp, View) -> Unit,
    private val onAppLongClick: (AppRepository.InstalledApp, View) -> Unit,
    private val notificationSummary: (String) -> NotificationSummary? = { null },
    private val calendarEvent: () -> CalendarEvent? = { null },
    private val folderAppCount: (String) -> Int = { 0 },
    private val onAppSwipeRight: (AppRepository.InstalledApp, View) -> Unit = { _, _ -> },
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<ListRow> = emptyList()
    private var isHomeMode: Boolean = true

    private val pressInterpolator = DecelerateInterpolator()
    private val darkWallpaperRippleCsl = ColorStateList.valueOf(0x33FFFFFF)
    private val lightWallpaperRippleCsl = ColorStateList.valueOf(0x22000000)

    private var cachedLocale: Locale? = null
    private var cachedTimeFormat24: SimpleDateFormat? = null
    private var cachedTimeFormat12: SimpleDateFormat? = null
    private var cachedDateFormat: SimpleDateFormat? = null
    private val reusableDate = Date()

    @SuppressLint("ClickableViewAccessibility")
    private val pressTouchListener = View.OnTouchListener { v, event ->
        val target = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> Tokens.PRESS_SCALE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
            else -> return@OnTouchListener false
        }
        v.animate()
            .scaleX(target).scaleY(target)
            .setDuration(Tokens.PRESS_DURATION_MS.toLong())
            .setInterpolator(pressInterpolator)
            .start()
        false
    }

    private fun ensureDateFormats() {
        val locale = Locale.getDefault()
        if (locale != cachedLocale || cachedTimeFormat24 == null || cachedTimeFormat12 == null || cachedDateFormat == null) {
            cachedLocale = locale
            cachedTimeFormat24 = SimpleDateFormat("HH:mm", locale)
            cachedTimeFormat12 = SimpleDateFormat("h:mm", locale)
            val datePattern = DateFormat.getBestDateTimePattern(locale, "EEEMMMd")
                .ifBlank { "EEE, MMM d" }
            cachedDateFormat = SimpleDateFormat(datePattern, locale)
        }
    }

    fun submit(newRows: List<ListRow>, homeMode: Boolean) {
        rows = newRows
        isHomeMode = homeMode
        notifyDataSetChanged()
    }

    fun refreshClock() {
        val idx = rows.indexOfFirst { it is ListRow.ClockHeader }
        if (idx >= 0) notifyItemChanged(idx)
    }

    fun refreshMedia() {
        val idx = rows.indexOfFirst { it is ListRow.MediaPlayer }
        if (idx >= 0) notifyItemChanged(idx)
    }

    fun refreshFavorites() {
        if (!isHomeMode) return
        for (i in rows.indices) {
            if (rows[i] is ListRow.AppRow) {
                notifyItemChanged(i)
            }
        }
    }

    fun updateLiveTopPaddingPx(recyclerView: RecyclerView, heightPx: Int) {
        val holder = recyclerView.findViewHolderForAdapterPosition(0) as? TopPaddingHolder ?: return
        if (holder.space.layoutParams.height != heightPx) {
            holder.space.layoutParams.height = heightPx
            holder.space.requestLayout()
        }
    }

    fun updateLiveWidgetGapPx(recyclerView: RecyclerView, gapPx: Int) {
        val idx = rows.indexOfFirst { it is ListRow.ClockHeader }
        if (idx < 0) return
        val holder = recyclerView.findViewHolderForAdapterPosition(idx) as? ClockHolder ?: return
        if (holder.block.paddingBottom != gapPx) {
            holder.block.setPadding(0, 0, 0, gapPx)
        }
    }

    fun updateLiveWidgetHeightPx(recyclerView: RecyclerView, appWidgetId: Int, heightDp: Int) {
        val idx = rows.indexOfFirst { it is ListRow.CustomWidget && it.item.appWidgetId == appWidgetId }
        if (idx < 0) return
        val updatedItem = (rows[idx] as ListRow.CustomWidget).item.copy(heightDp = heightDp)
        val mutable = rows.toMutableList()
        mutable[idx] = ListRow.CustomWidget(updatedItem)
        rows = mutable
        val holder = recyclerView.findViewHolderForAdapterPosition(idx) as? CustomWidgetHolder ?: return
        val heightPx = recyclerView.context.dp(heightDp)
        if (holder.container.layoutParams.height != heightPx) {
            holder.container.layoutParams.height = heightPx
            holder.container.requestLayout()
        }
        val hostView = holder.container.getChildAt(0) as? LauncherWidgetHostView ?: return
        hostView.onWidgetLongPress = { onCustomWidgetLongClick(updatedItem) }
        val widthPx = holder.container.width
        if (widthPx > 0) {
            widgetHostManager.updateViewSize(hostView, widthPx, heightPx)
        }
    }

    fun clockContentHeightPx(recyclerView: RecyclerView): Int {
        val idx = rows.indexOfFirst { it is ListRow.ClockHeader }
        val holder = if (idx >= 0) recyclerView.findViewHolderForAdapterPosition(idx) as? ClockHolder else null
        return holder?.let { (it.block.height - it.block.paddingBottom).coerceAtLeast(recyclerView.context.dp(60)) }
            ?: recyclerView.context.dp(76)
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is ListRow.TopPadding -> TYPE_TOP_PADDING
        is ListRow.ClockHeader -> TYPE_CLOCK
        is ListRow.MediaPlayer -> TYPE_MEDIA
        is ListRow.CustomWidget -> TYPE_CUSTOM_WIDGET
        is ListRow.SectionHeader -> TYPE_SECTION
        is ListRow.AppRow -> TYPE_APP
        is ListRow.EmptyFavoritesHint -> TYPE_EMPTY_HINT
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        return when (viewType) {
            TYPE_TOP_PADDING -> TopPaddingHolder(buildTopPadding(ctx))
            TYPE_CLOCK -> ClockHolder(buildClock(ctx))
            TYPE_MEDIA -> MediaHolder(MediaPlayerRowView(ctx))
            TYPE_CUSTOM_WIDGET -> buildCustomWidgetHolder(ctx)
            TYPE_SECTION -> buildSection(ctx)
            TYPE_EMPTY_HINT -> buildEmptyHint(ctx)
            else -> buildRow(ctx).let { AppHolder(it.tag as RowRefs, it) }
        }
    }

    // ------------------------------------------------------------- top padding

    private fun buildTopPadding(ctx: Context): View = View(ctx).apply {
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ctx.dp(HomeLayoutConfig.DEFAULT_TOP_PADDING_DP),
        )
        // Keep isClickable=false so double-tap lock & swipes still treat this area as empty space.
        setOnLongClickListener {
            onClockLongClick()
            true
        }
    }

    // ------------------------------------------------------------------ clock

    private fun buildClock(ctx: Context): LinearLayout {
        val block = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.START
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(0, 0, 0, ctx.dp(HomeLayoutConfig.DEFAULT_WIDGET_BOTTOM_GAP_DP))
        }
        val time = ClockView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val dateWeatherRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.HEADER_INDENT - 4)
                topMargin = ctx.dp(Tokens.CLOCK_DATE_GAP)
            }
        }
        val dateRipple = roundedWallpaperRipple(ctx, isDarkWallpaper = true)
        val date = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.DATE_TEXT_SP)
            typeface = LauncherFonts.ui(ctx)
            includeFontPadding = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = true
            background = dateRipple
            setPadding(ctx.dp(4), ctx.dp(2), ctx.dp(4), ctx.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        date.setOnTouchListener(pressTouchListener)
        val weatherDrawable = WeatherIconDrawable()
        val weatherRipple = roundedWallpaperRipple(ctx, isDarkWallpaper = true)
        val weatherChip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = weatherRipple
            setPadding(ctx.dp(6), ctx.dp(2), ctx.dp(6), ctx.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.WEATHER_GAP_DP - 4)
            }
        }
        val weatherIcon = ImageView(ctx).apply {
            setImageDrawable(weatherDrawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val size = ctx.dp(Tokens.WEATHER_ICON_SIZE_DP)
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
        val weatherText = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.DATE_TEXT_SP)
            typeface = LauncherFonts.ui(ctx)
            includeFontPadding = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.WEATHER_ICON_TEXT_GAP_DP)
            }
        }
        weatherChip.addView(weatherIcon)
        weatherChip.addView(weatherText)
        weatherChip.setOnTouchListener(pressTouchListener)

        dateWeatherRow.addView(date)
        dateWeatherRow.addView(weatherChip)

        val agendaRipple = roundedWallpaperRipple(ctx, isDarkWallpaper = true)
        val agendaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            background = agendaRipple
            setPadding(ctx.dp(4), ctx.dp(2), ctx.dp(4), ctx.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.HEADER_INDENT - 4)
                topMargin = ctx.dp(Tokens.AGENDA_PAD_TOP)
            }
        }
        val agendaIcon = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val size = ctx.dp(14)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = ctx.dp(6)
            }
        }
        val agendaText = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = LauncherFonts.ui(ctx)
            includeFontPadding = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        agendaRow.addView(agendaIcon)
        agendaRow.addView(agendaText)
        agendaRow.setOnTouchListener(pressTouchListener)

        block.addView(time)
        block.addView(dateWeatherRow)
        block.addView(agendaRow)
        block.tag = ClockRefs(
            date = date,
            time = time,
            dateWeatherRow = dateWeatherRow,
            weatherChip = weatherChip,
            weatherDrawable = weatherDrawable,
            weatherText = weatherText,
            agendaRow = agendaRow,
            agendaIcon = agendaIcon,
            agendaText = agendaText,
            dateRipple = dateRipple,
            weatherRipple = weatherRipple,
            agendaRipple = agendaRipple,
        )
        return block
    }

    private fun bindClock(block: LinearLayout) {
        val refs = block.tag as? ClockRefs ?: return
        val ctx = block.context
        val cfg = layoutConfig()
        val alignGravity = cfg.clockAlign.horizontalGravity()
        block.gravity = Gravity.BOTTOM or alignGravity
        val bottomGapPx = ctx.dp(cfg.widgetBottomGapDp)
        if (block.paddingBottom != bottomGapPx) {
            block.setPadding(0, 0, 0, bottomGapPx)
        }
        (refs.time.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.gravity != alignGravity) {
                lp.gravity = alignGravity
                refs.time.layoutParams = lp
            }
        }
        (refs.dateWeatherRow.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val targetStart = if (cfg.clockAlign == HomeAlign.START) ctx.dp(Tokens.HEADER_INDENT) else 0
            val targetEnd = if (cfg.clockAlign == HomeAlign.END) ctx.dp(Tokens.HEADER_INDENT) else 0
            if (lp.gravity != alignGravity || lp.marginStart != targetStart || lp.marginEnd != targetEnd) {
                lp.gravity = alignGravity
                lp.marginStart = targetStart
                lp.marginEnd = targetEnd
                refs.dateWeatherRow.layoutParams = lp
            }
        }
        (refs.agendaRow.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val targetStart = if (cfg.clockAlign == HomeAlign.START) ctx.dp(Tokens.HEADER_INDENT) else 0
            val targetEnd = if (cfg.clockAlign == HomeAlign.END) ctx.dp(Tokens.HEADER_INDENT) else 0
            if (lp.gravity != alignGravity || lp.marginStart != targetStart || lp.marginEnd != targetEnd) {
                lp.gravity = alignGravity
                lp.marginStart = targetStart
                lp.marginEnd = targetEnd
                refs.agendaRow.layoutParams = lp
            }
        }

        val p = theme()
        ensureDateFormats()
        reusableDate.time = System.currentTimeMillis()
        val is24 = use24Hour() ?: DateFormat.is24HourFormat(ctx)
        val timeFmt = if (is24) cachedTimeFormat24!! else cachedTimeFormat12!!
        val clockTf = clockTypeface()
        refs.time.setTextSizeDp(cfg.clockTextDp)
        refs.time.setClockTypeface(clockTf)
        refs.time.setClockStyle(cfg.clockStyle, cfg.clockAlign)
        refs.time.setTime(timeFmt.format(reusableDate))
        refs.time.applyPalette(p)
        refs.date.text = cachedDateFormat!!.format(reusableDate)
        refs.date.typeface = clockTf
        refs.date.setTextColor(p.muted)
        refs.date.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)

        if (refs.rippleDark != p.isDarkWallpaper) {
            refs.rippleDark = p.isDarkWallpaper
            val csl = if (p.isDarkWallpaper) darkWallpaperRippleCsl else lightWallpaperRippleCsl
            refs.dateRipple.setColor(csl)
            refs.weatherRipple.setColor(csl)
            refs.agendaRipple.setColor(csl)
        }

        if (showWeather()) {
            refs.weatherChip.visibility = View.VISIBLE
            val snap = weatherSnapshot()
            if (snap != null) {
                refs.weatherDrawable.update(
                    weatherCode = snap.weatherCode,
                    isDay = snap.isDay,
                    color = p.muted,
                    shadowColor = p.shadowColor,
                    shadowRadius = p.shadowRadius,
                    shadowDy = p.shadowDy,
                )
                refs.weatherText.text = WeatherRepository.formatTemp(snap.tempC, useFahrenheit())
            } else {
                refs.weatherDrawable.update(
                    weatherCode = 2,
                    isDay = true,
                    color = p.muted,
                    shadowColor = p.shadowColor,
                    shadowRadius = p.shadowRadius,
                    shadowDy = p.shadowDy,
                )
                refs.weatherText.setText(
                    if (weatherLoading()) R.string.weather_loading else R.string.weather_set_prompt,
                )
            }
            refs.weatherText.typeface = clockTf
            refs.weatherText.setTextColor(p.muted)
            refs.weatherText.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
            refs.weatherChip.setOnClickListener { onWeatherClick() }
            refs.weatherChip.setOnLongClickListener {
                onClockLongClick()
                true
            }
        } else {
            refs.weatherChip.visibility = View.GONE
        }

        val event = calendarEvent()
        if (event != null) {
            refs.agendaRow.visibility = View.VISIBLE
            refs.agendaText.text = CalendarRepository.formatEventSummary(
                event,
                reusableDate.time,
                is24,
                ctx.getString(R.string.agenda_all_day),
                ctx.getString(R.string.agenda_now),
            )
            refs.agendaText.typeface = clockTf
            refs.agendaText.setTextColor(p.muted)
            refs.agendaText.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
            if (refs.agendaIconColor != p.muted) {
                refs.agendaIconColor = p.muted
                refs.agendaIcon.setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CALENDAR, p.muted))
            }
            refs.agendaRow.setOnClickListener { onDateClick() }
            refs.agendaRow.setOnLongClickListener {
                onClockLongClick()
                true
            }
        } else {
            refs.agendaRow.visibility = View.GONE
        }

        refs.time.setOnClickListener { onClockClick() }
        refs.date.setOnClickListener { onDateClick() }
        refs.date.setOnLongClickListener {
            onClockLongClick()
            true
        }
        block.setOnLongClickListener {
            onClockLongClick()
            true
        }
        refs.time.setOnLongClickListener {
            onClockLongClick()
            true
        }
    }

    // --------------------------------------------------------- custom widgets

    private fun buildCustomWidgetHolder(ctx: Context): CustomWidgetHolder {
        val wrapper = FrameLayout(ctx).apply {
            setPadding(0, 0, 0, ctx.dp(Tokens.HOME_WIDGET_BOTTOM_GAP_DP))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val radiusPx = ctx.dpFloat(Tokens.HOME_WIDGET_CORNER_RADIUS_DP)
        val container = FrameLayout(ctx).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ctx.dp(CustomWidgetItem.DEFAULT_HEIGHT_DP),
            )
        }
        wrapper.addView(container)
        return CustomWidgetHolder(wrapper, container)
    }

    // --------------------------------------------------------------- section

    private fun buildSection(ctx: Context): SectionHolder {
        val label = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.SECTION_TEXT_SP)
            typeface = LauncherFonts.ui(ctx)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(
                ctx.dp(Tokens.SECTION_PAD_HORIZONTAL),
                ctx.dp(Tokens.SECTION_PAD_TOP),
                ctx.dp(Tokens.SECTION_PAD_HORIZONTAL),
                ctx.dp(Tokens.SECTION_PAD_BOTTOM),
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL,
            )
        }
        val root = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(label)
        }
        return SectionHolder(root, label)
    }

    // ------------------------------------------------------------ empty hint

    private fun buildEmptyHint(ctx: Context): EmptyHintHolder {
        val label = TextView(ctx).apply {
            setText(R.string.empty_favorites_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.DATE_TEXT_SP)
            typeface = LauncherFonts.ui(ctx)
            includeFontPadding = false
            setPadding(
                ctx.dp(Tokens.HEADER_INDENT),
                ctx.dp(16),
                ctx.dp(Tokens.HEADER_INDENT),
                ctx.dp(16),
            )
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        return EmptyHintHolder(label)
    }

    // ------------------------------------------------------------- app rows

    private fun buildRow(ctx: Context): FrameLayout {
        val wrapper = FrameLayout(ctx).apply {
            isClickable = false
            isFocusable = false
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ctx.dp(Tokens.ROW_HEIGHT),
            )
        }
        val contentRipple = roundedWallpaperRipple(ctx, isDarkWallpaper = true)
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = contentRipple
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.CENTER_VERTICAL,
            )
        }
        val iconContainer = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ctx.dp(Tokens.ICON_SIZE),
                ctx.dp(Tokens.ICON_SIZE),
            )
        }
        val icon = ImageView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val dotDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(UiTheme.DARK.accent)
        }
        val notifDot = View(ctx).apply {
            visibility = View.GONE
            background = dotDrawable
            val dotPx = ctx.dp(7)
            layoutParams = FrameLayout.LayoutParams(
                dotPx,
                dotPx,
                Gravity.TOP or Gravity.END,
            )
        }
        iconContainer.addView(icon)
        iconContainer.addView(notifDot)

        val maxLabelWidth = (ctx.resources.displayMetrics.widthPixels -
            ctx.dp(
                Tokens.LIST_INSET_START +
                    Tokens.LIST_INSET_END +
                    Tokens.ROW_ICON_INSET +
                    Tokens.ICON_SIZE +
                    Tokens.LABEL_GAP +
                    Tokens.ROW_LABEL_END_PAD,
            )).coerceAtLeast(ctx.dp(80))
        val textColumn = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ctx.dp(Tokens.LABEL_GAP)
            }
        }
        val label = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.LABEL_TEXT_SP)
            typeface = LauncherFonts.ui(ctx)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = true
            maxWidth = maxLabelWidth
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val preview = TextView(ctx).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = LauncherFonts.ui(ctx)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = true
            maxWidth = maxLabelWidth
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = ctx.dp(1)
            }
        }
        val folderChevron = ImageView(ctx).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true
            isFocusable = true
            contentDescription = ctx.getString(R.string.popup_folder_header)
            val pad = ctx.dp(5)
            setPadding(pad, pad, pad, pad)
            val hitSize = ctx.dp(24)
            layoutParams = LinearLayout.LayoutParams(hitSize, hitSize).apply {
                marginStart = ctx.dp(4)
            }
        }
        textColumn.addView(label)
        textColumn.addView(preview)
        content.addView(iconContainer)
        content.addView(textColumn)
        content.addView(folderChevron)
        wrapper.addView(content)
        val refs = RowRefs(
            iconContainer = iconContainer,
            icon = icon,
            notifDot = notifDot,
            dotDrawable = dotDrawable,
            textColumn = textColumn,
            label = label,
            preview = preview,
            folderChevron = folderChevron,
            content = content,
            contentRipple = contentRipple,
        )
        attachRowSwipeTouchListener(ctx, content, refs)
        wrapper.tag = refs
        return wrapper
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachRowSwipeTouchListener(ctx: Context, target: View, refs: RowRefs) {
        val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        val swipeTriggerPx = ctx.dpFloat(36)
        val maxShiftPx = ctx.dpFloat(28)
        var downX = 0f
        var downY = 0f
        var swiping = false
        var triggered = false

        target.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    swiping = false
                    triggered = false
                    v.animate()
                        .scaleX(Tokens.PRESS_SCALE).scaleY(Tokens.PRESS_SCALE)
                        .setDuration(Tokens.PRESS_DURATION_MS.toLong())
                        .setInterpolator(pressInterpolator)
                        .start()
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!refs.swipeEnabled) return@setOnTouchListener false
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!swiping && dx > touchSlop * 0.7f && abs(dx) > abs(dy) * 1.5f) {
                        swiping = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.cancelLongPress()
                        v.isPressed = false
                        v.animate().cancel()
                        v.scaleX = 1f
                        v.scaleY = 1f
                    }
                    if (swiping) {
                        if (!triggered) {
                            v.translationX = (dx * 0.45f).coerceIn(0f, maxShiftPx)
                            if (dx > swipeTriggerPx && abs(dx) > abs(dy) * 1.5f) {
                                triggered = true
                                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                v.parent?.requestDisallowInterceptTouchEvent(false)
                                v.animate()
                                    .translationX(0f)
                                    .setDuration(160L)
                                    .setInterpolator(pressInterpolator)
                                    .start()
                                refs.boundApp?.let { app -> onAppSwipeRight(app, v) }
                            }
                        }
                        return@setOnTouchListener true
                    }
                    false
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f).scaleY(1f)
                        .translationX(0f)
                        .setDuration(if (swiping) 160L else Tokens.PRESS_DURATION_MS.toLong())
                        .setInterpolator(pressInterpolator)
                        .start()
                    if (swiping) {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        v.isPressed = false
                        swiping = false
                        return@setOnTouchListener true
                    }
                    false
                }

                else -> false
            }
        }
    }

    // ----------------------------------------------------------------- bind

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val p = theme()
        when (holder) {
            is TopPaddingHolder -> {
                val ctx = holder.space.context
                val hasMedia = isHomeMode && rows.any { it is ListRow.MediaPlayer }
                val requestedPx = ctx.dp(layoutConfig().effectiveTopPaddingDp(hasMedia))
                val h = if (ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    minOf(requestedPx, ctx.dp(LANDSCAPE_MAX_TOP_PADDING_DP))
                } else {
                    requestedPx
                }
                if (holder.space.layoutParams.height != h) {
                    holder.space.layoutParams.height = h
                    holder.space.requestLayout()
                }
            }

            is ClockHolder -> bindClock(holder.block)

            is MediaHolder -> {
                val media = mediaState() ?: return
                holder.view.bind(
                    state = media,
                    palette = p,
                    onOpen = onMediaOpen,
                    onPrev = onMediaPrev,
                    onPlayPause = onMediaPlayPause,
                    onNext = onMediaNext,
                    onLongClick = onMediaLongClick,
                )
            }

            is CustomWidgetHolder -> {
                val row = rows[position] as? ListRow.CustomWidget ?: return
                val item = row.item
                val ctx = holder.container.context
                val targetHeightPx = ctx.dp(item.heightDp)
                if (holder.container.layoutParams.height != targetHeightPx) {
                    holder.container.layoutParams.height = targetHeightPx
                    holder.container.requestLayout()
                }
                holder.boundWidgetId = item.appWidgetId
                val hostView = widgetHostManager.getOrCreateView(item)
                if (hostView == null) {
                    holder.container.removeAllViews()
                    return
                }
                hostView.onWidgetLongPress = { onCustomWidgetLongClick(item) }
                if (hostView.parent !== holder.container) {
                    (hostView.parent as? ViewGroup)?.removeView(hostView)
                    holder.container.removeAllViews()
                    holder.container.addView(
                        hostView,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
                holder.container.post {
                    val widthPx = holder.container.width
                    if (widthPx > 0 && holder.boundWidgetId == item.appWidgetId) {
                        widgetHostManager.updateViewSize(hostView, widthPx, targetHeightPx)
                    }
                }
            }

            is SectionHolder -> {
                val section = rows[position] as? ListRow.SectionHeader ?: return
                holder.text.text = section.letter.toString()
                holder.text.typeface = appTypeface()
                holder.text.setTextColor(p.primary)
                holder.text.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
            }

            is EmptyHintHolder -> {
                val cfg = layoutConfig()
                holder.text.typeface = appTypeface()
                holder.text.gravity = if (isHomeMode) cfg.appsAlign.horizontalGravity() else Gravity.START
                holder.text.setTextColor(p.muted)
                holder.text.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
                holder.text.isClickable = false
                holder.text.setOnClickListener(null)
            }

            is AppHolder -> {
                val item = rows[position] as? ListRow.AppRow ?: return
                val app = item.app
                val refs = holder.refs
                val ctx = refs.content.context
                val cfg = layoutConfig()
                val isHomeFav = isHomeMode && item.isFavorite
                val hideLabel = isHomeFav && hideFavoriteLabels()
                val hasFolder = isHomeFav && folderAppCount(app.key) > 0
                val summary = if (isHomeFav) {
                    notificationSummary(app.component.packageName)
                } else {
                    null
                }
                val showDot = summary != null && summary.count > 0
                val previewText = summary?.previewText
                val showPreview = isHomeFav && !hideLabel && !previewText.isNullOrBlank()
                refs.boundApp = app
                refs.swipeEnabled = isHomeFav

                val iconPx = ctx.dp(cfg.iconSizeDp)
                (refs.iconContainer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    if (lp.width != iconPx || lp.height != iconPx) {
                        lp.width = iconPx
                        lp.height = iconPx
                        refs.iconContainer.layoutParams = lp
                    }
                }
                if (showDot) {
                    refs.notifDot.visibility = View.VISIBLE
                    refs.dotDrawable.setColor(p.ui.accent)
                    refs.dotDrawable.setStroke(
                        maxOf(1, ctx.dp(1)),
                        if (p.isDarkWallpaper) 0x66000000 else 0x55FFFFFF,
                    )
                } else {
                    refs.notifDot.visibility = View.GONE
                }

                val baseRowH = ctx.dp(if (isHomeMode) cfg.rowHeightDp else Tokens.ROW_HEIGHT)
                val fontScale = ctx.resources.configuration.fontScale.coerceAtLeast(1f)
                val minPreviewRowH = if (showPreview) ctx.dp((58f * fontScale).coerceAtLeast(60f)) else 0
                val targetRowH = maxOf(baseRowH, iconPx + ctx.dp(8), minPreviewRowH)
                if (holder.itemView.layoutParams.height != targetRowH) {
                    holder.itemView.layoutParams.height = targetRowH
                    holder.itemView.requestLayout()
                }
                val sideInsetsDp = if (isHomeMode) {
                    val rightDp = maxOf(
                        cfg.horizontalMarginDp,
                        if (cfg.appsAlign == HomeAlign.END) 48 else cfg.horizontalMarginDp,
                    )
                    cfg.horizontalMarginDp + rightDp
                } else {
                    Tokens.LIST_INSET_START + Tokens.LIST_INSET_END
                }
                val screenWidthPx = ctx.resources.displayMetrics.widthPixels
                val contentColumnPx = if (screenWidthPx > ctx.dp(600)) {
                    minOf(screenWidthPx - ctx.dp(sideInsetsDp), ctx.dp(560))
                } else {
                    screenWidthPx - ctx.dp(sideInsetsDp)
                }
                val dynamicMaxLabelW = (contentColumnPx -
                    ctx.dp(
                        Tokens.ROW_ICON_INSET +
                            cfg.iconSizeDp +
                            Tokens.LABEL_GAP +
                            Tokens.ROW_LABEL_END_PAD +
                            if (hasFolder) 28 else 0,
                    )).coerceAtLeast(ctx.dp(72))
                if (refs.label.maxWidth != dynamicMaxLabelW) {
                    refs.label.maxWidth = dynamicMaxLabelW
                }
                if (refs.preview.maxWidth != dynamicMaxLabelW) {
                    refs.preview.maxWidth = dynamicMaxLabelW
                }
                val targetGravity = (if (isHomeMode) cfg.appsAlign.horizontalGravity() else Gravity.START) or
                    Gravity.CENTER_VERTICAL
                (refs.content.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    if (lp.gravity != targetGravity) {
                        lp.gravity = targetGravity
                        refs.content.layoutParams = lp
                    }
                }
                val rightAligned = isHomeMode && cfg.appsAlign == HomeAlign.END
                val firstChild = refs.content.getChildAt(0)
                if (rightAligned && firstChild === refs.iconContainer) {
                    refs.content.removeAllViews()
                    refs.content.addView(refs.folderChevron)
                    refs.content.addView(refs.textColumn)
                    refs.content.addView(refs.iconContainer)
                } else if (!rightAligned && firstChild !== refs.iconContainer) {
                    refs.content.removeAllViews()
                    refs.content.addView(refs.iconContainer)
                    refs.content.addView(refs.textColumn)
                    refs.content.addView(refs.folderChevron)
                }
                (refs.folderChevron.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    val startGap = if (rightAligned) 0 else ctx.dp(4)
                    val endGap = if (rightAligned) ctx.dp(4) else 0
                    if (lp.marginStart != startGap || lp.marginEnd != endGap) {
                        lp.marginStart = startGap
                        lp.marginEnd = endGap
                        refs.folderChevron.layoutParams = lp
                    }
                }
                if (hasFolder) {
                    refs.folderChevron.visibility = View.VISIBLE
                    if (refs.folderChevronColor != p.muted) {
                        refs.folderChevronColor = p.muted
                        refs.folderChevron.setImageDrawable(
                            NiagaraIcons.create(NiagaraIcons.Kind.CHEVRON_RIGHT, p.muted),
                        )
                    }
                    refs.folderChevron.setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onAppSwipeRight(app, refs.content)
                    }
                } else {
                    refs.folderChevron.visibility = View.GONE
                    refs.folderChevron.setOnClickListener(null)
                }
                (refs.textColumn.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    val startGap = if (rightAligned) 0 else ctx.dp(Tokens.LABEL_GAP)
                    val endGap = if (rightAligned) ctx.dp(Tokens.LABEL_GAP) else 0
                    if (lp.marginStart != startGap || lp.marginEnd != endGap) {
                        lp.marginStart = startGap
                        lp.marginEnd = endGap
                        refs.textColumn.layoutParams = lp
                    }
                }
                val textGravity = if (rightAligned) Gravity.END else Gravity.START
                refs.textColumn.gravity = textGravity
                refs.label.gravity = textGravity
                refs.preview.gravity = textGravity

                val displayLabel = favoriteLabel(app)

                if (hideLabel) {
                    refs.textColumn.visibility = View.GONE
                    refs.preview.visibility = View.GONE
                    refs.content.contentDescription = displayLabel
                    refs.content.setPadding(
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                    )
                } else if (rightAligned) {
                    refs.textColumn.visibility = View.VISIBLE
                    refs.content.contentDescription = null
                    refs.content.setPadding(
                        ctx.dp(Tokens.ROW_LABEL_END_PAD), 0,
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                    )
                } else {
                    refs.textColumn.visibility = View.VISIBLE
                    refs.content.contentDescription = null
                    refs.content.setPadding(
                        ctx.dp(Tokens.ROW_ICON_INSET), 0,
                        ctx.dp(Tokens.ROW_LABEL_END_PAD), 0,
                    )
                }

                refs.label.text = displayLabel
                refs.label.typeface = appTypeface()
                refs.label.setTextColor(p.primary)
                refs.label.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)

                if (showPreview) {
                    refs.preview.visibility = View.VISIBLE
                    refs.preview.text = previewText
                    refs.preview.setTextColor(p.muted)
                    refs.preview.setShadowLayer(p.shadowRadius, 0f, p.shadowDy, p.shadowColor)
                } else {
                    refs.preview.visibility = View.GONE
                }

                refs.icon.setImageDrawable(iconLoader.iconFor(app))

                if (refs.rippleDark != p.isDarkWallpaper) {
                    refs.rippleDark = p.isDarkWallpaper
                    refs.contentRipple.setColor(
                        if (p.isDarkWallpaper) darkWallpaperRippleCsl else lightWallpaperRippleCsl,
                    )
                }
                refs.content.animate().cancel()
                refs.content.translationX = 0f
                refs.content.scaleX = 1f
                refs.content.scaleY = 1f
                refs.content.setOnClickListener { onAppClick(app, refs.icon) }
                refs.content.setOnLongClickListener {
                    onAppLongClick(app, refs.content)
                    true
                }
            }
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        when (holder) {
            is CustomWidgetHolder -> {
                holder.boundWidgetId = -1
                val hostView = holder.container.getChildAt(0) as? LauncherWidgetHostView
                hostView?.onWidgetLongPress = null
                holder.container.removeAllViews()
            }
            is AppHolder -> {
                holder.refs.content.animate().cancel()
                holder.refs.content.translationX = 0f
                holder.refs.boundApp = null
                holder.refs.swipeEnabled = false
            }
        }
        super.onViewRecycled(holder)
    }

    private fun roundedWallpaperRipple(ctx: Context, isDarkWallpaper: Boolean): RippleDrawable {
        val csl = if (isDarkWallpaper) darkWallpaperRippleCsl else lightWallpaperRippleCsl
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ctx.dpFloat(Tokens.RIPPLE_CORNER_RADIUS_DP)
            setColor(Color.BLACK)
        }
        return RippleDrawable(csl, null, mask)
    }

    private class RowRefs(
        val iconContainer: FrameLayout,
        val icon: ImageView,
        val notifDot: View,
        val dotDrawable: GradientDrawable,
        val textColumn: LinearLayout,
        val label: TextView,
        val preview: TextView,
        val folderChevron: ImageView,
        val content: LinearLayout,
        val contentRipple: RippleDrawable,
        var rippleDark: Boolean? = null,
        var folderChevronColor: Int? = null,
        var boundApp: AppRepository.InstalledApp? = null,
        var swipeEnabled: Boolean = false,
    )

    private class ClockRefs(
        val date: TextView,
        val time: ClockView,
        val dateWeatherRow: LinearLayout,
        val weatherChip: LinearLayout,
        val weatherDrawable: WeatherIconDrawable,
        val weatherText: TextView,
        val agendaRow: LinearLayout,
        val agendaIcon: ImageView,
        val agendaText: TextView,
        val dateRipple: RippleDrawable,
        val weatherRipple: RippleDrawable,
        val agendaRipple: RippleDrawable,
        var rippleDark: Boolean? = null,
        var agendaIconColor: Int? = null,
    )

    private class TopPaddingHolder(val space: View) : RecyclerView.ViewHolder(space)

    private class ClockHolder(val block: LinearLayout) : RecyclerView.ViewHolder(block)

    private class MediaHolder(val view: MediaPlayerRowView) : RecyclerView.ViewHolder(view)

    private class CustomWidgetHolder(
        val wrapper: FrameLayout,
        val container: FrameLayout,
        var boundWidgetId: Int = -1,
    ) : RecyclerView.ViewHolder(wrapper)

    private class SectionHolder(root: FrameLayout, val text: TextView) : RecyclerView.ViewHolder(root)

    private class EmptyHintHolder(val text: TextView) : RecyclerView.ViewHolder(text)

    private class AppHolder(val refs: RowRefs, root: FrameLayout) : RecyclerView.ViewHolder(root)

    private companion object {
        const val TYPE_TOP_PADDING = 0
        const val TYPE_CLOCK = 1
        const val TYPE_MEDIA = 2
        const val TYPE_SECTION = 3
        const val TYPE_APP = 4
        const val TYPE_EMPTY_HINT = 5
        const val TYPE_CUSTOM_WIDGET = 6
        const val LANDSCAPE_MAX_TOP_PADDING_DP = 40
    }
}
