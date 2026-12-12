/*
 * Header Doc:
 * - Purpose: Immutable model and deduplicating JSON serializer for persisted custom Android AppWidgets on Home.
 * - Used by: LauncherPrefs, NiagaraState, HomeAdapter, WidgetHostManager, HomeActivity, WidgetMenuView.
 * - Dependencies: org.json.JSONArray, org.json.JSONObject.
 * - Public entries: CustomWidgetItem (toJson, clampHeightDp, fromJson, encodeList, decodeList).
 * - Side effects: None (pure value model and JSON codec).
 */
package com.gomzen.launcher.model

import org.json.JSONArray
import org.json.JSONObject

data class CustomWidgetItem(
    val appWidgetId: Int,
    val providerPackage: String,
    val providerClass: String,
    val label: String,
    val heightDp: Int = DEFAULT_HEIGHT_DP,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("appWidgetId", appWidgetId)
        .put("providerPackage", providerPackage)
        .put("providerClass", providerClass)
        .put("label", label)
        .put("heightDp", clampHeightDp(heightDp))

    companion object {
        const val MIN_HEIGHT_DP = 64
        const val MAX_HEIGHT_DP = 420
        const val DEFAULT_HEIGHT_DP = 140

        fun clampHeightDp(value: Int): Int = value.coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)

        fun fromJson(obj: JSONObject?): CustomWidgetItem? {
            obj ?: return null
            val widgetId = obj.optInt("appWidgetId", -1)
            val pkg = obj.optString("providerPackage", "")
            val cls = obj.optString("providerClass", "")
            if (widgetId < 0 || pkg.isBlank() || cls.isBlank()) return null
            return CustomWidgetItem(
                appWidgetId = widgetId,
                providerPackage = pkg,
                providerClass = cls,
                label = obj.optString("label", pkg),
                heightDp = clampHeightDp(obj.optInt("heightDp", DEFAULT_HEIGHT_DP)),
            )
        }

        fun encodeList(items: List<CustomWidgetItem>): String {
            val array = JSONArray()
            items.forEach { array.put(it.toJson()) }
            return array.toString()
        }

        fun decodeList(raw: String?): List<CustomWidgetItem> {
            if (raw.isNullOrBlank()) return emptyList()
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            val seenIds = HashSet<Int>(array.length())
            return buildList {
                for (i in 0 until array.length()) {
                    val item = fromJson(array.optJSONObject(i)) ?: continue
                    if (seenIds.add(item.appWidgetId)) {
                        add(item)
                    }
                }
            }
        }
    }
}
