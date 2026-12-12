/*
 * Header Doc:
 * - Purpose: Portable JSON backup serializer and validated importer for Niagara Launcher settings, favorites, popup folders, custom labels, layout, icon style, and widget-free Space pages.
 * - Used by: SettingsSheetView, HomeActivity, LauncherBackupCodecTest.
 * - Dependencies: LauncherPrefs, HomeLayoutConfig, IconStyleConfig, PopupFolder, SpaceItem, SpacePageConfig, org.json.JSONArray, org.json.JSONObject, org.json.JSONTokener.
 * - Public entries: BackupImportResult, LauncherBackupCodec (SCHEMA_VERSION, exportJson, importJson).
 * - Side effects: importJson validates full payload before mutating LauncherPrefs via its public setters and marks onboarding completed.
 */
package com.gomzen.launcher.data

import com.gomzen.launcher.model.HomeLayoutConfig
import com.gomzen.launcher.model.IconStyleConfig
import com.gomzen.launcher.model.PopupFolder
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpacePageConfig
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

data class BackupImportResult(
    val favoritesCount: Int,
    val spacesCount: Int,
    val foldersCount: Int,
)

object LauncherBackupCodec {

    const val SCHEMA_VERSION = 1

    private const val KEY_VERSION = "version"
    private const val KEY_EXPORTED_AT_MS = "exportedAtMs"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_CUSTOM_LABELS = "customLabels"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_POPUP_FOLDERS = "popupFolders"
    private const val KEY_HIDE_FAV_LABELS = "hideFavoriteLabels"
    private const val KEY_CLOCK_24H = "clock24Hour"
    private const val KEY_CLOCK_FONT_ID = "clockFontId"
    private const val KEY_APP_FONT_ID = "appFontId"
    private const val KEY_ICON_STYLE = "iconStyle"
    private const val KEY_HOME_LAYOUT = "homeLayout"
    private const val KEY_SHOW_WEATHER = "showWeather"
    private const val KEY_USE_FAHRENHEIT = "useFahrenheit"
    private const val KEY_SHOW_CALENDAR_AGENDA = "showCalendarAgenda"
    private const val KEY_SHOW_MEDIA_PLAYER = "showMediaPlayer"
    private const val KEY_DOUBLE_TAP_LOCK = "doubleTapToLock"
    private const val KEY_SWIPE_DOWN_STATUS_BAR = "swipeDownStatusBar"
    private const val KEY_SPACE_PAGES = "spacePages"

    fun exportJson(prefs: LauncherPrefs): String {
        val favoritesArray = JSONArray().apply {
            prefs.favorites().forEach { put(it) }
        }
        val customLabelsObj = JSONObject().apply {
            prefs.customLabels().forEach { (key, label) -> put(key, label) }
        }
        val hiddenArray = JSONArray().apply {
            prefs.hidden().sorted().forEach { put(it) }
        }
        val popupFoldersObj = JSONObject(PopupFolder.encodeMap(prefs.popupFolders()))
        val clock24HourInt = when (prefs.clock24Hour()) {
            true -> 1
            false -> 0
            null -> -1
        }
        val portablePages = prefs.spacePages().map { page ->
            page.copy(items = page.items.filterIsInstance<SpaceItem.AppIcon>())
        }
        val spacePagesArray = JSONArray(SpacePageConfig.encodeList(portablePages))

        val root = JSONObject()
            .put(KEY_VERSION, SCHEMA_VERSION)
            .put(KEY_EXPORTED_AT_MS, System.currentTimeMillis())
            .put(KEY_FAVORITES, favoritesArray)
            .put(KEY_CUSTOM_LABELS, customLabelsObj)
            .put(KEY_HIDDEN, hiddenArray)
            .put(KEY_POPUP_FOLDERS, popupFoldersObj)
            .put(KEY_HIDE_FAV_LABELS, prefs.hideFavoriteLabels())
            .put(KEY_CLOCK_24H, clock24HourInt)
            .put(KEY_CLOCK_FONT_ID, prefs.clockFontId())
            .put(KEY_APP_FONT_ID, prefs.appFontId())
            .put(KEY_ICON_STYLE, prefs.iconStyle().toJson())
            .put(KEY_HOME_LAYOUT, prefs.homeLayout().toJson())
            .put(KEY_SHOW_WEATHER, prefs.showWeather())
            .put(KEY_USE_FAHRENHEIT, prefs.useFahrenheit())
            .put(KEY_SHOW_CALENDAR_AGENDA, prefs.showCalendarAgenda())
            .put(KEY_SHOW_MEDIA_PLAYER, prefs.showMediaPlayer())
            .put(KEY_DOUBLE_TAP_LOCK, prefs.doubleTapToLock())
            .put(KEY_SWIPE_DOWN_STATUS_BAR, prefs.swipeDownStatusBar())
            .put(KEY_SPACE_PAGES, spacePagesArray)

        return root.toString(2)
    }

    fun importJson(raw: String, prefs: LauncherPrefs): Result<BackupImportResult> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Backup JSON is empty"))
        }

        val root = try {
            val tokener = JSONTokener(trimmed)
            val parsed = tokener.nextValue()
            if (parsed !is JSONObject) {
                return Result.failure(IllegalArgumentException("Backup JSON root must be an object"))
            }
            if (tokener.more()) {
                return Result.failure(IllegalArgumentException("Unexpected trailing tokens in backup JSON"))
            }
            parsed
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("Malformed backup JSON: ${e.message}", e))
        }

        val version = parseExactInt(root.opt(KEY_VERSION))
        if (version == null || version !in 1..SCHEMA_VERSION) {
            return Result.failure(
                IllegalArgumentException("Unsupported backup version: ${root.opt(KEY_VERSION)}"),
            )
        }

        val hidden = parseStringSet(root.optJSONArray(KEY_HIDDEN))
        val favorites = parseStringList(root.optJSONArray(KEY_FAVORITES))
            .filterNot { it in hidden }
        val customLabels = parseStringMap(root.optJSONObject(KEY_CUSTOM_LABELS))
        val popupFolders = root.optJSONObject(KEY_POPUP_FOLDERS)?.let { obj ->
            PopupFolder.decodeMap(obj.toString())
        } ?: emptyMap()
        val hideFavoriteLabels = optBoolean(root, KEY_HIDE_FAV_LABELS, false)
        val clock24Hour = parseClock24Hour(root.opt(KEY_CLOCK_24H))
        val clockFontId = optNonBlankString(root, KEY_CLOCK_FONT_ID).orEmpty()
        val appFontId = optNonBlankString(root, KEY_APP_FONT_ID).orEmpty()
        val iconStyle = root.optJSONObject(KEY_ICON_STYLE)?.let { obj ->
            IconStyleConfig.fromJson(obj.toString())
        } ?: IconStyleConfig()
        val homeLayout = root.optJSONObject(KEY_HOME_LAYOUT)?.let { obj ->
            HomeLayoutConfig.fromJson(obj.toString())
        } ?: HomeLayoutConfig()
        val showWeather = optBoolean(root, KEY_SHOW_WEATHER, true)
        val useFahrenheit = optBoolean(root, KEY_USE_FAHRENHEIT, prefs.useFahrenheit())
        val showCalendarAgenda = optBoolean(root, KEY_SHOW_CALENDAR_AGENDA, true)
        val showMediaPlayer = optBoolean(root, KEY_SHOW_MEDIA_PLAYER, true)
        val doubleTapToLock = optBoolean(root, KEY_DOUBLE_TAP_LOCK, true)
        val swipeDownStatusBar = optBoolean(root, KEY_SWIPE_DOWN_STATUS_BAR, true)
        val spacePages = root.optJSONArray(KEY_SPACE_PAGES)?.let { arr ->
            SpacePageConfig.decodeList(arr.toString())
                .distinctBy { it.id }
                .map { page -> page.copy(items = page.items.filterIsInstance<SpaceItem.AppIcon>()) }
        } ?: emptyList()

        prefs.setHidden(hidden)
        prefs.setFavorites(favorites)
        prefs.setCustomLabels(customLabels)
        prefs.setPopupFolders(popupFolders)
        prefs.setHideFavoriteLabels(hideFavoriteLabels)
        prefs.setClock24Hour(clock24Hour)
        prefs.setClockFontId(clockFontId)
        prefs.setAppFontId(appFontId)
        prefs.setIconStyle(iconStyle)
        prefs.setHomeLayout(homeLayout)
        prefs.setShowWeather(showWeather)
        prefs.setUseFahrenheit(useFahrenheit)
        prefs.setShowCalendarAgenda(showCalendarAgenda)
        prefs.setShowMediaPlayer(showMediaPlayer)
        prefs.setDoubleTapToLock(doubleTapToLock)
        prefs.setSwipeDownStatusBar(swipeDownStatusBar)
        prefs.setSpacePages(spacePages)
        prefs.setOnboardingCompleted(true)

        return Result.success(
            BackupImportResult(
                favoritesCount = favorites.size,
                spacesCount = spacePages.size,
                foldersCount = popupFolders.size,
            ),
        )
    }

    private fun parseExactInt(raw: Any?): Int? = when (raw) {
        is Int -> raw
        is Long -> raw.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
        is Number -> {
            val d = raw.toDouble()
            if (d.isFinite() && d == d.toInt().toDouble()) d.toInt() else null
        }
        else -> null
    }

    private fun parseClock24Hour(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is Number -> when (parseExactInt(raw)) {
            1 -> true
            0 -> false
            else -> null
        }
        else -> null
    }

    private fun optBoolean(obj: JSONObject, key: String, default: Boolean): Boolean =
        when (val value = obj.opt(key)) {
            is Boolean -> value
            else -> default
        }

    private fun optNonBlankString(obj: JSONObject, key: String): String? {
        if (obj.isNull(key)) return null
        return (obj.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val deduped = LinkedHashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            if (arr.isNull(i)) continue
            val value = (arr.opt(i) as? String)?.trim().orEmpty()
            if (value.isNotEmpty()) deduped.add(value)
        }
        return deduped.toList()
    }

    private fun parseStringSet(arr: JSONArray?): Set<String> =
        parseStringList(arr).toSet()

    private fun parseStringMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, String>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            if (obj.isNull(rawKey)) continue
            val k = rawKey.trim()
            val v = (obj.opt(rawKey) as? String)?.trim().orEmpty()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                map[k] = v
            }
        }
        return map
    }
}
