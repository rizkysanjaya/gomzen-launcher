/*
 * Header Doc:
 * - Purpose: Caches badged adaptive app icons with dynamic display density, cloned mutable Drawables, package invalidation, and background prewarming.
 * - Used by: LauncherApp (Koin), AppRepository, HomeActivity, HomeAdapter, SearchOverlayView, AppPopupView, SpacePageView, SettingsSheetView.
 * - Dependencies: android.content.pm.LauncherApps, android.util.LruCache, kotlinx.coroutines.
 * - Public entries: IconLoader (iconFor, prewarm, invalidate, invalidatePackage).
 * - Side effects: Queries LauncherApps for badged icons; caches Drawables in memory; runs optional prewarm work on Dispatchers.IO.
 */
package id.sanja.launcher.data

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Icon cache. getBadgedIcon() is the only call that gives you the adaptive icon
 * *and* the work-profile badge, and it is far too slow for onBindViewHolder —
 * so it runs once per key and lives here until the package changes.
 */
class IconLoader(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val launcherApps: LauncherApps = appContext.getSystemService(LauncherApps::class.java)
    private val cache = LruCache<String, Drawable>(512)
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prewarmLock = Any()
    private var prewarmJob: Job? = null

    @Volatile
    private var cachedDensityDpi: Int = currentDensityDpi()

    fun iconFor(app: AppRepository.InstalledApp): Drawable? {
        ensureDensityUpToDate()
        cache.get(app.key)?.let { return cloneDrawable(it) }

        val drawable = loadIntoCache(app) ?: return null
        return cloneDrawable(drawable)
    }

    fun prewarm(apps: List<AppRepository.InstalledApp>) {
        if (apps.isEmpty()) return
        val snapshot = apps.toList()
        synchronized(prewarmLock) {
            prewarmJob?.cancel()
            prewarmJob = prewarmScope.launch {
                ensureDensityUpToDate()
                for (app in snapshot) {
                    if (!isActive) break
                    if (cache.get(app.key) == null) {
                        loadIntoCache(app)
                    }
                }
            }
        }
    }

    fun invalidate(key: String) {
        cache.remove(key)
    }

    fun invalidatePackage(packageName: String) {
        if (packageName.isEmpty()) return
        val prefix = "a:$packageName/"
        for (key in cache.snapshot().keys) {
            if (key.startsWith(prefix)) {
                cache.remove(key)
            }
        }
    }

    private fun loadIntoCache(app: AppRepository.InstalledApp): Drawable? {
        val density = currentDensityDpi()
        val drawable = runCatching {
            launcherApps.getActivityList(app.component.packageName, app.user)
                .firstOrNull { it.componentName == app.component }
                ?.getBadgedIcon(density)
        }.getOrNull() ?: return null

        cache.put(app.key, drawable)
        return drawable
    }

    private fun currentDensityDpi(): Int = appContext.resources.displayMetrics.densityDpi

    private fun ensureDensityUpToDate() {
        val current = currentDensityDpi()
        if (current != cachedDensityDpi) {
            cachedDensityDpi = current
            cache.evictAll()
        }
    }

    private fun cloneDrawable(drawable: Drawable): Drawable =
        drawable.constantState?.newDrawable(appContext.resources)?.mutate() ?: drawable
}
