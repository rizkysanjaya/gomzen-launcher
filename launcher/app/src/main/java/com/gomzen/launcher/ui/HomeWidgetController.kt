/*
 * Header Doc:
 * - Purpose: Owns widget bind, configuration, placement commit, orphan ID reconciliation, and process-death state persistence for Home and Space widgets.
 * - Used by: HomeActivity.
 * - Dependencies: WidgetHostManager, LauncherPrefs, CustomWidgetItem, SpacePageModel (SpacePageConfig, SpaceItem, PlacementMode), android.app.Activity, android.appwidget.AppWidgetManager, android.content.Context, android.content.Intent, android.graphics.RectF, android.os.Bundle, org.json.JSONObject.
 * - Public entries: HomeWidgetController (WidgetTarget, Callbacks, pendingWidgetTarget, saveInstanceState, restoreInstanceState, handleWidgetOptionSelected, onBindResult, onConfigureResult, commitCustomWidget, commitSpaceWidget, reconcileOrphans).
 * - Side effects: Allocates and deletes system appWidgetIds via WidgetHostManager, launches external bind/configure intents, persists custom and Space widgets via LauncherPrefs, reconciles orphan appWidgetIds on startup, and persists pending widget state in Bundle across process death.
 */
package com.gomzen.launcher.ui

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.Bundle
import com.gomzen.launcher.data.LauncherPrefs
import com.gomzen.launcher.model.CustomWidgetItem
import com.gomzen.launcher.model.PlacementMode
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpacePageConfig
import com.gomzen.launcher.widget.WidgetHostManager
import org.json.JSONObject
import kotlin.math.roundToInt

class HomeWidgetController(
    private val context: Context,
    private val widgetHostManager: WidgetHostManager,
    private val prefs: LauncherPrefs,
    private val launchBindIntent: (Intent) -> Unit,
    private val launchConfigureIntent: (Intent) -> Unit,
    private val callbacks: Callbacks,
) {

    sealed interface WidgetTarget {
        data object Home : WidgetTarget
        data class Space(
            val spaceId: String,
            val tapXFrac: Float,
            val tapYFrac: Float,
        ) : WidgetTarget
    }

    interface Callbacks {
        fun onCustomWidgetCommitted(item: CustomWidgetItem)
        fun onSpaceWidgetCommitted(updatedPage: SpacePageConfig)
        fun onWidgetBindFailed()
    }

    var pendingWidgetTarget: WidgetTarget = WidgetTarget.Home

    private var pendingBindWidgetId: Int = -1
    private var pendingBindLabel: String? = null
    private var pendingBindHeightDp: Int? = null
    private var pendingBindTarget: WidgetTarget = WidgetTarget.Home

    private var pendingConfigureWidgetId: Int = -1
    private var pendingConfigureItem: CustomWidgetItem? = null
    private var pendingConfigureTarget: WidgetTarget = WidgetTarget.Home
    private var pendingConfigureGridSpan: Pair<Int, Int>? = null

    fun saveInstanceState(outState: Bundle) {
        putTarget(outState, PREFIX_PICKER_TARGET, pendingWidgetTarget)

        outState.putInt(KEY_BIND_WIDGET_ID, pendingBindWidgetId)
        outState.putString(KEY_BIND_LABEL, pendingBindLabel)
        outState.putInt(KEY_BIND_HEIGHT_DP, pendingBindHeightDp ?: -1)
        putTarget(outState, PREFIX_BIND_TARGET, pendingBindTarget)

        outState.putInt(KEY_CONFIG_WIDGET_ID, pendingConfigureWidgetId)
        outState.putString(KEY_CONFIG_ITEM_JSON, pendingConfigureItem?.toJson()?.toString())
        putTarget(outState, PREFIX_CONFIG_TARGET, pendingConfigureTarget)
        val span = pendingConfigureGridSpan
        outState.putInt(KEY_CONFIG_SPAN_COLS, span?.first ?: -1)
        outState.putInt(KEY_CONFIG_SPAN_ROWS, span?.second ?: -1)
    }

    fun restoreInstanceState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return

        pendingWidgetTarget = getTarget(savedInstanceState, PREFIX_PICKER_TARGET)

        pendingBindWidgetId = savedInstanceState.getInt(KEY_BIND_WIDGET_ID, -1)
        pendingBindLabel = savedInstanceState.getString(KEY_BIND_LABEL)
        pendingBindHeightDp = savedInstanceState.getInt(KEY_BIND_HEIGHT_DP, -1).takeIf { it > 0 }
        pendingBindTarget = getTarget(savedInstanceState, PREFIX_BIND_TARGET)

        pendingConfigureWidgetId = savedInstanceState.getInt(KEY_CONFIG_WIDGET_ID, -1)
        pendingConfigureItem = savedInstanceState.getString(KEY_CONFIG_ITEM_JSON)?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.let { CustomWidgetItem.fromJson(it) }
        }
        pendingConfigureTarget = getTarget(savedInstanceState, PREFIX_CONFIG_TARGET)
        val spanCols = savedInstanceState.getInt(KEY_CONFIG_SPAN_COLS, -1)
        val spanRows = savedInstanceState.getInt(KEY_CONFIG_SPAN_ROWS, -1)
        pendingConfigureGridSpan = if (spanCols > 0 && spanRows > 0) spanCols to spanRows else null
    }

    fun handleWidgetOptionSelected(option: WidgetHostManager.WidgetOption) {
        val target = pendingWidgetTarget
        pendingWidgetTarget = WidgetTarget.Home
        val appWidgetId = widgetHostManager.allocateAppWidgetId()
        val provider = option.providerInfo
        if (widgetHostManager.bindIfAllowed(appWidgetId, provider)) {
            proceedAfterBind(appWidgetId, option.label, option.defaultHeightDp, target)
        } else {
            if (pendingBindWidgetId >= 0 && pendingBindWidgetId != appWidgetId) {
                widgetHostManager.deleteAppWidgetId(pendingBindWidgetId)
            }
            pendingBindWidgetId = appWidgetId
            pendingBindLabel = option.label
            pendingBindHeightDp = option.defaultHeightDp
            pendingBindTarget = target
            val launched = runCatching {
                launchBindIntent(widgetHostManager.buildBindIntent(appWidgetId, provider))
                true
            }.getOrDefault(false)
            if (!launched) {
                clearPendingBind()
                widgetHostManager.deleteAppWidgetId(appWidgetId)
                callbacks.onWidgetBindFailed()
            }
        }
    }

    fun onBindResult(resultCode: Int, data: Intent?) {
        val widgetId = data?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            pendingBindWidgetId,
        ) ?: pendingBindWidgetId
        val fallbackLabel = pendingBindLabel
        val fallbackHeightDp = pendingBindHeightDp
        val target = pendingBindTarget
        clearPendingBind()

        if (resultCode == Activity.RESULT_OK && widgetId >= 0) {
            proceedAfterBind(widgetId, fallbackLabel, fallbackHeightDp, target)
        } else if (widgetId >= 0) {
            widgetHostManager.deleteAppWidgetId(widgetId)
        }
    }

    fun onConfigureResult(resultCode: Int, data: Intent?) {
        val widgetId = data?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            pendingConfigureWidgetId,
        ) ?: pendingConfigureWidgetId
        val item = pendingConfigureItem
        val target = pendingConfigureTarget
        val gridSpan = pendingConfigureGridSpan
        clearPendingConfigure()

        if (resultCode == Activity.RESULT_OK && widgetId >= 0 && item != null) {
            commitTarget(target, item, gridSpan)
        } else if (widgetId >= 0) {
            widgetHostManager.deleteAppWidgetId(widgetId)
        }
    }

    fun commitCustomWidget(item: CustomWidgetItem) {
        prefs.addCustomWidget(item)
        callbacks.onCustomWidgetCommitted(item)
    }

    fun commitSpaceWidget(
        target: WidgetTarget.Space,
        item: CustomWidgetItem,
        spanCols: Int,
        spanRows: Int,
    ) {
        val page = prefs.spacePages().firstOrNull { it.id == target.spaceId } ?: run {
            widgetHostManager.deleteAppWidgetId(item.appWidgetId)
            return
        }
        val cols = page.gridCols
        val rows = page.gridRows
        val rect = if (page.placementMode == PlacementMode.SNAP_GRID) {
            val targetCol = (target.tapXFrac * cols - spanCols / 2f).roundToInt()
            val targetRow = (target.tapYFrac * rows - spanRows / 2f).roundToInt()
            val (col, row) = SpacePageConfig.findNearestOpenCell(
                targetCol = targetCol,
                targetRow = targetRow,
                spanCols = spanCols,
                spanRows = spanRows,
                cols = cols,
                rows = rows,
                occupiedItems = page.items,
            )
            RectF(
                col / cols.toFloat(),
                row / rows.toFloat(),
                (col + spanCols) / cols.toFloat(),
                (row + spanRows) / rows.toFloat(),
            )
        } else {
            val wFrac = (spanCols / cols.toFloat()).coerceIn(0.24f, 0.92f)
            val hFrac = (spanRows / rows.toFloat()).coerceIn(0.14f, 0.72f)
            SpacePageConfig.clampFreeformRect(
                xFrac = target.tapXFrac - wFrac / 2f,
                yFrac = target.tapYFrac - hFrac / 2f,
                wFrac = wFrac,
                hFrac = hFrac,
            )
        }

        val spaceWidget = SpaceItem.Widget(
            id = "widget_${item.appWidgetId}",
            appWidgetId = item.appWidgetId,
            providerPackage = item.providerPackage,
            providerClass = item.providerClass,
            label = item.label,
            xFrac = rect.left,
            yFrac = rect.top,
            wFrac = rect.width(),
            hFrac = rect.height(),
        )
        val updated = page.copy(items = page.items + spaceWidget)
        prefs.updateSpacePage(updated)
        callbacks.onSpaceWidgetCommitted(updated)
    }

    fun reconcileOrphans(): Int {
        val validIds = HashSet<Int>()
        prefs.customWidgets().forEach { validIds.add(it.appWidgetId) }
        prefs.spacePages().forEach { page ->
            page.items.filterIsInstance<SpaceItem.Widget>().forEach { validIds.add(it.appWidgetId) }
        }
        if (pendingBindWidgetId >= 0) validIds.add(pendingBindWidgetId)
        if (pendingConfigureWidgetId >= 0) validIds.add(pendingConfigureWidgetId)
        return widgetHostManager.reconcileOrphanWidgetIds(validIds)
    }

    private fun proceedAfterBind(
        appWidgetId: Int,
        fallbackLabel: String?,
        fallbackHeightDp: Int?,
        target: WidgetTarget,
    ) {
        val provider = widgetHostManager.providerInfo(appWidgetId)
        if (provider == null) {
            widgetHostManager.deleteAppWidgetId(appWidgetId)
            callbacks.onWidgetBindFailed()
            return
        }
        val label = fallbackLabel?.takeIf { it.isNotBlank() }
            ?: runCatching { provider.loadLabel(context.packageManager).toString() }.getOrNull()
            ?: provider.provider.packageName
        val heightDp = fallbackHeightDp ?: widgetHostManager.defaultHeightDp(provider)
        val item = CustomWidgetItem(
            appWidgetId = appWidgetId,
            providerPackage = provider.provider.packageName,
            providerClass = provider.provider.className,
            label = label,
            heightDp = heightDp,
        )
        val gridSpan = if (target is WidgetTarget.Space) {
            val page = prefs.spacePages().firstOrNull { it.id == target.spaceId }
            val cols = page?.gridCols ?: SpacePageConfig.DEFAULT_GRID_COLS
            val rows = page?.gridRows ?: SpacePageConfig.DEFAULT_GRID_ROWS
            widgetHostManager.defaultGridSpan(provider, cols, rows)
        } else {
            null
        }
        if (widgetHostManager.requiresConfiguration(provider)) {
            val configureComponent = provider.configure
            if (configureComponent == null) {
                commitTarget(target, item, gridSpan)
                return
            }
            if (pendingConfigureWidgetId >= 0 && pendingConfigureWidgetId != appWidgetId) {
                widgetHostManager.deleteAppWidgetId(pendingConfigureWidgetId)
            }
            pendingConfigureWidgetId = appWidgetId
            pendingConfigureItem = item
            pendingConfigureTarget = target
            pendingConfigureGridSpan = gridSpan
            val configureIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                component = configureComponent
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val launched = runCatching {
                launchConfigureIntent(configureIntent)
                true
            }.getOrDefault(false)
            if (!launched) {
                clearPendingConfigure()
                widgetHostManager.deleteAppWidgetId(appWidgetId)
                callbacks.onWidgetBindFailed()
            }
        } else {
            commitTarget(target, item, gridSpan)
        }
    }

    private fun commitTarget(
        target: WidgetTarget,
        item: CustomWidgetItem,
        gridSpan: Pair<Int, Int>?,
    ) {
        when (target) {
            WidgetTarget.Home -> commitCustomWidget(item)
            is WidgetTarget.Space -> {
                val (colsSpan, rowsSpan) = gridSpan ?: (2 to 2)
                commitSpaceWidget(target, item, colsSpan, rowsSpan)
            }
        }
    }

    private fun clearPendingBind() {
        pendingBindWidgetId = -1
        pendingBindLabel = null
        pendingBindHeightDp = null
        pendingBindTarget = WidgetTarget.Home
    }

    private fun clearPendingConfigure() {
        pendingConfigureWidgetId = -1
        pendingConfigureItem = null
        pendingConfigureTarget = WidgetTarget.Home
        pendingConfigureGridSpan = null
    }

    private fun putTarget(outState: Bundle, prefix: String, target: WidgetTarget) {
        when (target) {
            WidgetTarget.Home -> {
                outState.putString("${prefix}_kind", TARGET_HOME)
                outState.remove("${prefix}_space_id")
            }
            is WidgetTarget.Space -> {
                outState.putString("${prefix}_kind", TARGET_SPACE)
                outState.putString("${prefix}_space_id", target.spaceId)
                outState.putFloat("${prefix}_tap_x", target.tapXFrac)
                outState.putFloat("${prefix}_tap_y", target.tapYFrac)
            }
        }
    }

    private fun getTarget(state: Bundle, prefix: String): WidgetTarget {
        val kind = state.getString("${prefix}_kind", TARGET_HOME)
        if (kind == TARGET_SPACE) {
            val spaceId = state.getString("${prefix}_space_id")
            if (!spaceId.isNullOrBlank()) {
                return WidgetTarget.Space(
                    spaceId = spaceId,
                    tapXFrac = state.getFloat("${prefix}_tap_x", 0.5f),
                    tapYFrac = state.getFloat("${prefix}_tap_y", 0.5f),
                )
            }
        }
        return WidgetTarget.Home
    }

    private companion object {
        const val TARGET_HOME = "home"
        const val TARGET_SPACE = "space"

        const val PREFIX_PICKER_TARGET = "hwc_picker_target"
        const val PREFIX_BIND_TARGET = "hwc_bind_target"
        const val PREFIX_CONFIG_TARGET = "hwc_config_target"

        const val KEY_BIND_WIDGET_ID = "hwc_bind_widget_id"
        const val KEY_BIND_LABEL = "hwc_bind_label"
        const val KEY_BIND_HEIGHT_DP = "hwc_bind_height_dp"

        const val KEY_CONFIG_WIDGET_ID = "hwc_config_widget_id"
        const val KEY_CONFIG_ITEM_JSON = "hwc_config_item_json"
        const val KEY_CONFIG_SPAN_COLS = "hwc_config_span_cols"
        const val KEY_CONFIG_SPAN_ROWS = "hwc_config_span_rows"
    }
}
