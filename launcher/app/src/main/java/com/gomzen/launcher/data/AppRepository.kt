/*
 * Header Doc:
 * - Purpose: App inventory with work-profile awareness and quiet-mode control, stable user-serial app keys with legacy-hash key metadata for migration, serialized off-main reloading, background LauncherApps callbacks, managed-profile broadcast listening, icon cache invalidation, shortcuts, launch actions, and diacritic-folded search/sort helpers.
 * - Used by: LauncherApp (Koin), HomeActivity, SearchOverlayView, AppPopupView, SettingsSheetView, NiagaraState, SearchRankerTest, AppRepositoryWorkProfileTest, WorkProfileFilterTest, AppKeyMigrationTest.
 * - Dependencies: android.content.pm.LauncherApps, PackageManager, android.os.UserManager, android.os.HandlerThread, androidx.core.content.ContextCompat, IconLoader, kotlinx.coroutines, kotlinx.coroutines.sync.Mutex.
 * - Public entries: AppRepository (InstalledApp, apps, start, stop, reload, hasWorkProfile, isWorkProfilePaused, setWorkProfilePaused, find, launch, shortcutsFor, shortcutIcon, launchShortcut), sectionOf, sectionSortKey, foldForSearch, resolveFavoriteLabel, searchApps, recentApps, defaultFavoriteKeys.
 * - Side effects: Starts/stops a daemon HandlerThread for LauncherApps.Callback; registers/unregisters a non-exported BroadcastReceiver for managed-profile availability/unlock intents; requests managed-profile quiet mode via UserManager on API 28+; performs serialized LauncherApps/PackageManager/UserManager Binder queries on Dispatchers.IO; invalidates IconLoader on package events; launches activities/shortcuts.
 */
package com.gomzen.launcher.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App inventory. Uses LauncherApps — not PackageManager — because it is the only
 * API that returns the correct launcher activity per app, per user profile,
 * with the right icons and work-profile badges.
 */
class AppRepository(
    private val context: Context,
    private val iconLoader: IconLoader? = null,
) {

    data class InstalledApp(
        val key: String,
        val component: ComponentName,
        val label: String,
        val user: UserHandle,
        val firstInstallTime: Long = 0L,
        val isSystemApp: Boolean = false,
        val isWorkProfile: Boolean = false,
        val legacyKey: String = key,
    )

    private val launcherApps: LauncherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager: UserManager? = context.getSystemService(UserManager::class.java)
    private val reloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reloadMutex = Mutex()
    private val reloadPending = AtomicBoolean(false)

    private val lifecycleLock = Any()
    private var registered = false
    private var profileReceiverRegistered = false
    private var callbackThread: HandlerThread? = null
    private var callbackHandler: Handler? = null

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
            iconLoader?.invalidatePackage(packageName)
            reload()
        }

        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            iconLoader?.invalidatePackage(packageName)
            reload()
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            iconLoader?.invalidatePackage(packageName)
            reload()
        }

        override fun onPackagesAvailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) {
            packageNames.forEach { iconLoader?.invalidatePackage(it) }
            reload()
        }

        override fun onPackagesUnavailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) {
            packageNames.forEach { iconLoader?.invalidatePackage(it) }
            reload()
        }

        override fun onPackagesSuspended(packageNames: Array<String>?, user: UserHandle?) {
            packageNames?.forEach { iconLoader?.invalidatePackage(it) }
            reload()
        }

        override fun onPackagesUnsuspended(packageNames: Array<String>?, user: UserHandle?) {
            packageNames?.forEach { iconLoader?.invalidatePackage(it) }
            reload()
        }
    }

    private val profileReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_MANAGED_PROFILE_AVAILABLE,
                Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE,
                Intent.ACTION_MANAGED_PROFILE_UNLOCKED,
                -> reload()
            }
        }
    }

    fun start() {
        val shouldReload = synchronized(lifecycleLock) {
            val needsReload = if (!registered) {
                val thread = callbackThread?.takeIf { it.isAlive } ?: HandlerThread("AppRepoCallback").apply {
                    isDaemon = true
                    start()
                }
                val handler = Handler(thread.looper)
                callbackThread = thread
                callbackHandler = handler
                registered = runCatching {
                    launcherApps.registerCallback(callback, handler)
                    true
                }.getOrDefault(false)
                true
            } else {
                _apps.value.isEmpty()
            }
            if (!profileReceiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
                    addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
                    addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
                }
                profileReceiverRegistered = runCatching {
                    ContextCompat.registerReceiver(
                        context,
                        profileReceiver,
                        filter,
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    true
                }.getOrDefault(false)
            }
            needsReload
        }
        if (shouldReload) {
            reload()
        }
    }

    fun stop() {
        synchronized(lifecycleLock) {
            if (profileReceiverRegistered) {
                runCatching { context.unregisterReceiver(profileReceiver) }
                profileReceiverRegistered = false
            }
            if (registered) {
                runCatching { launcherApps.unregisterCallback(callback) }
                registered = false
            }
            callbackHandler?.removeCallbacksAndMessages(null)
            callbackHandler = null
            callbackThread?.quitSafely()
            callbackThread = null
        }
    }

    private fun workProfiles(): List<UserHandle> {
        val myUser = Process.myUserHandle()
        val profiles = runCatching { userManager?.userProfiles }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: runCatching { launcherApps.profiles }.getOrDefault(emptyList())
        return profiles.filter { it != myUser }
    }

    fun hasWorkProfile(): Boolean = workProfiles().isNotEmpty()

    fun isWorkProfilePaused(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val um = userManager ?: return false
        val workUsers = workProfiles()
        if (workUsers.isEmpty()) return false
        return workUsers.any { workUser ->
            runCatching { um.isQuietModeEnabled(workUser) }.getOrDefault(false)
        }
    }

    fun setWorkProfilePaused(paused: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val um = userManager ?: return false
        val workUsers = workProfiles()
        if (workUsers.isEmpty()) return false
        var anySuccess = false
        for (workUser in workUsers) {
            val changed = runCatching { um.requestQuietModeEnabled(paused, workUser) }.getOrDefault(false)
            if (changed) anySuccess = true
        }
        if (anySuccess) {
            reload()
        }
        return anySuccess
    }

    fun reload() {
        reloadPending.set(true)
        reloadScope.launch {
            if (!reloadMutex.tryLock()) return@launch
            try {
                while (reloadPending.getAndSet(false)) {
                    performReload()
                }
            } finally {
                reloadMutex.unlock()
            }
            if (reloadPending.get()) {
                reload()
            }
        }
    }

    private fun performReload() {
        val out = ArrayList<InstalledApp>(256)
        val pkgMeta = HashMap<String, Pair<Long, Boolean>>(256)
        val pm = context.packageManager
        val myUser = Process.myUserHandle()
        val loaded = runCatching {
            for (user in launcherApps.profiles) {
                val isWork = user != myUser
                val serial = runCatching { userManager?.getSerialNumberForUser(user) }
                    .getOrNull()
                    ?.takeIf { it >= 0L }
                    ?: user.hashCode().toLong()
                val legacyHash = user.hashCode()
                for (info in launcherApps.getActivityList(null, user)) {
                    val pkg = info.componentName.packageName
                    val (installTime, isSystem) = pkgMeta.getOrPut(pkg) {
                        runCatching {
                            val pi = pm.getPackageInfo(pkg, 0)
                            val sys = ((pi.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
                            pi.firstInstallTime to sys
                        }.getOrDefault(0L to false)
                    }
                    val flatComponent = info.componentName.flattenToString()
                    val stableKey = "a:$flatComponent#$serial"
                    val oldKey = "a:$flatComponent#$legacyHash"
                    out.add(
                        InstalledApp(
                            key = stableKey,
                            component = info.componentName,
                            label = info.label?.toString() ?: pkg,
                            user = user,
                            firstInstallTime = installTime,
                            isSystemApp = isSystem,
                            isWorkProfile = isWork,
                            legacyKey = oldKey,
                        )
                    )
                }
            }
        }
        if (loaded.isFailure && out.isEmpty() && _apps.value.isNotEmpty()) return
        out.sortWith(
            compareBy<InstalledApp>(
                { sectionSortKey(sectionOf(it.label)) },
                { foldForSearch(it.label) },
                { it.label.lowercase(Locale.ROOT) },
            )
        )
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
    val stripped = Normalizer.normalize(label, Normalizer.Form.NFD)
    val c = stripped.firstOrNull { it.isLetter() } ?: return '#'
    return c.uppercaseChar()
}

/**
 * Sort key for section headers so '#' always sorts after 'Z' (and after all letters),
 * rather than at ASCII 35 before 'A'.
 */
fun sectionSortKey(section: Char): Int = if (section == '#') Int.MAX_VALUE else section.code

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val WORD_DELIMITERS = Regex("[^\\p{L}\\p{N}]+")

/**
 * Normalize text for accent-insensitive, locale-independent matching by stripping
 * NFD combining diacritical marks and lowercasing with [Locale.ROOT].
 */
fun foldForSearch(text: String): String {
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
    return COMBINING_MARKS.replace(normalized, "").lowercase(Locale.ROOT)
}

fun resolveFavoriteLabel(
    app: AppRepository.InstalledApp,
    customLabels: Map<String, String>,
): String = customLabels[app.key]?.trim()?.takeIf { it.isNotEmpty() } ?: app.label

private fun matchLabelRank(labelFolded: String, q: String): Int? = when {
    labelFolded.startsWith(q) -> 0
    labelFolded.split(WORD_DELIMITERS).any { it.isNotEmpty() && it.startsWith(q) } -> 1
    labelFolded.contains(q) -> 2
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
    val q = foldForSearch(rawQuery.trim())
    if (q.isEmpty()) return emptyList()

    val scored = ArrayList<Pair<Int, AppRepository.InstalledApp>>()
    for (app in apps) {
        val labelFolded = foldForSearch(app.label)
        val origRank = matchLabelRank(labelFolded, q)
        val customRank = customLabels[app.key]
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { matchLabelRank(foldForSearch(it), q) }
        val pkgRank = if (app.component.packageName.lowercase(Locale.ROOT).contains(q)) 3 else null
        val rank = listOfNotNull(origRank, customRank, pkgRank).minOrNull() ?: continue
        scored.add(rank to app)
    }
    scored.sortWith(
        compareBy<Pair<Int, AppRepository.InstalledApp>>(
            { it.first },
            { foldForSearch(it.second.label) },
            { it.second.label.lowercase(Locale.ROOT) },
        )
    )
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
    .sortedWith(
        compareByDescending<AppRepository.InstalledApp> { it.firstInstallTime }
            .thenBy { foldForSearch(it.label) }
            .thenBy { it.label.lowercase(Locale.ROOT) }
    )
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
            val pkg = app.component.packageName.lowercase(Locale.ROOT)
            val lbl = foldForSearch(app.label)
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
