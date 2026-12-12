/*
 * Header Doc:
 * - Purpose: Icon style configuration model (icon pack package, adaptive icon shape, Material You themed icons) with hardened JSON serialization.
 * - Used by: LauncherPrefs, IconLoader, IconStyleSheetView, SettingsSheetView, HomeActivity.
 * - Dependencies: org.json.JSONObject.
 * - Public entries: IconShape (SYSTEM, CIRCLE, SQUIRCLE, ROUNDED_SQUARE, TEARDROP, fromName), IconStyleConfig (toJson, fromJson).
 * - Side effects: None (pure data & JSON serialization).
 */
package com.gomzen.launcher.model

import org.json.JSONObject

enum class IconShape {
    SYSTEM,
    CIRCLE,
    SQUIRCLE,
    ROUNDED_SQUARE,
    TEARDROP,
    ;

    companion object {
        fun fromName(name: String?): IconShape =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}

data class IconStyleConfig(
    val iconPackPackage: String? = null,
    val shape: IconShape = IconShape.SYSTEM,
    val themedIcons: Boolean = false,
) {

    fun sanitized(): IconStyleConfig = copy(
        iconPackPackage = iconPackPackage?.trim()?.takeIf { it.isNotEmpty() },
    )

    fun toJson(): JSONObject = JSONObject().apply {
        val cleanPack = iconPackPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPack != null) {
            put(KEY_ICON_PACK_PACKAGE, cleanPack)
        }
        put(KEY_SHAPE, shape.name)
        put(KEY_THEMED_ICONS, themedIcons)
    }

    companion object {
        private const val KEY_ICON_PACK_PACKAGE = "iconPackPackage"
        private const val KEY_SHAPE = "shape"
        private const val KEY_THEMED_ICONS = "themedIcons"

        fun fromJson(raw: String?): IconStyleConfig {
            if (raw.isNullOrBlank()) return IconStyleConfig()
            return runCatching {
                val obj = JSONObject(raw)
                val pack = if (obj.isNull(KEY_ICON_PACK_PACKAGE)) {
                    null
                } else {
                    obj.optString(KEY_ICON_PACK_PACKAGE, "").trim().takeIf { it.isNotEmpty() }
                }
                val shapeName = if (obj.isNull(KEY_SHAPE)) null else obj.optString(KEY_SHAPE, "")
                IconStyleConfig(
                    iconPackPackage = pack,
                    shape = IconShape.fromName(shapeName),
                    themedIcons = obj.optBoolean(KEY_THEMED_ICONS, false),
                )
            }.getOrDefault(IconStyleConfig())
        }
    }
}
