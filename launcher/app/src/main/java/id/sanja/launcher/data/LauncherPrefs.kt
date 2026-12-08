/*
 * Header Doc:
 * - Purpose: Persists core Niagara preferences (ordered favorites, hidden apps, label/clock toggles).
 * - Used by: LauncherApp (Koin), HomeActivity, SettingsSheetView.
 * - Dependencies: android.content.SharedPreferences, org.json.JSONArray.
 * - Public entries: LauncherPrefs (ensureInitialized, favorites, isFavorite, toggleFavorite, moveFavorite, hidden, isHidden, toggleHidden, hideFavoriteLabels, setHideFavoriteLabels, clock24Hour, setClock24Hour, reset).
 * - Side effects: Reads and writes SharedPreferences ("niagara_core").
 */
package id.sanja.launcher.data

import android.content.Context
import org.json.JSONArray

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
        const val KEY_HIDDEN = "hidden_keys"
        const val KEY_HIDE_FAV_LABELS = "hide_fav_labels"
        const val KEY_CLOCK_24H = "clock_24h"
    }
}
