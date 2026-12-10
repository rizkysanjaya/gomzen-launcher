/*
 * Header Doc:
 * - Purpose: Central font registry and Typeface asset cache defaulting the entire launcher UI to archia-regular.ttf.
 * - Used by: ClockView, HomeAdapter, SpacePageView, SearchOverlayView, AppPopupView, StyleFontSheetView, NiagaraControls, and all UI views.
 * - Dependencies: android.content.Context, android.graphics.Typeface, org.json.JSONArray, assets/fonts/manifest.json.
 * - Public entries: LauncherFonts (DEFAULT_FONT_ID, FontOption, ui, uiBold, resolve, allFonts, labelFor).
 * - Side effects: Reads assets/fonts/manifest.json and font binaries from AssetManager into an in-memory cache.
 */
package id.sanja.launcher.ui

import android.content.Context
import android.graphics.Typeface
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

object LauncherFonts {

    const val DEFAULT_FONT_ID = "archia-regular.ttf"
    const val DEFAULT_FONT_LABEL = "Archia"

    data class FontOption(
        val id: String,
        val label: String,
    )

    private val typefaceCache = ConcurrentHashMap<String, Typeface>()
    @Volatile
    private var uiBoldCached: Typeface? = null
    @Volatile
    private var cachedOptions: List<FontOption>? = null

    /** Whole-launcher default UI typeface (archia-regular.ttf). */
    fun ui(context: Context): Typeface = resolve(context, DEFAULT_FONT_ID)

    /** Bold variant derived from archia-regular.ttf for high-emphasis glyphs. */
    fun uiBold(context: Context): Typeface {
        uiBoldCached?.let { return it }
        val bold = Typeface.create(ui(context), Typeface.BOLD)
        uiBoldCached = bold
        return bold
    }

    /** Resolves a staged asset font id from assets/fonts/, falling back safely to Archia. */
    fun resolve(context: Context, fontId: String?): Typeface {
        val key = fontId?.takeIf { it.isNotBlank() } ?: DEFAULT_FONT_ID
        typefaceCache[key]?.let { return it }

        val appCtx = context.applicationContext
        val loaded = runCatching {
            Typeface.createFromAsset(appCtx.assets, "fonts/$key")
        }.getOrNull()

        if (loaded != null) {
            typefaceCache[key] = loaded
            return loaded
        }

        if (key != DEFAULT_FONT_ID) {
            return ui(appCtx)
        }
        return Typeface.SANS_SERIF
    }

    /** Returns all available fonts from assets/fonts/manifest.json (Archia first, then A–Z). */
    fun allFonts(context: Context): List<FontOption> {
        cachedOptions?.let { return it }
        val appCtx = context.applicationContext
        val parsed = runCatching {
            val raw = appCtx.assets.open("fonts/manifest.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            val list = ArrayList<FontOption>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    list.add(FontOption(id = id, label = name))
                }
            }
            list
        }.getOrDefault(emptyList())

        val result = if (parsed.isNotEmpty()) {
            parsed
        } else {
            listOf(FontOption(DEFAULT_FONT_ID, DEFAULT_FONT_LABEL))
        }
        cachedOptions = result
        return result
    }

    fun labelFor(context: Context, fontId: String?): String {
        val key = fontId?.takeIf { it.isNotBlank() } ?: DEFAULT_FONT_ID
        return allFonts(context).firstOrNull { it.id == key }?.label ?: DEFAULT_FONT_LABEL
    }
}
