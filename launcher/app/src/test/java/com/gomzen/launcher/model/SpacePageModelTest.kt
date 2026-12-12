/*
 * Header Doc:
 * - Purpose: Robolectric unit tests for SpacePageConfig geometry snapping, freeform clamping, nearest open cell search, and hardened JSON codec.
 * - Used by: Gradle testDebugUnitTest CI suite.
 * - Dependencies: junit:junit, org.robolectric:robolectric, android.app.Application, android.graphics.RectF, SpacePageConfig, SpaceItem, SpaceSide, PlacementMode.
 * - Public entries: SpacePageModelTest.
 * - Side effects: None (runs under Robolectric SDK 34 with plain Application).
 */
package com.gomzen.launcher.model

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SpacePageModelTest {

    @Test
    fun snapRectAlignsToGridClampsBoundsAndHandlesNonFiniteInputs() {
        val snapped = SpacePageConfig.snapRect(
            xFrac = 0.24f,
            yFrac = 0.34f,
            wFrac = 0.48f,
            hFrac = 0.33f,
            cols = 4,
            rows = 6,
        )
        assertEquals(0.25f, snapped.left, 0.0001f)
        assertEquals(2f / 6f, snapped.top, 0.0001f)
        assertEquals(0.75f, snapped.right, 0.0001f)
        assertEquals(4f / 6f, snapped.bottom, 0.0001f)

        val clampedEdge = SpacePageConfig.snapRect(
            xFrac = 0.95f,
            yFrac = 0.95f,
            wFrac = 0.5f,
            hFrac = 0.5f,
            cols = 4,
            rows = 4,
        )
        assertEquals(0.5f, clampedEdge.left, 0.0001f)
        assertEquals(0.5f, clampedEdge.top, 0.0001f)
        assertEquals(1.0f, clampedEdge.right, 0.0001f)
        assertEquals(1.0f, clampedEdge.bottom, 0.0001f)

        val nonFinite = SpacePageConfig.snapRect(
            xFrac = Float.NaN,
            yFrac = Float.POSITIVE_INFINITY,
            wFrac = Float.NEGATIVE_INFINITY,
            hFrac = Float.NaN,
            cols = 4,
            rows = 6,
        )
        assertEquals(0f, nonFinite.left, 0.0001f)
        assertEquals(0f, nonFinite.top, 0.0001f)
        assertEquals(0.25f, nonFinite.right, 0.0001f)
        assertEquals(1f / 6f, nonFinite.bottom, 0.0001f)

        val clampedGrid = SpacePageConfig.snapRect(
            xFrac = 0f,
            yFrac = 0f,
            wFrac = 0.01f,
            hFrac = 0.01f,
            cols = 0,
            rows = 99,
        )
        assertEquals(1f / SpacePageConfig.MIN_GRID_COLS, clampedGrid.right, 0.0001f)
        assertEquals(1f / SpacePageConfig.MAX_GRID_ROWS, clampedGrid.bottom, 0.0001f)
    }

    @Test
    fun clampFreeformRectEnforcesMinSizeUnitBoundsAndFiniteValues() {
        val inBounds = SpacePageConfig.clampFreeformRect(0.1f, 0.2f, 0.3f, 0.4f)
        assertEquals(0.1f, inBounds.left, 0.0001f)
        assertEquals(0.2f, inBounds.top, 0.0001f)
        assertEquals(0.4f, inBounds.right, 0.0001f)
        assertEquals(0.6f, inBounds.bottom, 0.0001f)

        val tooSmall = SpacePageConfig.clampFreeformRect(0.1f, 0.2f, 0.01f, 0.01f)
        assertEquals(0.14f, tooSmall.width(), 0.0001f)
        assertEquals(0.08f, tooSmall.height(), 0.0001f)

        val overflow = SpacePageConfig.clampFreeformRect(0.9f, 0.95f, 0.4f, 0.3f)
        assertEquals(0.6f, overflow.left, 0.0001f)
        assertEquals(0.7f, overflow.top, 0.0001f)
        assertEquals(1.0f, overflow.right, 0.0001f)
        assertEquals(1.0f, overflow.bottom, 0.0001f)

        val negativeAndOversized = SpacePageConfig.clampFreeformRect(-0.5f, -0.2f, 1.5f, 2.0f)
        assertEquals(0f, negativeAndOversized.left, 0.0001f)
        assertEquals(0f, negativeAndOversized.top, 0.0001f)
        assertEquals(1f, negativeAndOversized.right, 0.0001f)
        assertEquals(1f, negativeAndOversized.bottom, 0.0001f)

        val nonFinite = SpacePageConfig.clampFreeformRect(
            xFrac = Float.NaN,
            yFrac = Float.NEGATIVE_INFINITY,
            wFrac = Float.POSITIVE_INFINITY,
            hFrac = Float.NaN,
            minWFrac = Float.NaN,
            minHFrac = Float.POSITIVE_INFINITY,
        )
        assertTrue(nonFinite.left.isFinite() && nonFinite.left >= 0f)
        assertTrue(nonFinite.top.isFinite() && nonFinite.top >= 0f)
        assertTrue(nonFinite.right.isFinite() && nonFinite.right <= 1f)
        assertTrue(nonFinite.bottom.isFinite() && nonFinite.bottom <= 1f)
        assertTrue(nonFinite.width() >= 0.08f)
        assertTrue(nonFinite.height() >= 0.05f)
    }

    @Test
    fun findNearestOpenCellEmptyPartiallyOccupiedMultiCellAndFullFallback() {
        // 1. Empty grid returns target cell directly (and clamps out-of-bounds target)
        assertEquals(
            2 to 3,
            SpacePageConfig.findNearestOpenCell(
                targetCol = 2,
                targetRow = 3,
                spanCols = 1,
                spanRows = 1,
                cols = 4,
                rows = 6,
                occupiedItems = emptyList(),
            ),
        )
        assertEquals(
            2 to 0,
            SpacePageConfig.findNearestOpenCell(
                targetCol = 10,
                targetRow = -5,
                spanCols = 2,
                spanRows = 2,
                cols = 4,
                rows = 6,
                occupiedItems = emptyList(),
            ),
        )

        // 2. Partially occupied 4x4 grid with (1, 1) taken -> nearest Manhattan distance 1 cell is (1, 0)
        val centerOccupied = listOf(
            SpaceItem.AppIcon(
                id = "a1",
                appKey = "a:com.one",
                xFrac = 0.25f,
                yFrac = 0.25f,
                wFrac = 0.25f,
                hFrac = 0.25f,
            ),
        )
        assertEquals(
            1 to 0,
            SpacePageConfig.findNearestOpenCell(
                targetCol = 1,
                targetRow = 1,
                spanCols = 1,
                spanRows = 1,
                cols = 4,
                rows = 4,
                occupiedItems = centerOccupied,
            ),
        )

        // 3. Multi-cell 2x2 widget on 4x4 grid where (0..1, 0..1) and (2..3, 0) are occupied
        val widgetOccupied = listOf(
            SpaceItem.Widget(
                id = "w1",
                appWidgetId = 1,
                providerPackage = "com.w",
                providerClass = "com.w.One",
                label = "W1",
                xFrac = 0f,
                yFrac = 0f,
                wFrac = 0.5f,
                hFrac = 0.5f,
            ),
            SpaceItem.Widget(
                id = "w2",
                appWidgetId = 2,
                providerPackage = "com.w",
                providerClass = "com.w.Two",
                label = "W2",
                xFrac = 0.5f,
                yFrac = 0f,
                wFrac = 0.5f,
                hFrac = 0.25f,
            ),
        )
        assertEquals(
            0 to 2,
            SpacePageConfig.findNearestOpenCell(
                targetCol = 0,
                targetRow = 0,
                spanCols = 2,
                spanRows = 2,
                cols = 4,
                rows = 4,
                occupiedItems = widgetOccupied,
            ),
        )

        // 4. Completely full 2x2 grid falls back to clamped target (1, 1)
        val fullGrid = listOf(
            SpaceItem.Widget(
                id = "full",
                appWidgetId = 9,
                providerPackage = "com.full",
                providerClass = "com.full.W",
                label = "Full",
                xFrac = 0f,
                yFrac = 0f,
                wFrac = 1f,
                hFrac = 1f,
            ),
        )
        assertEquals(
            1 to 1,
            SpacePageConfig.findNearestOpenCell(
                targetCol = 1,
                targetRow = 1,
                spanCols = 1,
                spanRows = 1,
                cols = 2,
                rows = 2,
                occupiedItems = fullGrid,
            ),
        )
    }

    @Test
    fun encodeAndDecodeListRoundTripsAppIconsAndWidgets() {
        val pages = listOf(
            SpacePageConfig(
                id = "space_left_1",
                side = SpaceSide.LEFT,
                placementMode = PlacementMode.SNAP_GRID,
                gridCols = 4,
                gridRows = 6,
                items = listOf(
                    SpaceItem.AppIcon(
                        id = "app_1",
                        appKey = "a:com.example/.Main#0",
                        xFrac = 0.25f,
                        yFrac = 0.5f,
                        wFrac = 0.25f,
                        hFrac = 0.16f,
                        showLabel = false,
                    ),
                    SpaceItem.Widget(
                        id = "widget_1",
                        appWidgetId = 42,
                        providerPackage = "com.weather",
                        providerClass = "com.weather.Provider",
                        label = "Weather",
                        xFrac = 0f,
                        yFrac = 0f,
                        wFrac = 1f,
                        hFrac = 0.32f,
                    ),
                ),
            ),
            SpacePageConfig(
                id = "space_right_1",
                side = SpaceSide.RIGHT,
                placementMode = PlacementMode.FREEFORM,
                gridCols = 5,
                gridRows = 8,
                items = listOf(
                    SpaceItem.AppIcon(
                        id = "app_2",
                        appKey = "a:com.notes/.Notes#0",
                        xFrac = 0.1f,
                        yFrac = 0.2f,
                        wFrac = 0.2f,
                        hFrac = 0.15f,
                        showLabel = true,
                    ),
                ),
            ),
        )

        val encoded = SpacePageConfig.encodeList(pages)
        val decoded = SpacePageConfig.decodeList(encoded)

        assertEquals(pages, decoded)
    }

    @Test
    fun decodeListClampsOutOfBoundsAndNonFiniteCoordinates() {
        val raw = """
            [
              {
                "id": "p1",
                "side": "LEFT",
                "placementMode": "FREEFORM",
                "gridCols": 100,
                "gridRows": 1,
                "items": [
                  {
                    "id": "overflow_app",
                    "type": "app",
                    "appKey": "a:com.a/.Main#0",
                    "xFrac": 0.9,
                    "yFrac": 0.85,
                    "wFrac": 0.5,
                    "hFrac": 0.4
                  },
                  {
                    "id": "nan_app",
                    "type": "app",
                    "appKey": "a:com.b/.Main#0",
                    "xFrac": "NaN",
                    "yFrac": "Infinity",
                    "wFrac": "Infinity",
                    "hFrac": "-Infinity"
                  },
                  {
                    "id": "tiny_huge_widget",
                    "type": "widget",
                    "appWidgetId": 3,
                    "providerPackage": "com.w",
                    "providerClass": "com.w.C",
                    "label": "W",
                    "xFrac": -0.3,
                    "yFrac": 2.0,
                    "wFrac": 0.001,
                    "hFrac": 5.0
                  }
                ]
              }
            ]
        """.trimIndent()

        val decoded = SpacePageConfig.decodeList(raw)
        assertEquals(1, decoded.size)
        val page = decoded[0]
        assertEquals(SpacePageConfig.MAX_GRID_COLS, page.gridCols)
        assertEquals(SpacePageConfig.MIN_GRID_ROWS, page.gridRows)
        assertEquals(3, page.items.size)

        val overflow = page.items[0] as SpaceItem.AppIcon
        assertEquals(0.5f, overflow.wFrac, 0.0001f)
        assertEquals(0.4f, overflow.hFrac, 0.0001f)
        assertEquals(0.5f, overflow.xFrac, 0.0001f)
        assertEquals(0.6f, overflow.yFrac, 0.0001f)
        assertTrue(overflow.xFrac + overflow.wFrac <= 1.0001f)
        assertTrue(overflow.yFrac + overflow.hFrac <= 1.0001f)

        val nanItem = page.items[1] as SpaceItem.AppIcon
        assertTrue(nanItem.xFrac.isFinite() && nanItem.yFrac.isFinite())
        assertTrue(nanItem.wFrac.isFinite() && nanItem.hFrac.isFinite())
        assertEquals(0f, nanItem.xFrac, 0.0001f)
        assertEquals(0f, nanItem.yFrac, 0.0001f)
        assertEquals(0.25f, nanItem.wFrac, 0.0001f)
        assertEquals(0.16f, nanItem.hFrac, 0.0001f)

        val widget = page.items[2] as SpaceItem.Widget
        assertEquals(0.05f, widget.wFrac, 0.0001f)
        assertEquals(1.0f, widget.hFrac, 0.0001f)
        assertEquals(0f, widget.xFrac, 0.0001f)
        assertEquals(0f, widget.yFrac, 0.0001f)

        // Encoding items with NaN/Infinity also succeeds cleanly
        val nanPage = SpacePageConfig(
            id = "nan_encode",
            side = SpaceSide.RIGHT,
            items = listOf(
                SpaceItem.AppIcon(
                    id = "i1",
                    appKey = "a:com.nan/.A#0",
                    xFrac = Float.NaN,
                    yFrac = Float.POSITIVE_INFINITY,
                    wFrac = Float.NEGATIVE_INFINITY,
                    hFrac = Float.NaN,
                ),
            ),
        )
        val reDecoded = SpacePageConfig.decodeList(SpacePageConfig.encodeList(listOf(nanPage)))
        assertEquals(1, reDecoded.size)
        assertEquals(1, reDecoded[0].items.size)
        assertTrue(reDecoded[0].items[0].xFrac.isFinite())
    }

    @Test
    fun decodeListHandlesUnknownEnumsUnknownTypesAndInvalidPayloads() {
        val raw = """
            [
              {"id": "", "side": "LEFT", "items": []},
              {
                "id": "fallback_page",
                "side": "TOP_INVALID",
                "placementMode": "UNKNOWN_MODE",
                "items": [
                  {"id": "bad_type", "type": "folder", "xFrac": 0.1, "yFrac": 0.1, "wFrac": 0.2, "hFrac": 0.2},
                  {"id": "blank_app", "type": "app", "appKey": "   "},
                  {"id": "bad_widget", "type": "widget", "appWidgetId": -1, "providerPackage": "a", "providerClass": "b"},
                  {"id": "", "type": "app", "appKey": "a:com.valid/.Main#0", "showLabel": false}
                ]
              }
            ]
        """.trimIndent()

        val decoded = SpacePageConfig.decodeList(raw)
        assertEquals(1, decoded.size)
        val page = decoded[0]
        assertEquals("fallback_page", page.id)
        assertEquals(SpaceSide.RIGHT, page.side)
        assertEquals(PlacementMode.SNAP_GRID, page.placementMode)
        assertEquals(1, page.items.size)

        val validItem = page.items[0] as SpaceItem.AppIcon
        assertTrue(validItem.id.isNotBlank())
        assertEquals("a:com.valid/.Main#0", validItem.appKey)
        assertFalse(validItem.showLabel)

        assertTrue(SpacePageConfig.decodeList(null).isEmpty())
        assertTrue(SpacePageConfig.decodeList("").isEmpty())
        assertTrue(SpacePageConfig.decodeList("not-json").isEmpty())
    }
}
