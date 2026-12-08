package id.sanja.launcher.data

import android.content.Context
import android.graphics.drawable.Drawable
import android.content.pm.LauncherApps
import android.util.LruCache

/**
 * Icon cache. getBadgedIcon() is the only call that gives you the adaptive icon
 * *and* the work-profile badge, and it is far too slow for onBindViewHolder —
 * so it runs once per key and lives here until the package changes.
 */
class IconLoader(context: Context) {

    private val launcherApps: LauncherApps = context.getSystemService(LauncherApps::class.java)
    private val density: Int = context.resources.displayMetrics.densityDpi
    private val cache = LruCache<String, Drawable>(512)

    fun iconFor(app: AppRepository.InstalledApp): Drawable? {
        cache.get(app.key)?.let { return it }

        val drawable = runCatching {
            launcherApps.getActivityList(app.component.packageName, app.user)
                .firstOrNull { it.componentName == app.component }
                ?.getBadgedIcon(density)
        }.getOrNull()

        if (drawable != null) cache.put(app.key, drawable)
        return drawable
    }

    fun invalidate(key: String) {
        cache.remove(key)
    }
}
