/*
 * Header Doc:
 * - Purpose: Manages AppWidgetHost lifecycle, multi-profile API-guarded provider discovery/grouping, widget binding/configuration, and cached host views.
 * - Used by: HomeActivity, HomeAdapter, WidgetPickerSheetView, SpacePageView, WidgetHostManagerTest, AppRepositoryWorkProfileTest.
 * - Dependencies: android.appwidget.AppWidgetHost, android.appwidget.AppWidgetManager, android.content.pm.LauncherApps, android.content.pm.PackageManager, android.os.UserManager, CustomWidgetItem, LauncherWidgetHostView.
 * - Public entries: WidgetHostManager (loadAvailableWidgets, loadGroupedWidgets, ...), WidgetOption, WidgetAppGroup, HOST_ID.
 * - Side effects: Starts/stops AppWidgetHost listening, allocates/deletes system appWidgetIds, queries widget providers across user profiles, binds widgets, updates widget size IPC.
 */
package id.sanja.launcher.widget

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.SizeF
import id.sanja.launcher.model.CustomWidgetItem
import kotlin.math.roundToInt

class WidgetHostManager(private val context: Context) {

    data class WidgetOption(
        val providerInfo: AppWidgetProviderInfo,
        val label: String,
        val dimensionsText: String,
        val defaultHeightDp: Int,
    )

    data class WidgetAppGroup(
        val packageName: String,
        val appLabel: String,
        val appIcon: Drawable?,
        val widgets: List<WidgetOption>,
    )

    private val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context)
    private val appWidgetHost: AppWidgetHost = object : AppWidgetHost(context.applicationContext, HOST_ID) {
        override fun onCreateView(
            ctx: Context,
            appWidgetId: Int,
            appWidget: AppWidgetProviderInfo?,
        ): AppWidgetHostView = LauncherWidgetHostView(ctx)
    }
    private val viewCache = HashMap<Int, LauncherWidgetHostView>()
    private var listening = false

    fun startListening() {
        if (listening) return
        runCatching {
            appWidgetHost.startListening()
            listening = true
        }
    }

    fun stopListening() {
        if (!listening) return
        runCatching {
            appWidgetHost.stopListening()
        }
        listening = false
    }

    fun clearViewCache() {
        viewCache.clear()
    }

    fun removeCachedView(appWidgetId: Int) {
        viewCache.remove(appWidgetId)
    }

    fun allocateAppWidgetId(): Int = appWidgetHost.allocateAppWidgetId()

    fun deleteAppWidgetId(appWidgetId: Int) {
        viewCache.remove(appWidgetId)
        runCatching { appWidgetHost.deleteAppWidgetId(appWidgetId) }
    }

    fun bindIfAllowed(appWidgetId: Int, provider: AppWidgetProviderInfo): Boolean {
        return runCatching {
            appWidgetManager.bindAppWidgetIdIfAllowed(
                appWidgetId,
                provider.profile,
                provider.provider,
                null,
            )
        }.getOrDefault(false)
    }

    fun buildBindIntent(appWidgetId: Int, provider: AppWidgetProviderInfo): Intent {
        return Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, provider.profile)
        }
    }

    fun requiresConfiguration(provider: AppWidgetProviderInfo): Boolean {
        if (provider.configure == null) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val optional = (provider.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0
            if (optional) return false
        }
        return true
    }

    fun startConfigure(activity: Activity, appWidgetId: Int, requestCode: Int): Boolean {
        return runCatching {
            appWidgetHost.startAppWidgetConfigureActivityForResult(
                activity,
                appWidgetId,
                0,
                requestCode,
                null,
            )
            true
        }.getOrDefault(false)
    }

    fun providerInfo(appWidgetId: Int): AppWidgetProviderInfo? =
        runCatching { appWidgetManager.getAppWidgetInfo(appWidgetId) }.getOrNull()

    fun defaultHeightDp(provider: AppWidgetProviderInfo): Int {
        val rawDp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && provider.targetCellHeight > 0) {
            provider.targetCellHeight * CELL_APPROX_DP
        } else {
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            (provider.minHeight / density).roundToInt()
        }
        return CustomWidgetItem.clampHeightDp(if (rawDp > 0) rawDp else CustomWidgetItem.DEFAULT_HEIGHT_DP)
    }

    fun loadAvailableWidgets(): List<AppWidgetProviderInfo> {
        val userManager = context.getSystemService(UserManager::class.java)
        val profiles = runCatching { userManager?.userProfiles }
            .getOrNull()
            ?.filterNotNull()
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(Process.myUserHandle())

        val seen = HashSet<Pair<ComponentName, UserHandle>>()
        val providers = ArrayList<AppWidgetProviderInfo>()
        for (profile in profiles) {
            val perProfile = runCatching {
                appWidgetManager.getInstalledProvidersForProfile(profile)
            }.getOrDefault(emptyList())
            for (info in perProfile) {
                val component = info.provider ?: continue
                val infoProfile = runCatching { info.profile }.getOrNull() ?: profile
                if (seen.add(component to infoProfile)) {
                    providers.add(info)
                }
            }
        }
        return providers
    }

    fun loadGroupedWidgets(): List<WidgetAppGroup> {
        val pm = context.packageManager
        val providers = loadAvailableWidgets()

        val grouped = LinkedHashMap<String, MutableList<WidgetOption>>()
        for (info in providers) {
            val pkg = info.provider?.packageName ?: continue
            val label = runCatching { info.loadLabel(pm).toString() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: info.provider.shortClassName.substringAfterLast('.')
            val option = WidgetOption(
                providerInfo = info,
                label = label,
                dimensionsText = formatDimensions(info),
                defaultHeightDp = defaultHeightDp(info),
            )
            grouped.getOrPut(pkg) { ArrayList() }.add(option)
        }

        val launcherApps = context.getSystemService(LauncherApps::class.java)
        return grouped.entries.mapNotNull { (pkg, widgets) ->
            val appInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
            }.getOrNull() ?: widgets.firstNotNullOfOrNull { option ->
                val profile = runCatching { option.providerInfo.profile }.getOrNull() ?: return@firstNotNullOfOrNull null
                runCatching { launcherApps?.getApplicationInfo(pkg, 0, profile) }.getOrNull()
            }
            val appLabel = appInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            val appIcon = runCatching { appInfo?.loadIcon(pm) }.getOrNull()
            WidgetAppGroup(
                packageName = pkg,
                appLabel = appLabel,
                appIcon = appIcon,
                widgets = widgets.sortedBy { it.label.lowercase() },
            )
        }.sortedBy { it.appLabel.lowercase() }
    }

    fun loadWidgetPreview(providerInfo: AppWidgetProviderInfo): Drawable? {
        val dpi = context.resources.displayMetrics.densityDpi
        return runCatching {
            providerInfo.loadPreviewImage(context, dpi)
                ?: providerInfo.loadIcon(context, dpi)
        }.getOrNull()
    }

    fun getOrCreateView(item: CustomWidgetItem): LauncherWidgetHostView? =
        getOrCreateView(item.appWidgetId)

    fun getOrCreateView(appWidgetId: Int): LauncherWidgetHostView? {
        val existing = viewCache[appWidgetId]
        if (existing != null) return existing
        val info = providerInfo(appWidgetId) ?: return null
        val hostView = runCatching {
            appWidgetHost.createView(context.applicationContext, appWidgetId, info) as? LauncherWidgetHostView
        }.getOrNull() ?: return null
        viewCache[appWidgetId] = hostView
        return hostView
    }

    fun defaultGridSpan(
        provider: AppWidgetProviderInfo,
        gridCols: Int,
        gridRows: Int,
    ): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val rawCols = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && provider.targetCellWidth > 0) {
            provider.targetCellWidth
        } else {
            ((provider.minWidth / density) / CELL_APPROX_DP).roundToInt().coerceAtLeast(1)
        }
        val rawRows = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && provider.targetCellHeight > 0) {
            provider.targetCellHeight
        } else {
            ((provider.minHeight / density) / CELL_APPROX_DP).roundToInt().coerceAtLeast(1)
        }
        return rawCols.coerceIn(1, gridCols) to rawRows.coerceIn(1, gridRows)
    }

    fun updateViewSize(view: LauncherWidgetHostView, widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val wDp = (widthPx / density).roundToInt().coerceAtLeast(100)
        val hDp = (heightPx / density).roundToInt().coerceAtLeast(CustomWidgetItem.MIN_HEIGHT_DP)
        val sizePair = wDp to hDp
        if (view.lastUpdatedSizeDp == sizePair) return
        view.lastUpdatedSizeDp = sizePair
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                view.updateAppWidgetSize(Bundle.EMPTY, listOf(SizeF(wDp.toFloat(), hDp.toFloat())))
            } else {
                @Suppress("DEPRECATION")
                view.updateAppWidgetSize(null, wDp, hDp, wDp, hDp)
            }
        }
    }

    private fun formatDimensions(info: AppWidgetProviderInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.targetCellWidth > 0 && info.targetCellHeight > 0) {
            return "${info.targetCellWidth}\u00D7${info.targetCellHeight}"
        }
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val cols = ((info.minWidth / density) / CELL_APPROX_DP).roundToInt().coerceIn(1, 5)
        val rows = ((info.minHeight / density) / CELL_APPROX_DP).roundToInt().coerceIn(1, 5)
        return "$cols\u00D7$rows"
    }

    companion object {
        const val HOST_ID = 0x475A
        private const val CELL_APPROX_DP = 72
    }
}
