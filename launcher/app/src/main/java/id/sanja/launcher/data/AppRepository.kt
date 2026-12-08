/*
 * Header Doc:
 * - Purpose: App inventory, shortcuts, launch actions, and pure search/recent/favorite helpers.
 * - Used by: LauncherApp (Koin), HomeActivity, SearchOverlayView, AppPopupView, SettingsSheetView.
 * - Dependencies: android.content.pm.LauncherApps, PackageManager, kotlinx.coroutines.flow.StateFlow.
 * - Public entries: AppRepository (InstalledApp, apps, start, stop, reload, find, launch, shortcutsFor, shortcutIcon, launchShortcut), sectionOf, resolveFavoriteLabel, searchApps, recentApps, defaultFavoriteKeys.
 * - Side effects: Registers LauncherApps.Callback; queries LauncherApps/PackageManager; launches activities/shortcuts.
 */
package id.sanja.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.UserHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * App inventory. Uses LauncherApps — not PackageManager — because it is the only
 * API that returns the correct launcher activity per app, per user profile,
 * with the right icons and work-profile badges.
 */
class AppRepository(private val context: Context) {

    data class InstalledApp(
        val key: String,
        val component: ComponentName,
        val label: String,
        val user: UserHandle,
        val firstInstallTime: Long = 0L,
        val isSystemApp: Boolean = false,
    )

    private val launcherApps: LauncherApps = context.getSystemService(LauncherApps::class.java)

    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val apps: StateFlow<List<InstalledApp>> = _apps

    @Volatile
    private var index: Map<String, InstalledApp> = emptyMap()

    /**
     * Runtime callback, not a manifest receiver. PACKAGE_ADDED broadcasts are
     * throttled and unreliable; this is the supported path for launchers.
     */
    private val callback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) {
            reload()
        }

        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            reload()
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            reload()
        }

        override fun onPackagesAvailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) {
            reload()
        }

        override fun onPackagesUnavailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) {
            reload()
        }
    }

    fun start() {
        runCatching { launcherApps.registerCallback(callback) }
        reload()
    }

    fun stop() {
        runCatching { launcherApps.unregisterCallback(callback) }
    }

    fun reload() {
        val out = ArrayList<InstalledApp>(256)
        val pkgMeta = HashMap<String, Pair<Long, Boolean>>(256)
        val pm = context.packageManager
        runCatching {
            for (user in launcherApps.profiles) {
                for (info in launcherApps.getActivityList(null, user)) {
                    val pkg = info.componentName.packageName
                    val (installTime, isSystem) = pkgMeta.getOrPut(pkg) {
                        runCatching {
                            val pi = pm.getPackageInfo(pkg, 0)
                            val sys = ((pi.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
                            pi.firstInstallTime to sys
                        }.getOrDefault(0L to false)
                    }
                    val key = "a:" + info.componentName.flattenToString() + "#" + user.hashCode()
                    out.add(
                        InstalledApp(
                            key = key,
                            component = info.componentName,
                            label = info.label?.toString() ?: pkg,
                            user = user,
                            firstInstallTime = installTime,
                            isSystemApp = isSystem,
                        )
                    )
                }
            }
        }
        out.sortWith(compareBy({ sectionOf(it.label) }, { it.label.lowercase() }))
        index = out.associateBy { it.key }
        _apps.value = out
    }

    fun find(key: String): InstalledApp? = index[key]

    /** Launch through LauncherApps so work profiles and the launch animation work. */
    fun launch(app: InstalledApp, sourceBounds: Rect?, options: Bundle?) {
        runCatching { launcherApps.startMainActivity(app.component, app.user, sourceBounds, options) }
    }

    fun shortcutsFor(app: InstalledApp, maxCount: Int = 4): List<ShortcutInfo> {
        val permitted = runCatching { launcherApps.hasShortcutHostPermission() }.getOrDefault(false)
        if (!permitted) return emptyList()
        val query = LauncherApps.ShortcutQuery().apply {
            setPackage(app.component.packageName)
            setActivity(app.component)
            setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
            )
        }
        return runCatching {
            launcherApps.getShortcuts(query, app.user)
                .orEmpty()
                .filter { it.isEnabled }
                .sortedBy { it.rank }
                .take(maxCount)
        }.getOrDefault(emptyList())
    }

    fun shortcutIcon(shortcut: ShortcutInfo, densityDpi: Int): Drawable? =
        runCatching { launcherApps.getShortcutIconDrawable(shortcut, densityDpi) }.getOrNull()

    fun launchShortcut(shortcut: ShortcutInfo, bounds: Rect?, opts: Bundle?) {
        runCatching { launcherApps.startShortcut(shortcut, bounds, opts) }
    }
}

/**
 * Section letter for a label. Accents are stripped first, so "Échecs" files under
 * E and not under a combining mark. Non-alphabetic scripts fall through as their
 * own letter; everything else lands in '#'.
 */
fun sectionOf(label: String): Char {
    val stripped = java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFD)
    val c = stripped.firstOrNull { it.isLetter() } ?: return '#'
    return c.uppercaseChar()
}

private val WORD_DELIMITERS = Regex("[^\\p{L}\\p{N}]+")

fun resolveFavoriteLabel(
    app: AppRepository.InstalledApp,
    customLabels: Map<String, String>,
): String = customLabels[app.key]?.trim()?.takeIf { it.isNotEmpty() } ?: app.label

private fun matchLabelRank(labelLower: String, q: String): Int? = when {
    labelLower.startsWith(q) -> 0
    labelLower.split(WORD_DELIMITERS).any { it.isNotEmpty() && it.startsWith(q) } -> 1
    labelLower.contains(q) -> 2
    else -> null
}

/**
 * Rank matching apps by relevance (checking both custom favorite label and original label):
 *   0 = label starts with query
 *   1 = any word in label starts with query
 *   2 = label contains query
 *   3 = package name contains query
 */
fun searchApps(
    apps: List<AppRepository.InstalledApp>,
    rawQuery: String,
    customLabels: Map<String, String> = emptyMap(),
): List<AppRepository.InstalledApp> {
    val q = rawQuery.trim().lowercase()
    if (q.isEmpty()) return emptyList()

    val scored = ArrayList<Pair<Int, AppRepository.InstalledApp>>()
    for (app in apps) {
        val labelLower = app.label.lowercase()
        val origRank = matchLabelRank(labelLower, q)
        val customRank = customLabels[app.key]
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { matchLabelRank(it.lowercase(), q) }
        val pkgRank = if (app.component.packageName.lowercase().contains(q)) 3 else null
        val rank = listOfNotNull(origRank, customRank, pkgRank).minOrNull() ?: continue
        scored.add(rank to app)
    }
    scored.sortWith(compareBy<Pair<Int, AppRepository.InstalledApp>>({ it.first }, { it.second.label.lowercase() }))
    return scored.map { it.second }
}

/**
 * Most recently installed apps, newest first, excluding [excludePackage].
 */
fun recentApps(
    apps: List<AppRepository.InstalledApp>,
    excludePackage: String,
    maxCount: Int = 8,
): List<AppRepository.InstalledApp> = apps
    .asSequence()
    .filter { it.component.packageName != excludePackage && it.firstInstallTime > 0L }
    .sortedWith(compareByDescending<AppRepository.InstalledApp> { it.firstInstallTime }.thenBy { it.label.lowercase() })
    .take(maxCount)
    .toList()

private val PRIORITY_BUCKETS: List<List<String>> = listOf(
    listOf("dialer", "phone", "telecom"),
    listOf("messaging", "messages", "mms", "sms"),
    listOf("chrome", "browser", "firefox", "brave"),
    listOf("camera"),
    listOf("photos", "gallery"),
    listOf("calendar"),
    listOf("deskclock", "clock"),
    listOf("settings"),
)

/**
 * Pick an ergonomic starter Favorites list (Phone, Messages, Browser, Camera, Photos, Calendar...)
 * while excluding [excludePackage] and filling with remaining apps if fewer than 4 matched.
 */
fun defaultFavoriteKeys(
    apps: List<AppRepository.InstalledApp>,
    excludePackage: String,
    maxCount: Int = 6,
): List<String> {
    val candidates = apps.filter { it.component.packageName != excludePackage }
    val picked = ArrayList<String>(maxCount)
    val seen = HashSet<String>()

    for (tokens in PRIORITY_BUCKETS) {
        if (picked.size >= maxCount) break
        val match = candidates.firstOrNull { app ->
            if (app.key in seen) return@firstOrNull false
            val pkg = app.component.packageName.lowercase()
            val lbl = app.label.lowercase()
            tokens.any { t -> pkg.contains(t) || lbl == t || lbl.contains(t) }
        }
        if (match != null) {
            picked.add(match.key)
            seen.add(match.key)
        }
    }

    if (picked.size < 4) {
        for (app in candidates) {
            if (picked.size >= maxCount) break
            if (seen.add(app.key)) picked.add(app.key)
        }
    }
    return picked
}
