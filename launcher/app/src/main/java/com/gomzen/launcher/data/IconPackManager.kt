/*
 * Header Doc:
 * - Purpose: Discovers installed Android icon packs, lazily parses and caches appfilter.xml component mappings, and safely resolves pack drawables.
 * - Used by: LauncherApp (Koin), IconLoader, IconStyleSheetView, SettingsSheetView.
 * - Dependencies: android.content.ComponentName, android.content.pm.PackageManager, android.util.Xml, androidx.core.content.res.ResourcesCompat, org.xmlpull.v1.XmlPullParser.
 * - Public entries: IconPackInfo, IconPackManager (discoverIconPacks, labelFor, loadIcon, clearCache, parseAppFilterXml).
 * - Side effects: Queries PackageManager for icon pack themes and package resources; reads appfilter.xml from res/xml or assets; maintains synchronized in-memory lookup caches.
 */
package com.gomzen.launcher.data

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Xml
import androidx.core.content.res.ResourcesCompat
import org.xmlpull.v1.XmlPullParser

data class IconPackInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

class IconPackManager(private val context: Context) {

    private data class PackFilterIndex(
        val componentToDrawable: Map<String, String>,
        val packageFallbackToDrawable: Map<String, String>,
    )

    private val appContext: Context = context.applicationContext ?: context
    private val pm: PackageManager = appContext.packageManager
    private val cacheLock = Any()
    private val filterCache = HashMap<String, PackFilterIndex>()

    fun discoverIconPacks(): List<IconPackInfo> {
        val selfPackage = appContext.packageName
        val discovered = LinkedHashMap<String, IconPackInfo>()

        for (action in ICON_PACK_INTENT_ACTIONS) {
            val matches = queryActivitiesCompat(Intent(action))
            for (info in matches) {
                val pkg = info.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: continue
                if (pkg == selfPackage || pkg in discovered) continue

                val label = runCatching {
                    info.loadLabel(pm)?.toString()?.trim().orEmpty()
                }.getOrDefault("").ifEmpty { labelFor(pkg) ?: pkg }

                val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                discovered[pkg] = IconPackInfo(
                    packageName = pkg,
                    label = label,
                    icon = icon,
                )
            }
        }

        return discovered.values.sortedWith(
            Comparator { a, b ->
                val byLabel = String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label)
                if (byLabel != 0) byLabel else a.packageName.compareTo(b.packageName)
            },
        )
    }

    fun labelFor(packageName: String?): String? {
        val cleanPkg = packageName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(cleanPkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(cleanPkg, 0)
            }
            pm.getApplicationLabel(appInfo)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun loadIcon(packPackage: String, component: ComponentName): Drawable? {
        val cleanPack = packPackage.trim()
        if (cleanPack.isEmpty()) return null

        val packRes = runCatching { pm.getResourcesForApplication(cleanPack) }.getOrNull()
            ?: return null
        val index = getOrLoadFilterIndex(cleanPack, packRes)

        val pkg = component.packageName
        val cls = component.className
        val exactKey = "ComponentInfo{$pkg/$cls}"
        val shortKey = if (cls.startsWith(pkg) && cls.length > pkg.length) {
            "ComponentInfo{$pkg/${cls.removePrefix(pkg)}}"
        } else {
            null
        }

        val drawableName = index.componentToDrawable[exactKey]
            ?: shortKey?.let { index.componentToDrawable[it] }
            ?: index.packageFallbackToDrawable[pkg]
            ?: return null

        return resolveDrawable(packRes, cleanPack, drawableName)
    }

    fun clearCache() {
        synchronized(cacheLock) {
            filterCache.clear()
        }
    }

    private fun getOrLoadFilterIndex(packPackage: String, packRes: Resources): PackFilterIndex {
        synchronized(cacheLock) {
            filterCache[packPackage]?.let { return it }
        }

        val componentMap = loadAppFilterMap(packPackage, packRes)
        val packageFallback = LinkedHashMap<String, String>()
        for ((componentKey, drawableName) in componentMap) {
            val pkg = extractPackageFromComponentInfo(componentKey) ?: continue
            packageFallback.putIfAbsent(pkg, drawableName)
        }
        val built = PackFilterIndex(
            componentToDrawable = componentMap,
            packageFallbackToDrawable = packageFallback,
        )

        synchronized(cacheLock) {
            filterCache[packPackage] = built
        }
        return built
    }

    @SuppressLint("DiscouragedApi")
    private fun loadAppFilterMap(packPackage: String, packRes: Resources): Map<String, String> {
        val xmlResId = runCatching {
            packRes.getIdentifier(APPFILTER_NAME, "xml", packPackage)
        }.getOrDefault(0)

        if (xmlResId != 0) {
            val fromXml = runCatching {
                val parser = packRes.getXml(xmlResId)
                try {
                    parseAppFilterXml(parser)
                } finally {
                    parser.close()
                }
            }.getOrNull()
            if (!fromXml.isNullOrEmpty()) return fromXml
        }

        return runCatching {
            packRes.assets.open(APPFILTER_ASSET_FILE).use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, "UTF-8")
                parseAppFilterXml(parser)
            }
        }.getOrDefault(emptyMap())
    }

    @SuppressLint("DiscouragedApi")
    private fun resolveDrawable(
        packRes: Resources,
        packPackage: String,
        drawableName: String,
    ): Drawable? = runCatching {
        val resId = packRes.getIdentifier(drawableName, "drawable", packPackage)
            .takeIf { it != 0 }
            ?: packRes.getIdentifier(drawableName, "mipmap", packPackage)
        if (resId == 0) return@runCatching null

        ResourcesCompat.getDrawable(packRes, resId, null)
            ?: packRes.getDrawable(resId, null)
    }.getOrNull()

    private fun queryActivitiesCompat(intent: Intent): List<ResolveInfo> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val APPFILTER_NAME = "appfilter"
        private const val APPFILTER_ASSET_FILE = "appfilter.xml"
        private const val COMPONENT_PREFIX = "ComponentInfo{"

        private val ICON_PACK_INTENT_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.gau.go.launcherex.theme",
            "com.anddoes.launcher.THEME",
        )

        fun parseAppFilterXml(parser: XmlPullParser): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            runCatching {
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG && parser.name.equals("item", ignoreCase = true)) {
                        val component = parser.getAttributeValue(null, "component")?.trim()
                        val drawable = parser.getAttributeValue(null, "drawable")?.trim()
                        if (!component.isNullOrEmpty() &&
                            !drawable.isNullOrEmpty() &&
                            isValidComponentInfo(component)
                        ) {
                            result[component] = drawable
                        }
                    }
                    eventType = parser.next()
                }
            }
            return result
        }

        private fun isValidComponentInfo(component: String): Boolean {
            if (!component.startsWith(COMPONENT_PREFIX) || !component.endsWith("}")) return false
            val inner = component.substring(COMPONENT_PREFIX.length, component.length - 1)
            val slash = inner.indexOf('/')
            if (slash <= 0 || slash >= inner.lastIndex) return false
            val pkg = inner.substring(0, slash)
            val cls = inner.substring(slash + 1)
            return pkg.isNotBlank() && cls.isNotBlank() && !pkg.contains('/') && !cls.contains('/')
        }

        private fun extractPackageFromComponentInfo(component: String): String? {
            if (!component.startsWith(COMPONENT_PREFIX) || !component.endsWith("}")) return null
            val slash = component.indexOf('/', COMPONENT_PREFIX.length)
            if (slash <= COMPONENT_PREFIX.length) return null
            return component.substring(COMPONENT_PREFIX.length, slash).takeIf { it.isNotBlank() }
        }
    }
}
