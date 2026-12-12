/*
 * Header Doc:
 * - Purpose: Robolectric integration tests verifying LauncherPrefs persistence, atomic mutations, in-memory cache consistency, reset behavior, and corrupt JSON recovery.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: LauncherPrefs, HomeLayoutConfig, CustomWidgetItem, SpacePageConfig, WeatherLocation, WeatherSnapshot, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: LauncherPrefsTest.
 * - Side effects: Reads and clears Robolectric in-memory SharedPreferences ("niagara_core") per test.
 */
package com.gomzen.launcher.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.model.ClockStyle
import com.gomzen.launcher.model.CustomWidgetItem
import com.gomzen.launcher.model.HomeAlign
import com.gomzen.launcher.model.HomeLayoutConfig
import com.gomzen.launcher.model.PlacementMode
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpaceSide
import com.gomzen.launcher.weather.WeatherLocation
import com.gomzen.launcher.weather.WeatherSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherPrefsTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
    }

    @Test
    fun ensureInitialized_isIdempotentAndFiltersBlankKeys() {
        prefs.ensureInitialized(listOf("pkg.a/A", "", "pkg.b/B"))
        assertEquals(listOf("pkg.a/A", "pkg.b/B"), prefs.favorites())
        assertTrue(prefs.isFavorite("pkg.a/A"))
        assertFalse(prefs.isFavorite(""))

        prefs.toggleFavorite("pkg.c/C")
        prefs.ensureInitialized(listOf("pkg.x/X", "pkg.y/Y"))

        val expected = listOf("pkg.a/A", "pkg.b/B", "pkg.c/C")
        assertEquals(expected, prefs.favorites())
        assertEquals(expected, LauncherPrefs(context).favorites())
    }

    @Test
    fun toggleFavorite_addsAndRemovesPersistingOrder() {
        assertTrue(prefs.toggleFavorite("pkg.a/A"))
        assertTrue(prefs.toggleFavorite("pkg.b/B"))
        assertTrue(prefs.toggleFavorite("pkg.c/C"))
        assertEquals(listOf("pkg.a/A", "pkg.b/B", "pkg.c/C"), prefs.favorites())
        assertTrue(prefs.isFavorite("pkg.b/B"))

        assertFalse(prefs.toggleFavorite("pkg.b/B"))
        assertFalse(prefs.isFavorite("pkg.b/B"))
        assertEquals(listOf("pkg.a/A", "pkg.c/C"), prefs.favorites())
        assertEquals(listOf("pkg.a/A", "pkg.c/C"), LauncherPrefs(context).favorites())
    }

    @Test
    fun moveFavorite_movesUpDownAndClampsBoundaries() {
        prefs.ensureInitialized(listOf("a", "b", "c"))

        assertTrue(prefs.moveFavorite("c", -1))
        assertEquals(listOf("a", "c", "b"), prefs.favorites())

        assertTrue(prefs.moveFavorite("a", 2))
        assertEquals(listOf("c", "b", "a"), prefs.favorites())

        // Already at boundaries -> no-op returning false.
        assertFalse(prefs.moveFavorite("c", -1))
        assertFalse(prefs.moveFavorite("a", 1))
        assertFalse(prefs.moveFavorite("missing", 1))
        assertEquals(listOf("c", "b", "a"), prefs.favorites())

        // Large deltas clamp cleanly to ends.
        assertTrue(prefs.moveFavorite("c", 99))
        assertEquals(listOf("b", "a", "c"), prefs.favorites())

        assertTrue(prefs.moveFavorite("c", -99))
        assertEquals(listOf("c", "b", "a"), prefs.favorites())
        assertEquals(listOf("c", "b", "a"), LauncherPrefs(context).favorites())
    }

    @Test
    fun toggleHidden_hidesAtomicallyRemovesFavoriteAndAllowsUnhide() {
        prefs.ensureInitialized(listOf("a", "b", "c"))

        assertTrue(prefs.toggleHidden("b"))
        assertTrue(prefs.isHidden("b"))
        assertEquals(setOf("b"), prefs.hidden())
        assertFalse(prefs.isFavorite("b"))
        assertEquals(listOf("a", "c"), prefs.favorites())

        // Verify persisted atomically when read from a fresh instance.
        val reloaded = LauncherPrefs(context)
        assertEquals(setOf("b"), reloaded.hidden())
        assertEquals(listOf("a", "c"), reloaded.favorites())

        // Unhide restores visibility without re-adding to favorites.
        assertFalse(prefs.toggleHidden("b"))
        assertFalse(prefs.isHidden("b"))
        assertTrue(prefs.hidden().isEmpty())
        assertFalse(prefs.isFavorite("b"))
        assertEquals(listOf("a", "c"), prefs.favorites())
    }

    @Test
    fun setCustomLabel_trimsRemovesBlankOrDefaultAndKeepsCacheConsistent() {
        prefs.setCustomLabel("pkg.mail/Main", "  Work Mail  ", defaultLabel = "Gmail")
        assertEquals("Work Mail", prefs.customLabel("pkg.mail/Main"))
        assertEquals(mapOf("pkg.mail/Main" to "Work Mail"), prefs.customLabels())

        // Update existing label and add second label.
        prefs.setCustomLabel("pkg.mail/Main", "Inbox", defaultLabel = "Gmail")
        prefs.setCustomLabel("pkg.chat/Main", "Chat", defaultLabel = "Messages")
        assertEquals("Inbox", prefs.customLabel("pkg.mail/Main"))
        assertEquals(
            mapOf("pkg.mail/Main" to "Inbox", "pkg.chat/Main" to "Chat"),
            prefs.customLabels(),
        )
        assertEquals(prefs.customLabels(), LauncherPrefs(context).customLabels())

        // Matching defaultLabel (even padded with spaces) removes the custom entry.
        prefs.setCustomLabel("pkg.mail/Main", "  Gmail  ", defaultLabel = "Gmail")
        assertNull(prefs.customLabel("pkg.mail/Main"))
        assertEquals(mapOf("pkg.chat/Main" to "Chat"), prefs.customLabels())

        // Blank or null removes the entry cleanly.
        prefs.setCustomLabel("pkg.chat/Main", "   ", defaultLabel = "Messages")
        assertNull(prefs.customLabel("pkg.chat/Main"))
        assertTrue(prefs.customLabels().isEmpty())

        prefs.setCustomLabel("pkg.cam/Main", "Lens")
        assertEquals("Lens", prefs.customLabel("pkg.cam/Main"))
        prefs.setCustomLabel("pkg.cam/Main", null)
        assertNull(prefs.customLabel("pkg.cam/Main"))
        assertTrue(LauncherPrefs(context).customLabels().isEmpty())
    }

    @Test
    fun clock24Hour_fontsAndHomeLayout_persistAndSanitizeCorrectly() {
        // clock24Hour tri-state: default null -> true -> false -> null.
        assertNull(prefs.clock24Hour())
        prefs.setClock24Hour(true)
        assertEquals(true, prefs.clock24Hour())
        assertEquals(true, LauncherPrefs(context).clock24Hour())
        prefs.setClock24Hour(false)
        assertEquals(false, prefs.clock24Hour())
        prefs.setClock24Hour(null)
        assertNull(prefs.clock24Hour())

        // clockFontId & appFontId defaults, updates, and blank fallback.
        assertEquals(DEFAULT_FONT_ID, prefs.clockFontId())
        assertEquals(DEFAULT_FONT_ID, prefs.appFontId())
        prefs.setClockFontId("inter-bold.ttf")
        prefs.setAppFontId("manrope-medium.ttf")
        assertEquals("inter-bold.ttf", prefs.clockFontId())
        assertEquals("manrope-medium.ttf", prefs.appFontId())
        prefs.setClockFontId("   ")
        prefs.setAppFontId("")
        assertEquals(DEFAULT_FONT_ID, prefs.clockFontId())
        assertEquals(DEFAULT_FONT_ID, prefs.appFontId())

        // homeLayout persistence including clockStyle, iconSizeDp, and sanitization.
        assertEquals(HomeLayoutConfig(), prefs.homeLayout())
        val customLayout = HomeLayoutConfig(
            topPaddingDp = 152,
            widgetBottomGapDp = 24,
            clockAlign = HomeAlign.CENTER,
            appsAlign = HomeAlign.CENTER, // sanitized to START
            clockTextDp = 58f,
            clockStyle = ClockStyle.STACKED,
            rowHeightDp = 64,
            horizontalMarginDp = 32,
            iconSizeDp = 52,
        )
        prefs.setHomeLayout(customLayout)

        val cached = prefs.homeLayout()
        assertEquals(152, cached.topPaddingDp)
        assertEquals(24, cached.widgetBottomGapDp)
        assertEquals(HomeAlign.CENTER, cached.clockAlign)
        assertEquals(HomeAlign.START, cached.appsAlign)
        assertEquals(58f, cached.clockTextDp, 0.001f)
        assertEquals(ClockStyle.STACKED, cached.clockStyle)
        assertEquals(64, cached.rowHeightDp)
        assertEquals(32, cached.horizontalMarginDp)
        assertEquals(52, cached.iconSizeDp)
        assertEquals(cached, LauncherPrefs(context).homeLayout())
    }

    @Test
    fun customWidgets_addUpdateHeightMoveRemove() {
        val w1 = CustomWidgetItem(10, "com.w1", "com.w1.Provider", "Calendar", heightDp = 600)
        val w2 = CustomWidgetItem(20, "com.w2", "com.w2.Provider", "Notes", heightDp = 20)
        val w3 = CustomWidgetItem(30, "com.w3", "com.w3.Provider", "Clock", heightDp = 160)

        prefs.addCustomWidget(w1)
        prefs.addCustomWidget(w2)
        prefs.addCustomWidget(w3)

        val added = prefs.customWidgets()
        assertEquals(listOf(10, 20, 30), added.map { it.appWidgetId })
        assertEquals(CustomWidgetItem.MAX_HEIGHT_DP, added[0].heightDp)
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, added[1].heightDp)
        assertEquals(160, added[2].heightDp)

        // Update height with clamping.
        prefs.updateCustomWidgetHeight(20, 200)
        assertEquals(200, prefs.customWidgets().first { it.appWidgetId == 20 }.heightDp)
        prefs.updateCustomWidgetHeight(20, 10)
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, prefs.customWidgets().first { it.appWidgetId == 20 }.heightDp)

        // Move within bounds and reject out-of-bounds / unknown moves.
        assertTrue(prefs.moveCustomWidget(30, -1))
        assertEquals(listOf(10, 30, 20), prefs.customWidgets().map { it.appWidgetId })
        assertFalse(prefs.moveCustomWidget(10, -1))
        assertFalse(prefs.moveCustomWidget(20, 1))
        assertFalse(prefs.moveCustomWidget(999, 1))

        // Re-adding existing ID deduplicates instead of creating a duplicate entry.
        prefs.addCustomWidget(w1.copy(label = "Calendar Updated", heightDp = 180))
        assertEquals(listOf(30, 20, 10), prefs.customWidgets().map { it.appWidgetId })
        assertEquals("Calendar Updated", prefs.customWidgets().last().label)

        // Remove widget.
        prefs.removeCustomWidget(20)
        assertEquals(listOf(30, 10), prefs.customWidgets().map { it.appWidgetId })
        assertEquals(prefs.customWidgets(), LauncherPrefs(context).customWidgets())
    }

    @Test
    fun spacePages_addUpdateAndRemove() {
        val leftPage = prefs.addSpacePage(SpaceSide.LEFT)
        val rightPage = prefs.addSpacePage(SpaceSide.RIGHT)
        assertNotEquals(leftPage.id, rightPage.id)
        assertEquals(listOf(leftPage.id, rightPage.id), prefs.spacePages().map { it.id })
        assertEquals(SpaceSide.LEFT, prefs.spacePages()[0].side)
        assertEquals(SpaceSide.RIGHT, prefs.spacePages()[1].side)

        val updatedLeft = leftPage.copy(
            placementMode = PlacementMode.FREEFORM,
            gridCols = 5,
            gridRows = 7,
            items = listOf(
                SpaceItem.AppIcon("icon-1", "pkg.a/A", 0.1f, 0.2f, 0.2f, 0.15f, showLabel = false),
                SpaceItem.Widget("wid-1", 42, "com.w", "com.w.P", "Weather", 0.3f, 0.4f, 0.5f, 0.3f),
            ),
        )
        prefs.updateSpacePage(updatedLeft)

        val reloaded = LauncherPrefs(context).spacePages()
        assertEquals(2, reloaded.size)
        val reloadedLeft = reloaded.first { it.id == leftPage.id }
        assertEquals(PlacementMode.FREEFORM, reloadedLeft.placementMode)
        assertEquals(5, reloadedLeft.gridCols)
        assertEquals(7, reloadedLeft.gridRows)
        assertEquals(2, reloadedLeft.items.size)
        assertTrue(reloadedLeft.items[0] is SpaceItem.AppIcon)
        assertTrue(reloadedLeft.items[1] is SpaceItem.Widget)

        prefs.removeSpacePage(leftPage.id)
        assertEquals(listOf(rightPage.id), prefs.spacePages().map { it.id })
        assertEquals(listOf(rightPage.id), LauncherPrefs(context).spacePages().map { it.id })
    }

    @Test
    fun reset_clearsAllCachesAndRestoresDefaults() {
        prefs.ensureInitialized(listOf("old.a/A", "old.b/B"))
        prefs.toggleHidden("old.hidden/H")
        prefs.setCustomLabel("old.a/A", "Custom A")
        prefs.setHideFavoriteLabels(true)
        prefs.setClock24Hour(true)
        prefs.setClockFontId("custom-clock.ttf")
        prefs.setAppFontId("custom-app.ttf")
        prefs.setHomeLayout(HomeLayoutConfig(topPaddingDp = 240, clockStyle = ClockStyle.STACKED, iconSizeDp = 56))
        prefs.addCustomWidget(CustomWidgetItem(11, "com.w", "com.w.P", "W", 180))
        prefs.addSpacePage(SpaceSide.LEFT)
        prefs.setWeatherLocation(WeatherLocation(35.68, 139.65, "Tokyo", isManual = true))
        prefs.setCachedWeather(WeatherSnapshot(20.0, 19.0, 24.0, 15.0, 0, true, "Tokyo", 123456L))

        prefs.reset(listOf("def.1/A", "", "def.2/B"))

        assertEquals(listOf("def.1/A", "def.2/B"), prefs.favorites())
        assertTrue(prefs.isFavorite("def.1/A"))
        assertFalse(prefs.isFavorite("old.a/A"))
        assertTrue(prefs.hidden().isEmpty())
        assertTrue(prefs.customLabels().isEmpty())
        assertFalse(prefs.hideFavoriteLabels())
        assertNull(prefs.clock24Hour())
        assertEquals(DEFAULT_FONT_ID, prefs.clockFontId())
        assertEquals(DEFAULT_FONT_ID, prefs.appFontId())
        assertEquals(HomeLayoutConfig(), prefs.homeLayout())
        assertTrue(prefs.customWidgets().isEmpty())
        assertTrue(prefs.spacePages().isEmpty())
        assertNull(prefs.weatherLocation())
        assertNull(prefs.cachedWeather())

        // reset marks initialized = true, so a subsequent ensureInitialized must not overwrite.
        prefs.ensureInitialized(listOf("other/X"))
        assertEquals(listOf("def.1/A", "def.2/B"), prefs.favorites())
    }

    @Test
    fun corruptJsonInSharedPreferences_recoversCleanlyWithoutCrashing() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("favorite_keys", "{not-a-json-array")
            .putString("custom_labels", "[not-an-object")
            .putString("weather_location", "corrupt{{{")
            .putString("weather_cache", "{\"tempC\":\"nan-string\"}")
            .putString("home_layout", "<<<broken>>>")
            .putString("custom_widgets", "{bad-array")
            .putString("space_pages", "not json at all")
            .commit()

        val fresh = LauncherPrefs(context)
        assertTrue(fresh.favorites().isEmpty())
        assertTrue(fresh.customLabels().isEmpty())
        assertNull(fresh.weatherLocation())
        assertNull(fresh.cachedWeather())
        assertEquals(HomeLayoutConfig(), fresh.homeLayout())
        assertTrue(fresh.customWidgets().isEmpty())
        assertTrue(fresh.spacePages().isEmpty())
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
        const val DEFAULT_FONT_ID = "archia-regular.ttf"
    }
}
