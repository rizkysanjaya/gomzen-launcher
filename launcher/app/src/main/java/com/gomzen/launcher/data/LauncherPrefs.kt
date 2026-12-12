/*
 * Header Doc:
 * - Purpose: Persists core Niagara preferences with synchronized in-memory caches, batched async writes, and seamless legacy app-key migration (onboarding state, ordered favorites, popup folders, custom labels, hidden apps, weather, calendar agenda, media, gestures, Home layout, icon style, custom widgets, and custom Space pages).
 * - Used by: LauncherApp (Koin), HomeActivity, IconLoader, SettingsSheetView, IconStyleSheetView, WeatherRepository, CalendarRepository, LauncherBackupCodec, LauncherPrefsTest, AppKeyMigrationTest.
 * - Dependencies: android.content.SharedPreferences, org.json.JSONArray, org.json.JSONObject, WeatherLocation, WeatherSnapshot, HomeLayoutConfig, IconStyleConfig, CustomWidgetItem, SpaceItem, SpacePageConfig, PopupFolder.
 * - Public entries: LauncherPrefs (ensureInitialized, onboardingCompleted, setOnboardingCompleted, favorites, setFavorites, isFavorite, toggleFavorite, moveFavorite, popupFolders, setPopupFolders, folderApps, setFolderApps, hidden, setHidden, isHidden, toggleHidden, hideFavoriteLabels, customLabels, setCustomLabels, customLabel, setCustomLabel, setHideFavoriteLabels, clock24Hour, setClock24Hour, showWeather, setShowWeather, useFahrenheit, setUseFahrenheit, weatherLocation, setWeatherLocation, cachedWeather, setCachedWeather, showCalendarAgenda, setShowCalendarAgenda, showMediaPlayer, setShowMediaPlayer, doubleTapToLock, setDoubleTapToLock, swipeDownStatusBar, setSwipeDownStatusBar, clockFontId, setClockFontId, appFontId, setAppFontId, homeLayout, setHomeLayout, iconStyle, setIconStyle, customWidgets, setCustomWidgets, addCustomWidget, updateCustomWidgetHeight, moveCustomWidget, removeCustomWidget, spacePages, setSpacePages, addSpacePage, updateSpacePage, removeSpacePage, migrateLegacyAppKeys, reset).
 * - Side effects: Reads and asynchronously writes SharedPreferences ("niagara_core"); maintains synchronized in-memory caches for parsed preference models.
 */
package com.gomzen.launcher.data

import android.content.Context
import com.gomzen.launcher.model.CustomWidgetItem
import com.gomzen.launcher.model.HomeLayoutConfig
import com.gomzen.launcher.model.IconStyleConfig
import com.gomzen.launcher.model.PopupFolder
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpacePageConfig
import com.gomzen.launcher.model.SpaceSide
import com.gomzen.launcher.weather.WeatherLocation
import com.gomzen.launcher.weather.WeatherSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class LauncherPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("niagara_core", Context.MODE_PRIVATE)
    private val cacheLock = Any()

    private var favoritesCache: List<String>? = null
    private var favoritesSetCache: Set<String>? = null
    private var customLabelsCache: Map<String, String>? = null
    private var hiddenCache: Set<String>? = null
    private var homeLayoutCache: HomeLayoutConfig? = null
    private var iconStyleCache: IconStyleConfig? = null
    private var customWidgetsCache: List<CustomWidgetItem>? = null
    private var spacePagesCache: List<SpacePageConfig>? = null
    private var popupFoldersCache: Map<String, List<String>>? = null

    fun ensureInitialized(defaultFavorites: List<String>) {
        synchronized(cacheLock) {
            if (prefs.getBoolean(KEY_INITIALIZED, false)) return
            val snapshot = defaultFavorites.filter { it.isNotEmpty() }
            favoritesCache = snapshot
            favoritesSetCache = snapshot.toHashSet()
            prefs.edit()
                .putString(KEY_FAVORITES, encodeArray(snapshot))
                .putBoolean(KEY_INITIALIZED, true)
                .apply()
        }
    }

    fun onboardingCompleted(): Boolean = prefs.getBoolean(KEY_ONBOARDING_DONE, false)

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, completed).apply()
    }

    fun favorites(): List<String> = synchronized(cacheLock) {
        favoritesLocked()
    }

    fun setFavorites(keys: List<String>) {
        synchronized(cacheLock) {
            val sanitized = keys.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
            saveFavoritesLocked(sanitized)
        }
    }

    fun isFavorite(key: String): Boolean = synchronized(cacheLock) {
        val set = favoritesSetCache ?: favoritesLocked().toHashSet().also { favoritesSetCache = it }
        key in set
    }

    fun toggleFavorite(key: String): Boolean = synchronized(cacheLock) {
        val list = favoritesLocked().toMutableList()
        val added = if (key in list) {
            list.removeAll { it == key }
            false
        } else {
            list.add(key)
            true
        }
        saveFavoritesLocked(list)
        added
    }

    fun moveFavorite(key: String, delta: Int): Boolean = synchronized(cacheLock) {
        val list = favoritesLocked().toMutableList()
        val idx = list.indexOf(key)
        if (idx < 0) return@synchronized false
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return@synchronized false
        list.removeAt(idx)
        list.add(target, key)
        saveFavoritesLocked(list)
        true
    }

    fun hidden(): Set<String> = synchronized(cacheLock) {
        hiddenLocked()
    }

    fun setHidden(keys: Set<String>) {
        synchronized(cacheLock) {
            val frozenHidden = keys.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            hiddenCache = frozenHidden
            prefs.edit().putStringSet(KEY_HIDDEN, HashSet(frozenHidden)).apply()
        }
    }

    fun isHidden(key: String): Boolean = synchronized(cacheLock) {
        key in hiddenLocked()
    }

    fun toggleHidden(key: String): Boolean = synchronized(cacheLock) {
        val set = hiddenLocked().toMutableSet()
        val nowHidden = if (set.remove(key)) {
            false
        } else {
            set.add(key)
            true
        }
        val frozenHidden = set.toSet()
        hiddenCache = frozenHidden

        val editor = prefs.edit().putStringSet(KEY_HIDDEN, HashSet(frozenHidden))
        if (nowHidden) {
            val favs = favoritesLocked().filterNot { it == key }
            favoritesCache = favs
            favoritesSetCache = favs.toHashSet()
            editor.putString(KEY_FAVORITES, encodeArray(favs))
        }
        editor.apply()
        nowHidden
    }

    fun hideFavoriteLabels(): Boolean = prefs.getBoolean(KEY_HIDE_FAV_LABELS, false)

    fun customLabels(): Map<String, String> = synchronized(cacheLock) {
        customLabelsLocked()
    }

    fun setCustomLabels(labels: Map<String, String>) {
        synchronized(cacheLock) {
            val map = LinkedHashMap<String, String>(labels.size)
            for ((rawKey, rawVal) in labels) {
                val k = rawKey.trim()
                val v = rawVal.trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    map[k] = v
                }
            }
            val frozen: Map<String, String> = LinkedHashMap(map)
            customLabelsCache = frozen
            val obj = JSONObject()
            frozen.forEach { (k, v) -> obj.put(k, v) }
            prefs.edit().putString(KEY_CUSTOM_LABELS, obj.toString()).apply()
        }
    }

    fun customLabel(key: String): String? = synchronized(cacheLock) {
        customLabelsLocked()[key]
    }

    fun setCustomLabel(key: String, label: String?, defaultLabel: String? = null) {
        synchronized(cacheLock) {
            val map = LinkedHashMap(customLabelsLocked())
            val trimmed = label?.trim().orEmpty()
            if (trimmed.isEmpty() || (defaultLabel != null && trimmed == defaultLabel)) {
                map.remove(key)
            } else {
                map[key] = trimmed
            }
            val frozen: Map<String, String> = LinkedHashMap(map)
            customLabelsCache = frozen
            val obj = JSONObject()
            frozen.forEach { (k, v) -> obj.put(k, v) }
            prefs.edit().putString(KEY_CUSTOM_LABELS, obj.toString()).apply()
        }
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

    fun showCalendarAgenda(): Boolean = prefs.getBoolean(KEY_SHOW_CALENDAR_AGENDA, true)

    fun setShowCalendarAgenda(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_CALENDAR_AGENDA, show).apply()
    }

    fun popupFolders(): Map<String, List<String>> = synchronized(cacheLock) {
        popupFoldersLocked()
    }

    fun setPopupFolders(folders: Map<String, List<String>>) {
        synchronized(cacheLock) {
            val normalized = LinkedHashMap<String, LinkedHashSet<String>>(folders.size)
            for ((rawOwner, rawKeys) in folders) {
                val owner = rawOwner.trim()
                if (owner.isEmpty()) continue
                val cleaned = PopupFolder.sanitizeAppKeys(owner, rawKeys)
                if (cleaned.isNotEmpty()) {
                    normalized.getOrPut(owner) { LinkedHashSet() }.addAll(cleaned)
                }
            }
            val frozen = LinkedHashMap<String, List<String>>(normalized.size)
            for ((owner, keySet) in normalized) {
                frozen[owner] = keySet.toList()
            }
            popupFoldersCache = frozen
            prefs.edit().putString(KEY_POPUP_FOLDERS, PopupFolder.encodeMap(frozen)).apply()
        }
    }

    fun folderApps(ownerKey: String): List<String> = synchronized(cacheLock) {
        val trimmedOwner = ownerKey.trim()
        if (trimmedOwner.isEmpty()) return@synchronized emptyList()
        popupFoldersLocked()[trimmedOwner].orEmpty()
    }

    fun setFolderApps(ownerKey: String, appKeys: List<String>) {
        synchronized(cacheLock) {
            val trimmedOwner = ownerKey.trim()
            if (trimmedOwner.isEmpty()) return
            val filtered = PopupFolder.sanitizeAppKeys(trimmedOwner, appKeys)
            val map = LinkedHashMap(popupFoldersLocked())
            if (filtered.isEmpty()) {
                map.remove(trimmedOwner)
            } else {
                map[trimmedOwner] = filtered
            }
            val frozen: Map<String, List<String>> = LinkedHashMap(map)
            popupFoldersCache = frozen
            prefs.edit().putString(KEY_POPUP_FOLDERS, PopupFolder.encodeMap(frozen)).apply()
        }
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

    fun homeLayout(): HomeLayoutConfig = synchronized(cacheLock) {
        homeLayoutCache?.let { return@synchronized it }
        HomeLayoutConfig.fromJson(prefs.getString(KEY_HOME_LAYOUT, null)).also {
            homeLayoutCache = it
        }
    }

    fun setHomeLayout(config: HomeLayoutConfig) {
        val sanitized = config.sanitized()
        synchronized(cacheLock) {
            homeLayoutCache = sanitized
            prefs.edit().putString(KEY_HOME_LAYOUT, sanitized.toJson().toString()).apply()
        }
    }

    fun iconStyle(): IconStyleConfig = synchronized(cacheLock) {
        iconStyleCache?.let { return@synchronized it }
        IconStyleConfig.fromJson(prefs.getString(KEY_ICON_STYLE, null)).also {
            iconStyleCache = it
        }
    }

    fun setIconStyle(style: IconStyleConfig) {
        val sanitized = style.sanitized()
        synchronized(cacheLock) {
            iconStyleCache = sanitized
            prefs.edit().putString(KEY_ICON_STYLE, sanitized.toJson().toString()).apply()
        }
    }

    fun customWidgets(): List<CustomWidgetItem> = synchronized(cacheLock) {
        customWidgetsLocked()
    }

    fun setCustomWidgets(items: List<CustomWidgetItem>) {
        synchronized(cacheLock) {
            saveCustomWidgetsLocked(items)
        }
    }

    fun addCustomWidget(item: CustomWidgetItem) {
        synchronized(cacheLock) {
            val list = customWidgetsLocked().filterNot { it.appWidgetId == item.appWidgetId }.toMutableList()
            list.add(item)
            saveCustomWidgetsLocked(list)
        }
    }

    fun updateCustomWidgetHeight(appWidgetId: Int, heightDp: Int) {
        synchronized(cacheLock) {
            val clamped = CustomWidgetItem.clampHeightDp(heightDp)
            val updated = customWidgetsLocked().map {
                if (it.appWidgetId == appWidgetId) it.copy(heightDp = clamped) else it
            }
            saveCustomWidgetsLocked(updated)
        }
    }

    fun moveCustomWidget(appWidgetId: Int, delta: Int): Boolean = synchronized(cacheLock) {
        val list = customWidgetsLocked().toMutableList()
        val index = list.indexOfFirst { it.appWidgetId == appWidgetId }
        if (index < 0) return@synchronized false
        val target = (index + delta).coerceIn(0, list.lastIndex)
        if (target == index) return@synchronized false
        val item = list.removeAt(index)
        list.add(target, item)
        saveCustomWidgetsLocked(list)
        true
    }

    fun removeCustomWidget(appWidgetId: Int) {
        synchronized(cacheLock) {
            saveCustomWidgetsLocked(customWidgetsLocked().filterNot { it.appWidgetId == appWidgetId })
        }
    }

    fun spacePages(): List<SpacePageConfig> = synchronized(cacheLock) {
        spacePagesLocked()
    }

    fun setSpacePages(pages: List<SpacePageConfig>) {
        synchronized(cacheLock) {
            saveSpacePagesLocked(pages)
        }
    }

    fun addSpacePage(side: SpaceSide): SpacePageConfig = synchronized(cacheLock) {
        val page = SpacePageConfig.newPage(side)
        saveSpacePagesLocked(spacePagesLocked() + page)
        page
    }

    fun updateSpacePage(page: SpacePageConfig) {
        synchronized(cacheLock) {
            val updated = spacePagesLocked().map { if (it.id == page.id) page else it }
            saveSpacePagesLocked(updated)
        }
    }

    fun removeSpacePage(spaceId: String) {
        synchronized(cacheLock) {
            saveSpacePagesLocked(spacePagesLocked().filterNot { it.id == spaceId })
        }
    }

    /**
     * Remaps persisted legacy app keys (UserHandle.hashCode-based) to stable serial-based keys
     * across favorites, hidden apps, custom labels, popup folders, and Space page app icons.
     * Only modified structures are written back; returns true if at least one key was migrated.
     */
    fun migrateLegacyAppKeys(legacyToNew: Map<String, String>): Boolean {
        if (legacyToNew.isEmpty()) return false
        val mapping = LinkedHashMap<String, String>(legacyToNew.size)
        for ((rawOld, rawNew) in legacyToNew) {
            val oldKey = rawOld.trim()
            val newKey = rawNew.trim()
            if (oldKey.isNotEmpty() && newKey.isNotEmpty() && oldKey != newKey) {
                mapping[oldKey] = newKey
            }
        }
        if (mapping.isEmpty()) return false

        return synchronized(cacheLock) {
            var migrated = false

            val currentFavorites = favoritesLocked()
            if (currentFavorites.isNotEmpty()) {
                var favChanged = false
                val remapped = LinkedHashSet<String>(currentFavorites.size)
                for (key in currentFavorites) {
                    val mapped = mapping[key]
                    if (mapped != null) {
                        favChanged = true
                        remapped.add(mapped)
                    } else {
                        remapped.add(key)
                    }
                }
                if (favChanged) {
                    saveFavoritesLocked(remapped.toList())
                    migrated = true
                }
            }

            val currentHidden = hiddenLocked()
            if (currentHidden.isNotEmpty()) {
                var hiddenChanged = false
                val remapped = LinkedHashSet<String>(currentHidden.size)
                for (key in currentHidden) {
                    val mapped = mapping[key]
                    if (mapped != null) {
                        hiddenChanged = true
                        remapped.add(mapped)
                    } else {
                        remapped.add(key)
                    }
                }
                if (hiddenChanged) {
                    setHidden(remapped)
                    migrated = true
                }
            }

            val currentLabels = customLabelsLocked()
            if (currentLabels.isNotEmpty()) {
                var labelsChanged = false
                val remapped = LinkedHashMap<String, String>(currentLabels.size)
                for ((key, label) in currentLabels) {
                    val mapped = mapping[key]
                    if (mapped != null) {
                        labelsChanged = true
                        // Preserve any pre-existing unmigrated label already stored under the target key.
                        val hasPreExistingTarget = mapped in currentLabels && mapped !in mapping
                        if (!hasPreExistingTarget && mapped !in remapped) {
                            remapped[mapped] = label
                        }
                    } else {
                        remapped[key] = label
                    }
                }
                if (labelsChanged) {
                    setCustomLabels(remapped)
                    migrated = true
                }
            }

            val currentFolders = popupFoldersLocked()
            if (currentFolders.isNotEmpty()) {
                var foldersChanged = false
                val remapped = LinkedHashMap<String, LinkedHashSet<String>>(currentFolders.size)
                for ((owner, members) in currentFolders) {
                    val mappedOwner = mapping[owner]
                    if (mappedOwner != null) foldersChanged = true
                    val targetOwner = mappedOwner ?: owner
                    val targetMembers = remapped.getOrPut(targetOwner) { LinkedHashSet() }
                    for (member in members) {
                        val mappedMember = mapping[member]
                        if (mappedMember != null) foldersChanged = true
                        val targetMember = mappedMember ?: member
                        if (targetMember != targetOwner) {
                            targetMembers.add(targetMember)
                        }
                    }
                }
                if (foldersChanged) {
                    val finalized = LinkedHashMap<String, List<String>>(remapped.size)
                    for ((owner, memberSet) in remapped) {
                        if (memberSet.isNotEmpty()) {
                            finalized[owner] = memberSet.toList()
                        }
                    }
                    setPopupFolders(finalized)
                    migrated = true
                }
            }

            val currentPages = spacePagesLocked()
            if (currentPages.isNotEmpty()) {
                var pagesChanged = false
                val remappedPages = currentPages.map { page ->
                    var pageChanged = false
                    val remappedItems = page.items.map { item ->
                        if (item is SpaceItem.AppIcon) {
                            val mapped = mapping[item.appKey]
                            if (mapped != null) {
                                pageChanged = true
                                item.copy(appKey = mapped)
                            } else {
                                item
                            }
                        } else {
                            item
                        }
                    }
                    if (pageChanged) {
                        pagesChanged = true
                        page.copy(items = remappedItems)
                    } else {
                        page
                    }
                }
                if (pagesChanged) {
                    saveSpacePagesLocked(remappedPages)
                    migrated = true
                }
            }

            migrated
        }
    }

    fun reset(defaultFavorites: List<String>) {
        synchronized(cacheLock) {
            val snapshot = defaultFavorites.filter { it.isNotEmpty() }
            favoritesCache = snapshot
            favoritesSetCache = snapshot.toHashSet()
            customLabelsCache = emptyMap()
            hiddenCache = emptySet()
            homeLayoutCache = HomeLayoutConfig()
            iconStyleCache = null
            customWidgetsCache = emptyList()
            spacePagesCache = emptyList()
            popupFoldersCache = null
            prefs.edit()
                .clear()
                .putString(KEY_FAVORITES, encodeArray(snapshot))
                .putBoolean(KEY_INITIALIZED, true)
                .putBoolean(KEY_ONBOARDING_DONE, true)
                .apply()
        }
    }

    private fun favoritesLocked(): List<String> {
        favoritesCache?.let { return it }
        val raw = prefs.getString(KEY_FAVORITES, null)
        val parsed = if (raw == null) {
            emptyList()
        } else {
            runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotEmpty() } }
            }.getOrDefault(emptyList())
        }
        favoritesCache = parsed
        favoritesSetCache = parsed.toHashSet()
        return parsed
    }

    private fun saveFavoritesLocked(list: List<String>) {
        val snapshot = list.filter { it.isNotEmpty() }
        favoritesCache = snapshot
        favoritesSetCache = snapshot.toHashSet()
        prefs.edit().putString(KEY_FAVORITES, encodeArray(snapshot)).apply()
    }

    private fun hiddenLocked(): Set<String> {
        hiddenCache?.let { return it }
        val parsed = prefs.getStringSet(KEY_HIDDEN, emptySet())?.toSet() ?: emptySet()
        hiddenCache = parsed
        return parsed
    }

    private fun customLabelsLocked(): Map<String, String> {
        customLabelsCache?.let { return it }
        val raw = prefs.getString(KEY_CUSTOM_LABELS, null)
        val parsed = if (raw == null) {
            emptyMap()
        } else {
            runCatching {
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
        customLabelsCache = parsed
        return parsed
    }

    private fun customWidgetsLocked(): List<CustomWidgetItem> {
        customWidgetsCache?.let { return it }
        val parsed = CustomWidgetItem.decodeList(prefs.getString(KEY_CUSTOM_WIDGETS, null))
        customWidgetsCache = parsed
        return parsed
    }

    private fun saveCustomWidgetsLocked(items: List<CustomWidgetItem>) {
        val snapshot = items
            .distinctBy { it.appWidgetId }
            .map { it.copy(heightDp = CustomWidgetItem.clampHeightDp(it.heightDp)) }
        customWidgetsCache = snapshot
        prefs.edit().putString(KEY_CUSTOM_WIDGETS, CustomWidgetItem.encodeList(snapshot)).apply()
    }

    private fun spacePagesLocked(): List<SpacePageConfig> {
        spacePagesCache?.let { return it }
        val parsed = SpacePageConfig.decodeList(prefs.getString(KEY_SPACE_PAGES, null))
        spacePagesCache = parsed
        return parsed
    }

    private fun saveSpacePagesLocked(pages: List<SpacePageConfig>) {
        val snapshot = pages.toList()
        spacePagesCache = snapshot
        prefs.edit().putString(KEY_SPACE_PAGES, SpacePageConfig.encodeList(snapshot)).apply()
    }

    private fun popupFoldersLocked(): Map<String, List<String>> {
        popupFoldersCache?.let { return it }
        val parsed = PopupFolder.decodeMap(prefs.getString(KEY_POPUP_FOLDERS, null))
        popupFoldersCache = parsed
        return parsed
    }

    private fun encodeArray(list: List<String>): String =
        JSONArray().apply { list.forEach { put(it) } }.toString()

    private companion object {
        const val KEY_INITIALIZED = "initialized"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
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
        const val KEY_ICON_STYLE = "icon_style"
        const val KEY_CUSTOM_WIDGETS = "custom_widgets"
        const val KEY_SPACE_PAGES = "space_pages"
        const val KEY_POPUP_FOLDERS = "popup_folders"
        const val KEY_SHOW_CALENDAR_AGENDA = "show_calendar_agenda"
        val FAHRENHEIT_COUNTRIES = setOf("US", "LR", "MM")
    }
}
