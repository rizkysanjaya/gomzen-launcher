/*
 * Header Doc:
 * - Purpose: Verified design geometry, color, ripple, wave, and surface tokens from Niagara 1.16.40.
 * - Used by: HomeActivity, HomeAdapter, HomeGestureController, PullConfirmIndicatorView, MoveWidgetOverlayView, WidgetMenuView, WidgetPickerSheetView, WidgetResizeBarView, ClockView, AlphabetWaveView, SearchOverlayView, AppPopupView, SettingsSheetView, MediaPlayerRowView, WeatherIconDrawable, WeatherDialog.
 * - Dependencies: android.graphics.Color.
 * - Public entries: Tokens object (layout insets, header, weather, media, gestures, resize handles, row, recent, wave, popup, palette constants, scrim()).
 * - Side effects: None.
 */
package id.sanja.launcher.ui

/**
 * EXACT geometry taken from Niagara Launcher 1.16.40 running on a 1080x2400 /
 * 420dpi (density 2.625) device and decoded APK resources (`res/NR.xml`, `res/Br.xml`,
 * `res/4c.xml`, `res/mB1.xml`, `res/uU.xml`, `res/7i.xml`, `res/iD.xml`).
 */
object Tokens {

    // ---------- list column ----------
    const val LIST_INSET_START = 40
    const val LIST_INSET_END = 58

    // ---------- header (at-a-glance) ----------
    const val HEADER_HEIGHT = 260
    const val HEADER_HEIGHT_COMPACT = 200
    const val CLOCK_ROW_HEIGHT = 34
    const val HEADER_INDENT = 8
    /** default_clock_text_size; measured time box [105,593][389,718] = 125px tall */
    const val CLOCK_TEXT_DP = 48f
    /** res/Br.xml (home_tile_at_a_glance_basic) paddingHorizontal/paddingVertical = smallMargin */
    const val CLOCK_PAD_H = 6
    const val CLOCK_PAD_V = 6
    /** gap from date bottom (791) to header bottom (818) */
    const val CLOCK_BOTTOM_PAD = 10
    /** gap from time bottom (718) to date top (732) */
    const val CLOCK_DATE_GAP = 5
    const val DATE_TEXT_SP = 14f
    const val WEATHER_GAP_DP = 10
    const val WEATHER_ICON_SIZE_DP = 16
    const val WEATHER_ICON_TEXT_GAP_DP = 5
    /** at_a_glance_agenda_container paddingTop */
    const val AGENDA_PAD_TOP = 4

    // ---------- home media player (home_tile_media) ----------
    const val MEDIA_PADDING_DP = 6
    const val MEDIA_TOP_GAP_DP = 2
    const val MEDIA_BOTTOM_GAP_DP = 12
    const val MEDIA_ARTWORK_SIZE_DP = 76
    const val MEDIA_ARTWORK_RADIUS_DP = 14
    const val MEDIA_CONTENT_GAP_DP = 16
    const val MEDIA_BUTTON_SIZE_DP = 40
    const val MEDIA_BUTTON_ICON_DP = 22
    const val MEDIA_BUTTON_GAP_DP = 6

    // ---------- section header (res/4c.xml) ----------
    const val SECTION_TEXT_SP = 20f
    const val SECTION_PAD_HORIZONTAL = 8
    const val SECTION_PAD_TOP = 16
    const val SECTION_PAD_BOTTOM = 2

    // ---------- one-line app row (res/j3.xml) ----------
    const val ROW_HEIGHT = 56
    const val ROW_ICON_INSET = 6
    const val ROW_LABEL_END_PAD = 12
    const val ICON_SIZE = 44
    const val LABEL_GAP = 20
    const val LABEL_TEXT_SP = 16f

    // ---------- two-line recent row (res/mB1.xml) ----------
    const val RECENT_ROW_HEIGHT = 57
    const val RECENT_ICON_SIZE = 38
    const val RECENT_ICON_INSET = 6
    const val RECENT_ICON_TOP = 10
    const val RECENT_LABEL_OFFSET = 64
    const val RECENT_TITLE_SP = 16f
    const val RECENT_SUBTITLE_SP = 14f
    const val RECENT_SUBTITLE_GAP = 2

    // ---------- ripple & fading edge (res/iD.xml) ----------
    const val RIPPLE_CORNER_RADIUS_DP = 16
    const val FADING_EDGE_DP = 36

    // ---------- alphabet wave (alphabet_wave_*) ----------
    const val WAVE_WIDTH_DP = 156
    const val WAVE_TOUCH_STRIP_DP = 44
    const val WAVE_BULGE_OFFSET_DP = 64
    const val WAVE_RADIUS_DP = 136
    const val WAVE_HANDLE_DIAMETER_DP = 44
    const val WAVE_HANDLE_TEXT_SP = 24f
    const val WAVE_MAX_STEP_DP = 28
    const val WAVE_BOTTOM_CUSHION_DP = 64
    const val WAVE_FADE_IN_MS = 140L
    const val WAVE_FADE_OUT_MS = 320L
    const val WAVE_AUTO_HIDE_DELAY_MS = 900L
    const val RAIL_FONT_MIN = 11f
    const val RAIL_FONT_MAX = 14f

    // ---------- search overlay (res/NR.xml toolbar_box) ----------
    const val SEARCH_BAR_MARGIN_H = 24
    const val SEARCH_BAR_MARGIN_TOP = 12
    const val SEARCH_BAR_HEIGHT = 56
    const val SEARCH_BAR_TEXT_START = 24
    const val SEARCH_BAR_TEXT_END = 4
    const val SEARCH_BAR_TEXT_SP = 18f
    const val SEARCH_BAR_BUTTON_SIZE = 48
    const val SEARCH_BAR_ELEVATION = 6f
    const val SEARCH_BAR_CORNER_RADIUS = 160f
    const val SEARCH_BAR_BG = 0xEE121622.toInt()
    const val SEARCH_BAR_HINT = 0x99FFFFFF.toInt()

    // ---------- surface tints & gestures ----------
    const val ALL_APPS_SCRIM_ALPHA = 105
    const val SEARCH_SCRIM_ALPHA = 228
    const val PULL_CONFIRM_TRIGGER_DP = 76
    const val PULL_CONFIRM_CANCEL_DP = 52
    const val PULL_CONFIRM_MAX_LIST_SHIFT_DP = 20
    const val PULL_BADGE_DIAMETER_DP = 48
    const val PULL_BADGE_TOP_OFFSET_DP = 52
    const val PULL_BADGE_BOTTOM_OFFSET_DP = 68

    // ---------- move widget & resize handles (res/5s.xml, res/tI.xml) ----------
    const val RESIZE_HANDLE_HEIGHT_DP = 48
    const val RESIZE_LINE_HEIGHT_DP = 4
    const val RESIZE_CIRCLE_SIZE_DP = 36
    const val RESIZE_CIRCLE_GAP_DP = 12
    const val HOME_WIDGET_PADDING_DP = 6
    const val HOME_WIDGET_BOTTOM_GAP_DP = 10
    const val HOME_WIDGET_CORNER_RADIUS_DP = 16

    // ---------- popup & settings cards (res/uU.xml, res/7i.xml) ----------
    const val POPUP_CORNER_RADIUS_DP = 20
    const val POPUP_MAX_WIDTH_DP = 340
    const val POPUP_ITEM_MIN_HEIGHT_DP = 48
    const val POPUP_ICON_SIZE_DP = 24
    const val POPUP_TEXT_GAP_DP = 24
    const val SURFACE_DARK = 0xF5151924.toInt()
    const val SURFACE_LIGHT = 0xF7F7F8FA.toInt()
    const val SURFACE_DIVIDER_DARK = 0x22FFFFFF
    const val SURFACE_DIVIDER_LIGHT = 0x1A000000
    const val ACCENT_BLUE = 0xFF6EA8FE.toInt()

    // ---------- type ----------
    const val FONT_MEDIUM = "sans-serif-medium"
    const val FONT_REGULAR = "sans-serif"

    // ---------- press ----------
    const val PRESS_SCALE = 0.95f
    const val PRESS_DURATION_MS = 90

    // ---------- adaptive text colours ----------
    const val TEXT_LIGHT = 0xFFFFFFFF.toInt()
    const val TEXT_LIGHT_MUTED = 0xB3FFFFFF.toInt()
    const val SHADOW_FOR_LIGHT_TEXT = 0xD0000000.toInt()
    const val SHADOW_COLOR = 0xD0000000.toInt()

    const val TEXT_DARK = 0xFF1A1A1A.toInt()
    const val TEXT_DARK_MUTED = 0xB31A1A1A.toInt()

    const val SHADOW_DY = 2f
    const val SHADOW_RADIUS = 4f

    fun scrim(alpha: Int): Int = android.graphics.Color.argb(alpha, 0, 0, 0)
}
