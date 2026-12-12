/*
 * Header Doc:
 * - Purpose: Robolectric integration tests for WidgetHostManager height clamping, grid span bounds, API 31+ configuration requirements, and widget view cache cleanup.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: WidgetHostManager, LauncherWidgetHostView, CustomWidgetItem, AppWidgetProviderInfo, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: WidgetHostManagerTest.
 * - Side effects: Instantiates Robolectric AppWidgetHost/LauncherWidgetHostView and exercises WidgetHostManager view cache lifecycle.
 */
package com.gomzen.launcher.widget

import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.model.CustomWidgetItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetHostManagerTest {

    private lateinit var context: Context
    private lateinit var manager: WidgetHostManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        manager = WidgetHostManager(context)
    }

    @Test
    fun defaultHeightDp_usesTargetCellHeightAndClampsMinMaxAndFallback() {
        // SDK 34 uses targetCellHeight * 72dp when > 0.
        val twoCell = AppWidgetProviderInfo().apply { targetCellHeight = 2 }
        assertEquals(144, manager.defaultHeightDp(twoCell))

        val hugeCell = AppWidgetProviderInfo().apply { targetCellHeight = 10 }
        assertEquals(CustomWidgetItem.MAX_HEIGHT_DP, manager.defaultHeightDp(hugeCell))

        // Fallback to minHeight / density when targetCellHeight == 0.
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val zeroProvider = AppWidgetProviderInfo().apply {
            targetCellHeight = 0
            minHeight = 0
        }
        assertEquals(CustomWidgetItem.DEFAULT_HEIGHT_DP, manager.defaultHeightDp(zeroProvider))

        val tinyProvider = AppWidgetProviderInfo().apply {
            targetCellHeight = 0
            minHeight = (20f * density).roundToInt()
        }
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, manager.defaultHeightDp(tinyProvider))

        val normalProvider = AppWidgetProviderInfo().apply {
            targetCellHeight = 0
            minHeight = (180f * density).roundToInt()
        }
        assertEquals(180, manager.defaultHeightDp(normalProvider))

        val giantProvider = AppWidgetProviderInfo().apply {
            targetCellHeight = 0
            minHeight = (900f * density).roundToInt()
        }
        assertEquals(CustomWidgetItem.MAX_HEIGHT_DP, manager.defaultHeightDp(giantProvider))
    }

    @Test
    fun defaultGridSpan_clampsBoundsAcross4x6And5x7Grids() {
        val medium = AppWidgetProviderInfo().apply {
            targetCellWidth = 2
            targetCellHeight = 3
        }
        assertEquals(2 to 3, manager.defaultGridSpan(medium, gridCols = 4, gridRows = 6))
        assertEquals(2 to 3, manager.defaultGridSpan(medium, gridCols = 5, gridRows = 7))

        val oversized = AppWidgetProviderInfo().apply {
            targetCellWidth = 8
            targetCellHeight = 10
        }
        assertEquals(4 to 6, manager.defaultGridSpan(oversized, gridCols = 4, gridRows = 6))
        assertEquals(5 to 7, manager.defaultGridSpan(oversized, gridCols = 5, gridRows = 7))

        val zeroed = AppWidgetProviderInfo().apply {
            targetCellWidth = 0
            targetCellHeight = 0
            minWidth = 0
            minHeight = 0
        }
        assertEquals(1 to 1, manager.defaultGridSpan(zeroed, gridCols = 4, gridRows = 6))
        assertEquals(1 to 1, manager.defaultGridSpan(zeroed, gridCols = 5, gridRows = 7))

        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val legacySized = AppWidgetProviderInfo().apply {
            targetCellWidth = 0
            targetCellHeight = 0
            minWidth = (216f * density).roundToInt() // 3 * 72dp
            minHeight = (144f * density).roundToInt() // 2 * 72dp
        }
        assertEquals(3 to 2, manager.defaultGridSpan(legacySized, gridCols = 4, gridRows = 6))
        assertEquals(3 to 2, manager.defaultGridSpan(legacySized, gridCols = 5, gridRows = 7))

        val legacyOversized = AppWidgetProviderInfo().apply {
            targetCellWidth = 0
            targetCellHeight = 0
            minWidth = (600f * density).roundToInt()
            minHeight = (700f * density).roundToInt()
        }
        assertEquals(4 to 6, manager.defaultGridSpan(legacyOversized, gridCols = 4, gridRows = 6))
        assertEquals(5 to 7, manager.defaultGridSpan(legacyOversized, gridCols = 5, gridRows = 7))
    }

    @Test
    fun requiresConfiguration_respectsConfigureComponentAndOptionalFeatureOnApi34() {
        val configComponent = ComponentName("com.example.widget", "com.example.widget.ConfigActivity")

        val noConfigure = AppWidgetProviderInfo().apply {
            configure = null
            widgetFeatures = 0
        }
        assertFalse(manager.requiresConfiguration(noConfigure))

        val mandatoryConfigure = AppWidgetProviderInfo().apply {
            configure = configComponent
            widgetFeatures = 0
        }
        assertTrue(manager.requiresConfiguration(mandatoryConfigure))

        val reconfigurableOnly = AppWidgetProviderInfo().apply {
            configure = configComponent
            widgetFeatures = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        }
        assertTrue(manager.requiresConfiguration(reconfigurableOnly))

        val optionalConfigure = AppWidgetProviderInfo().apply {
            configure = configComponent
            widgetFeatures = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        }
        assertFalse(manager.requiresConfiguration(optionalConfigure))

        val optionalAndReconfigurable = AppWidgetProviderInfo().apply {
            configure = configComponent
            widgetFeatures = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE or
                AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        }
        assertFalse(manager.requiresConfiguration(optionalAndReconfigurable))
    }

    @Test
    fun deleteAppWidgetId_andClearViewCache_cleanUpSafelyOnEmptyAndPopulatedCache() {
        // Safe on empty cache and unknown IDs.
        manager.clearViewCache()
        manager.deleteAppWidgetId(999)
        manager.removeCachedView(999)

        // Populate viewCache and verify targeted deletion + full cache clear.
        val cache = viewCacheOf(manager)
        val view42 = LauncherWidgetHostView(context)
        val view43 = LauncherWidgetHostView(context)
        cache[42] = view42
        cache[43] = view43

        assertSame(view42, manager.getOrCreateView(42))
        assertSame(view43, manager.getOrCreateView(43))

        manager.deleteAppWidgetId(42)
        assertFalse(cache.containsKey(42))
        assertNull(manager.getOrCreateView(42))
        assertSame(view43, manager.getOrCreateView(43))

        manager.clearViewCache()
        assertTrue(cache.isEmpty())
        assertNull(manager.getOrCreateView(43))

        // Clearing again when empty remains safe.
        manager.clearViewCache()
        assertTrue(cache.isEmpty())
    }

    @Suppress("UNCHECKED_CAST")
    private fun viewCacheOf(target: WidgetHostManager): HashMap<Int, LauncherWidgetHostView> {
        val field = WidgetHostManager::class.java.getDeclaredField("viewCache")
        field.isAccessible = true
        return field.get(target) as HashMap<Int, LauncherWidgetHostView>
    }
}
