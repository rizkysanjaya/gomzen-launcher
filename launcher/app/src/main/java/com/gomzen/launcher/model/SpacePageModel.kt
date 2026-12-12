/*
 * Header Doc:
 * - Purpose: Data models, finite-guarded grid/freeform placement helpers, and hardened JSON serializer for Left/Right customizable Space pages.
 * - Used by: LauncherPrefs, SpacePageView, WidgetMenuView, HomeActivity.
 * - Dependencies: android.graphics.RectF, org.json.JSONArray, org.json.JSONObject, java.util.UUID.
 * - Public entries: SpaceSide, PlacementMode, SpaceItem (AppIcon, Widget), SpacePageConfig (newPage, snapRect, clampFreeformRect, findNearestOpenCell, encodeList, decodeList).
 * - Side effects: None (pure models and geometry/JSON helpers).
 */
package com.gomzen.launcher.model

import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

enum class SpaceSide {
    LEFT,
    RIGHT,
}

enum class PlacementMode {
    SNAP_GRID,
    FREEFORM,
}

sealed interface SpaceItem {
    val id: String
    val xFrac: Float
    val yFrac: Float
    val wFrac: Float
    val hFrac: Float

    fun withBounds(xFrac: Float, yFrac: Float, wFrac: Float, hFrac: Float): SpaceItem

    data class AppIcon(
        override val id: String,
        val appKey: String,
        override val xFrac: Float,
        override val yFrac: Float,
        override val wFrac: Float,
        override val hFrac: Float,
        val showLabel: Boolean = true,
    ) : SpaceItem {
        override fun withBounds(xFrac: Float, yFrac: Float, wFrac: Float, hFrac: Float): SpaceItem =
            copy(xFrac = xFrac, yFrac = yFrac, wFrac = wFrac, hFrac = hFrac)
    }

    data class Widget(
        override val id: String,
        val appWidgetId: Int,
        val providerPackage: String,
        val providerClass: String,
        val label: String,
        override val xFrac: Float,
        override val yFrac: Float,
        override val wFrac: Float,
        override val hFrac: Float,
    ) : SpaceItem {
        override fun withBounds(xFrac: Float, yFrac: Float, wFrac: Float, hFrac: Float): SpaceItem =
            copy(xFrac = xFrac, yFrac = yFrac, wFrac = wFrac, hFrac = hFrac)
    }
}

data class SpacePageConfig(
    val id: String,
    val side: SpaceSide,
    val placementMode: PlacementMode = PlacementMode.SNAP_GRID,
    val gridCols: Int = DEFAULT_GRID_COLS,
    val gridRows: Int = DEFAULT_GRID_ROWS,
    val items: List<SpaceItem> = emptyList(),
) {
    companion object {
        const val MIN_GRID_COLS = 2
        const val MAX_GRID_COLS = 8
        const val MIN_GRID_ROWS = 2
        const val MAX_GRID_ROWS = 12
        const val DEFAULT_GRID_COLS = 4
        const val DEFAULT_GRID_ROWS = 6

        fun newPage(side: SpaceSide): SpacePageConfig = SpacePageConfig(
            id = "space_${UUID.randomUUID().toString().take(8)}",
            side = side,
        )

        fun snapRect(
            xFrac: Float,
            yFrac: Float,
            wFrac: Float,
            hFrac: Float,
            cols: Int,
            rows: Int,
        ): RectF {
            val safeCols = cols.coerceIn(MIN_GRID_COLS, MAX_GRID_COLS)
            val safeRows = rows.coerceIn(MIN_GRID_ROWS, MAX_GRID_ROWS)
            val safeW = wFrac.finiteOr(0.25f)
            val safeH = hFrac.finiteOr(0.16f)
            val safeX = xFrac.finiteOr(0f)
            val safeY = yFrac.finiteOr(0f)
            val spanCols = (safeW * safeCols).roundToInt().coerceIn(1, safeCols)
            val spanRows = (safeH * safeRows).roundToInt().coerceIn(1, safeRows)
            val col = (safeX * safeCols).roundToInt().coerceIn(0, safeCols - spanCols)
            val row = (safeY * safeRows).roundToInt().coerceIn(0, safeRows - spanRows)
            return RectF(
                col / safeCols.toFloat(),
                row / safeRows.toFloat(),
                (col + spanCols) / safeCols.toFloat(),
                (row + spanRows) / safeRows.toFloat(),
            )
        }

        fun clampFreeformRect(
            xFrac: Float,
            yFrac: Float,
            wFrac: Float,
            hFrac: Float,
            minWFrac: Float = 0.14f,
            minHFrac: Float = 0.08f,
        ): RectF {
            val safeMinW = minWFrac.finiteOr(0.14f).coerceIn(0.08f, 1f)
            val safeMinH = minHFrac.finiteOr(0.08f).coerceIn(0.05f, 1f)
            val w = wFrac.finiteOr(safeMinW).coerceIn(safeMinW, 1f)
            val h = hFrac.finiteOr(safeMinH).coerceIn(safeMinH, 1f)
            val x = xFrac.finiteOr(0f).coerceIn(0f, (1f - w).coerceAtLeast(0f))
            val y = yFrac.finiteOr(0f).coerceIn(0f, (1f - h).coerceAtLeast(0f))
            return RectF(x, y, x + w, y + h)
        }

        fun findNearestOpenCell(
            targetCol: Int,
            targetRow: Int,
            spanCols: Int,
            spanRows: Int,
            cols: Int,
            rows: Int,
            occupiedItems: List<SpaceItem>,
        ): Pair<Int, Int> {
            val safeCols = cols.coerceIn(MIN_GRID_COLS, MAX_GRID_COLS)
            val safeRows = rows.coerceIn(MIN_GRID_ROWS, MAX_GRID_ROWS)
            val spanW = spanCols.coerceIn(1, safeCols)
            val spanH = spanRows.coerceIn(1, safeRows)
            val maxCol = (safeCols - spanW).coerceAtLeast(0)
            val maxRow = (safeRows - spanH).coerceAtLeast(0)

            val occupied = Array(safeRows) { BooleanArray(safeCols) }
            for (item in occupiedItems) {
                val cStart = (item.xFrac.finiteOr(0f) * safeCols).roundToInt().coerceIn(0, safeCols - 1)
                val rStart = (item.yFrac.finiteOr(0f) * safeRows).roundToInt().coerceIn(0, safeRows - 1)
                val cSpan = (item.wFrac.finiteOr(0.25f) * safeCols).roundToInt().coerceAtLeast(1)
                val rSpan = (item.hFrac.finiteOr(0.16f) * safeRows).roundToInt().coerceAtLeast(1)
                val cEnd = (cStart + cSpan - 1).coerceAtMost(safeCols - 1)
                val rEnd = (rStart + rSpan - 1).coerceAtMost(safeRows - 1)
                for (r in rStart..rEnd) {
                    for (c in cStart..cEnd) {
                        occupied[r][c] = true
                    }
                }
            }

            fun isFree(c0: Int, r0: Int): Boolean {
                for (r in r0 until (r0 + spanH)) {
                    for (c in c0 until (c0 + spanW)) {
                        if (occupied[r][c]) return false
                    }
                }
                return true
            }

            val startC = targetCol.coerceIn(0, maxCol)
            val startR = targetRow.coerceIn(0, maxRow)
            var best: Pair<Int, Int>? = null
            var bestDist = Int.MAX_VALUE
            for (r in 0..maxRow) {
                for (c in 0..maxCol) {
                    if (!isFree(c, r)) continue
                    val dist = abs(c - startC) + abs(r - startR)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = c to r
                    }
                }
            }
            return best ?: (startC to startR)
        }

        fun encodeList(pages: List<SpacePageConfig>): String {
            val array = JSONArray()
            for (page in pages) {
                val itemsArray = JSONArray()
                for (item in page.items) {
                    val obj = JSONObject()
                        .put("id", item.id)
                        .put("xFrac", item.xFrac.finiteOr(0f).toDouble())
                        .put("yFrac", item.yFrac.finiteOr(0f).toDouble())
                        .put("wFrac", item.wFrac.finiteOr(0.25f).toDouble())
                        .put("hFrac", item.hFrac.finiteOr(0.16f).toDouble())
                    when (item) {
                        is SpaceItem.AppIcon -> {
                            obj.put("type", "app")
                                .put("appKey", item.appKey)
                                .put("showLabel", item.showLabel)
                        }
                        is SpaceItem.Widget -> {
                            obj.put("type", "widget")
                                .put("appWidgetId", item.appWidgetId)
                                .put("providerPackage", item.providerPackage)
                                .put("providerClass", item.providerClass)
                                .put("label", item.label)
                        }
                    }
                    itemsArray.put(obj)
                }
                array.put(
                    JSONObject()
                        .put("id", page.id)
                        .put("side", page.side.name)
                        .put("placementMode", page.placementMode.name)
                        .put("gridCols", page.gridCols)
                        .put("gridRows", page.gridRows)
                        .put("items", itemsArray),
                )
            }
            return array.toString()
        }

        fun decodeList(raw: String?): List<SpacePageConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            val pages = ArrayList<SpacePageConfig>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: continue
                val side = runCatching { SpaceSide.valueOf(obj.optString("side", "RIGHT")) }
                    .getOrDefault(SpaceSide.RIGHT)
                val mode = runCatching {
                    PlacementMode.valueOf(obj.optString("placementMode", PlacementMode.SNAP_GRID.name))
                }.getOrDefault(PlacementMode.SNAP_GRID)
                val cols = obj.optInt("gridCols", DEFAULT_GRID_COLS).coerceIn(MIN_GRID_COLS, MAX_GRID_COLS)
                val rows = obj.optInt("gridRows", DEFAULT_GRID_ROWS).coerceIn(MIN_GRID_ROWS, MAX_GRID_ROWS)
                val itemsJson = obj.optJSONArray("items")
                val items = ArrayList<SpaceItem>()
                if (itemsJson != null) {
                    for (j in 0 until itemsJson.length()) {
                        decodeItem(itemsJson.optJSONObject(j))?.let(items::add)
                    }
                }
                pages.add(
                    SpacePageConfig(
                        id = id,
                        side = side,
                        placementMode = mode,
                        gridCols = cols,
                        gridRows = rows,
                        items = items,
                    ),
                )
            }
            return pages
        }

        private fun decodeItem(obj: JSONObject?): SpaceItem? {
            obj ?: return null
            val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val w = obj.optDouble("wFrac", 0.25).toFloat().finiteOr(0.25f).coerceIn(0.05f, 1f)
            val h = obj.optDouble("hFrac", 0.16).toFloat().finiteOr(0.16f).coerceIn(0.05f, 1f)
            val x = obj.optDouble("xFrac", 0.0).toFloat().finiteOr(0f).coerceIn(0f, (1f - w).coerceAtLeast(0f))
            val y = obj.optDouble("yFrac", 0.0).toFloat().finiteOr(0f).coerceIn(0f, (1f - h).coerceAtLeast(0f))
            return when (obj.optString("type")) {
                "app" -> {
                    val appKey = obj.optString("appKey", "")
                    if (appKey.isBlank()) null
                    else SpaceItem.AppIcon(
                        id = id,
                        appKey = appKey,
                        xFrac = x,
                        yFrac = y,
                        wFrac = w,
                        hFrac = h,
                        showLabel = obj.optBoolean("showLabel", true),
                    )
                }
                "widget" -> {
                    val widgetId = obj.optInt("appWidgetId", -1)
                    val pkg = obj.optString("providerPackage", "")
                    val cls = obj.optString("providerClass", "")
                    if (widgetId < 0 || pkg.isBlank() || cls.isBlank()) null
                    else SpaceItem.Widget(
                        id = id,
                        appWidgetId = widgetId,
                        providerPackage = pkg,
                        providerClass = cls,
                        label = obj.optString("label", pkg),
                        xFrac = x,
                        yFrac = y,
                        wFrac = w,
                        hFrac = h,
                    )
                }
                else -> null
            }
        }

        private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
    }
}
