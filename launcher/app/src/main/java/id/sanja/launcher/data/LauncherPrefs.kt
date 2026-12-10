/*
 * Header Doc:
 * - Purpose: Persists core Niagara preferences (ordered favorites, custom labels, hidden apps, weather, media, gestures, Home layout, custom widgets, and custom Space pages).
 * - Used by: LauncherApp (Koin), HomeActivity, SettingsSheetView, WeatherRepository.
 * - Dependencies: android.content.SharedPreferences, org.json.JSONArray, org.json.JSONObject, WeatherLocation, WeatherSnapshot, HomeLayoutConfig, CustomWidgetItem, SpacePageConfig.
 * - Public entries: LauncherPrefs (favorites, customLabels, hidden, hideFavoriteLabels, clock24Hour, clockFontId, appFontId, showWeather, useFahrenheit, weatherLocation, cachedWeather, showMediaPlayer, doubleTapToLock, swipeDownStatusBar, homeLayout, customWidgets, spacePages, reset).
 * - Side effects: Reads and writes SharedPreferences ("niagara_core").
 */
package id.sanja.launcher.data

import android.content.Context
import id.sanja.launcher.model.CustomWidgetItem
import id.sanja.launcher.model.HomeLayoutConfig
import id.sanja.launcher.model.SpacePageConfig
import id.sanja.launcher.model.SpaceSide
import id.sanja.launcher.weather.WeatherLocation
import id.sanja.launcher.weather.WeatherSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class LauncherPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("niagara_core", Context.MODE_PRIVATE)

    fun ensureInitialized(defaultFavorites: List<String>) {
        if (prefs.getBoolean(KEY_INITIALIZED, false)) return
        saveFavorites(defaultFavorites)
        prefs.edit().putBoolean(KEY_INITIALIZED, true).apply()
    }

    fun favorites(): List<String> {
        val raw = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotEmpty() } }
        }.getOrDefault(emptyList())
    }

    fun isFavorite(key: String): Boolean = key in favorites()

    fun toggleFavorite(key: String): Boolean {
        val list = favorites().toMutableList()
        val added = if (key in list) {
            list.removeAll { it == key }
            false
        } else {
            list.add(key)
            true
        }
        saveFavorites(list)
        return added
    }

    fun moveFavorite(key: String, delta: Int): Boolean {
        val list = favorites().toMutableList()
        val idx = list.indexOf(key)
        if (idx < 0) return false
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return false
        list.removeAt(idx)
        list.add(target, key)
        saveFavorites(list)
        return true
    }

    fun hidden(): Set<String> = prefs.getStringSet(KEY_HIDDEN, emptySet())?.toSet() ?: emptySet()

    fun isHidden(key: String): Boolean = key in hidden()

    fun toggleHidden(key: String): Boolean {
        val set = hidden().toMutableSet()
        val nowHidden = if (set.remove(key)) {
            false
        } else {
            set.add(key)
            true
        }
        prefs.edit().putStringSet(KEY_HIDDEN, set).apply()
        if (nowHidden) {
            val favs = favorites().filterNot { it == key }
            saveFavorites(favs)
        }
        return nowHidden
    }

    fun hideFavoriteLabels(): Boolean = prefs.getBoolean(KEY_HIDE_FAV_LABELS, false)

    fun customLabels(): Map<String, String> {
        val raw = prefs.getString(KEY_CUSTOM_LABELS, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, String>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun customLabel(key: String): String? = customLabels()[key]

    fun setCustomLabel(key: String, label: String?, defaultLabel: String? = null) {
        val map = customLabels().toMutableMap()
        val trimmed = label?.trim().orEmpty()
        if (trimmed.isEmpty() || (defaultLabel != null && trimmed == defaultLabel)) {
            map.remove(key)
        } else {
            map[key] = trimmed
        }
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_CUSTOM_LABELS, obj.toString()).apply()
    }

    fun setHideFavoriteLabels(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_FAV_LABELS, hide).apply()
    }

    /** null = follow system DateFormat.is24HourFormat, true = force 24h, false = force 12h */
    fun clock24Hour(): Boolean? = when (prefs.getInt(KEY_CLOCK_24H, -1)) {
        1 -> true
        0 -> false
        else -> null
    }

    fun setClock24Hour(value: Boolean?) {
        val encoded = when (value) {
            true -> 1
            false -> 0
            null -> -1
        }
        prefs.edit().putInt(KEY_CLOCK_24H, encoded).apply()
    }

    fun showWeather(): Boolean = prefs.getBoolean(KEY_SHOW_WEATHER, true)

    fun setShowWeather(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_WEATHER, show).apply()
    }

    fun useFahrenheit(): Boolean {
        if (prefs.contains(KEY_USE_FAHRENHEIT)) {
            return prefs.getBoolean(KEY_USE_FAHRENHEIT, false)
        }
        return Locale.getDefault().country in FAHRENHEIT_COUNTRIES
    }

    fun setUseFahrenheit(fahrenheit: Boolean) {
        prefs.edit().putBoolean(KEY_USE_FAHRENHEIT, fahrenheit).apply()
    }

    fun weatherLocation(): WeatherLocation? {
        val raw = prefs.getString(KEY_WEATHER_LOCATION, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            WeatherLocation(
                lat = obj.getDouble("lat"),
                lon = obj.getDouble("lon"),
                cityName = obj.optString("city", ""),
                isManual = obj.optBoolean("manual", false),
            )
        }.getOrNull()
    }

    fun setWeatherLocation(loc: WeatherLocation?) {
        if (loc == null) {
            prefs.edit().remove(KEY_WEATHER_LOCATION).apply()
            return
        }
        val obj = JSONObject()
            .put("lat", loc.lat)
            .put("lon", loc.lon)
            .put("city", loc.cityName)
            .put("manual", loc.isManual)
        prefs.edit().putString(KEY_WEATHER_LOCATION, obj.toString()).apply()
    }

    fun cachedWeather(): WeatherSnapshot? {
        val raw = prefs.getString(KEY_WEATHER_CACHE, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            WeatherSnapshot(
                tempC = obj.getDouble("tempC"),
                apparentTempC = obj.getDouble("apparentTempC"),
                highC = obj.getDouble("highC"),
                lowC = obj.getDouble("lowC"),
                weatherCode = obj.getInt("weatherCode"),
                isDay = obj.optBoolean("isDay", true),
                cityName = obj.optString("city", ""),
                fetchedAtMs = obj.getLong("fetchedAtMs"),
            )
        }.getOrNull()
    }

    fun setCachedWeather(snapshot: WeatherSnapshot?) {
        if (snapshot == null) {
            prefs.edit().remove(KEY_WEATHER_CACHE).apply()
            return
        }
        val obj = JSONObject()
            .put("tempC", snapshot.tempC)
            .put("apparentTempC", snapshot.apparentTempC)
            .put("highC", snapshot.highC)
            .put("lowC", snapshot.lowC)
            .put("weatherCode", snapshot.weatherCode)
            .put("isDay", snapshot.isDay)
            .put("city", snapshot.cityName)
            .put("fetchedAtMs", snapshot.fetchedAtMs)
        prefs.edit().putString(KEY_WEATHER_CACHE, obj.toString()).apply()
    }

    fun showMediaPlayer(): Boolean = prefs.getBoolean(KEY_SHOW_MEDIA_PLAYER, true)

    fun setShowMediaPlayer(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_MEDIA_PLAYER, show).apply()
    }

    fun doubleTapToLock(): Boolean = prefs.getBoolean(KEY_DOUBLE_TAP_LOCK, true)

    fun setDoubleTapToLock(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DOUBLE_TAP_LOCK, enabled).apply()
    }

    fun swipeDownStatusBar(): Boolean = prefs.getBoolean(KEY_SWIPE_DOWN_STATUS_BAR, true)

    fun setSwipeDownStatusBar(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SWIPE_DOWN_STATUS_BAR, enabled).apply()
    }

    fun clockFontId(): String =
        prefs.getString(KEY_CLOCK_FONT_ID, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_FONT_ID

    fun setClockFontId(fontId: String) {
        prefs.edit().putString(KEY_CLOCK_FONT_ID, fontId.ifBlank { DEFAULT_FONT_ID }).apply()
    }

    fun appFontId(): String =
        prefs.getString(KEY_APP_FONT_ID, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_FONT_ID

    fun setAppFontId(fontId: String) {
        prefs.edit().putString(KEY_APP_FONT_ID, fontId.ifBlank { DEFAULT_FONT_ID }).apply()
    }

    fun homeLayout(): HomeLayoutConfig =
        HomeLayoutConfig.fromJson(prefs.getString(KEY_HOME_LAYOUT, null))

    fun setHomeLayout(config: HomeLayoutConfig) {
        prefs.edit().putString(KEY_HOME_LAYOUT, config.sanitized().toJson().toString()).apply()
    }

    fun customWidgets(): List<CustomWidgetItem> =
        CustomWidgetItem.decodeList(prefs.getString(KEY_CUSTOM_WIDGETS, null))

    fun setCustomWidgets(items: List<CustomWidgetItem>) {
        prefs.edit().putString(KEY_CUSTOM_WIDGETS, CustomWidgetItem.encodeList(items)).apply()
    }

    fun addCustomWidget(item: CustomWidgetItem) {
        val list = customWidgets().filterNot { it.appWidgetId == item.appWidgetId }.toMutableList()
        list.add(item)
        setCustomWidgets(list)
    }

    fun updateCustomWidgetHeight(appWidgetId: Int, heightDp: Int) {
        val clamped = CustomWidgetItem.clampHeightDp(heightDp)
        val updated = customWidgets().map {
            if (it.appWidgetId == appWidgetId) it.copy(heightDp = clamped) else it
        }
        setCustomWidgets(updated)
    }

    fun moveCustomWidget(appWidgetId: Int, delta: Int): Boolean {
        val list = customWidgets().toMutableList()
        val index = list.indexOfFirst { it.appWidgetId == appWidgetId }
        if (index < 0) return false
        val target = (index + delta).coerceIn(0, list.lastIndex)
        if (target == index) return false
        val item = list.removeAt(index)
        list.add(target, item)
        setCustomWidgets(list)
        return true
    }

    fun removeCustomWidget(appWidgetId: Int) {
        setCustomWidgets(customWidgets().filterNot { it.appWidgetId == appWidgetId })
    }

    fun spacePages(): List<SpacePageConfig> =
        SpacePageConfig.decodeList(prefs.getString(KEY_SPACE_PAGES, null))

    fun setSpacePages(pages: List<SpacePageConfig>) {
        prefs.edit().putString(KEY_SPACE_PAGES, SpacePageConfig.encodeList(pages)).commit()
    }

    fun addSpacePage(side: SpaceSide): SpacePageConfig {
        val page = SpacePageConfig.newPage(side)
        setSpacePages(spacePages() + page)
        return page
    }

    fun updateSpacePage(page: SpacePageConfig) {
        val updated = spacePages().map { if (it.id == page.id) page else it }
        setSpacePages(updated)
    }

    fun removeSpacePage(spaceId: String) {
        setSpacePages(spacePages().filterNot { it.id == spaceId })
    }

    fun reset(defaultFavorites: List<String>) {
        prefs.edit()
            .clear()
            .putString(KEY_FAVORITES, encodeArray(defaultFavorites))
            .putBoolean(KEY_INITIALIZED, true)
            .apply()
    }

    private fun saveFavorites(list: List<String>) {
        prefs.edit().putString(KEY_FAVORITES, encodeArray(list)).apply()
    }

    private fun encodeArray(list: List<String>): String =
        JSONArray().apply { list.forEach { put(it) } }.toString()

    private companion object {
        const val KEY_INITIALIZED = "initialized"
        const val KEY_FAVORITES = "favorite_keys"
        const val KEY_CUSTOM_LABELS = "custom_labels"
        const val KEY_HIDDEN = "hidden_keys"
        const val KEY_HIDE_FAV_LABELS = "hide_fav_labels"
        const val KEY_CLOCK_24H = "clock_24h"
        const val KEY_SHOW_WEATHER = "show_weather"
        const val KEY_USE_FAHRENHEIT = "use_fahrenheit"
        const val KEY_WEATHER_LOCATION = "weather_location"
        const val KEY_WEATHER_CACHE = "weather_cache"
        const val KEY_SHOW_MEDIA_PLAYER = "show_media_player"
        const val KEY_DOUBLE_TAP_LOCK = "double_tap_lock"
        const val KEY_SWIPE_DOWN_STATUS_BAR = "swipe_down_status_bar"
        const val KEY_CLOCK_FONT_ID = "clock_font_id"
        const val KEY_APP_FONT_ID = "app_font_id"
        const val DEFAULT_FONT_ID = "archia-regular.ttf"
        const val KEY_HOME_LAYOUT = "home_layout"
        const val KEY_CUSTOM_WIDGETS = "custom_widgets"
        const val KEY_SPACE_PAGES = "space_pages"
        val FAHRENHEIT_COUNTRIES = setOf("US", "LR", "MM")
    }
}
