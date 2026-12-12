/*
 * Header Doc:
 * - Purpose: Central font registry and bounded Typeface LRU asset cache (pinning Archia) with async daemon-thread font loading and negative failure caching.
 * - Used by: ClockView, HomeAdapter, SpacePageView, SearchOverlayView, AppPopupView, StyleFontSheetView, NiagaraControls, and all UI views.
 * - Dependencies: android.content.Context, android.graphics.Typeface, android.os.Handler, android.os.Looper, android.util.LruCache, java.util.concurrent.Executors, org.json.JSONArray, assets/fonts/manifest.json.
 * - Public entries: LauncherFonts (DEFAULT_FONT_ID, DEFAULT_FONT_LABEL, FontOption, ui, uiBold, resolve, resolveAsync, allFonts, labelFor).
 * - Side effects: Reads assets/fonts/manifest.json and font binaries from AssetManager into a bounded 24-entry LRU cache plus pinned default typeface; dispatches async font decodes on a single daemon executor and posts results to the main thread.
 */
package com.gomzen.launcher.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

object LauncherFonts {

    const val DEFAULT_FONT_ID = "archia-regular.ttf"
    const val DEFAULT_FONT_LABEL = "Archia"
    private const val MAX_CACHED_FONTS = 24

    data class FontOption(
        val id: String,
        val label: String,
    )

    @Volatile
    private var defaultTypeface: Typeface? = null
    private val typefaceCache = object : LruCache<String, Typeface>(MAX_CACHED_FONTS) {}
    private val failedFontIds = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var uiBoldCached: Typeface? = null
    @Volatile
    private var cachedOptions: List<FontOption>? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loaderExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "launcher-font-loader").apply { isDaemon = true }
    }

    /** Whole-launcher default UI typeface (archia-regular.ttf), pinned outside the LRU cache. */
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
        if (key == DEFAULT_FONT_ID) {
            defaultTypeface?.let { return it }
            val appCtx = context.applicationContext
            val loaded = runCatching {
                Typeface.createFromAsset(appCtx.assets, "fonts/$DEFAULT_FONT_ID")
            }.getOrNull()
            if (loaded != null) {
                defaultTypeface = loaded
                return loaded
            }
            return Typeface.SANS_SERIF
        }

        typefaceCache.get(key)?.let { return it }
        if (key in failedFontIds) {
            return ui(context)
        }

        val appCtx = context.applicationContext
        val loaded = runCatching {
            Typeface.createFromAsset(appCtx.assets, "fonts/$key")
        }.getOrNull()

        if (loaded != null) {
            typefaceCache.put(key, loaded)
            return loaded
        }

        failedFontIds.add(key)
        return ui(appCtx)
    }

    /**
     * Resolves a font asynchronously on a single daemon background thread and delivers on the main thread.
     * On cache hit (or known-failed font with cached default), invokes [onResult] synchronously immediately.
     */
    fun resolveAsync(context: Context, fontId: String?, onResult: (Typeface) -> Unit) {
        val key = fontId?.takeIf { it.isNotBlank() } ?: DEFAULT_FONT_ID
        if (key == DEFAULT_FONT_ID) {
            defaultTypeface?.let {
                onResult(it)
                return
            }
        } else {
            typefaceCache.get(key)?.let {
                onResult(it)
                return
            }
            if (key in failedFontIds) {
                defaultTypeface?.let {
                    onResult(it)
                    return
                }
            }
        }

        val appCtx = context.applicationContext
        loaderExecutor.execute {
            val tf = resolve(appCtx, key)
            mainHandler.post { onResult(tf) }
        }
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

        if (parsed.isNotEmpty()) {
            cachedOptions = parsed
            return parsed
        }
        return listOf(FontOption(DEFAULT_FONT_ID, DEFAULT_FONT_LABEL))
    }

    fun labelFor(context: Context, fontId: String?): String {
        val key = fontId?.takeIf { it.isNotBlank() } ?: DEFAULT_FONT_ID
        return allFonts(context).firstOrNull { it.id == key }?.label ?: DEFAULT_FONT_LABEL
    }
}
