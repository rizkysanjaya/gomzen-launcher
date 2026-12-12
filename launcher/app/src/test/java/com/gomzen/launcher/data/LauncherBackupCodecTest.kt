/*
 * Header Doc:
 * - Purpose: Robolectric unit tests verifying LauncherBackupCodec JSON export/import round-trips, widget stripping, malformed payload rejection, and LauncherPrefs onboarding persistence across reset.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: LauncherBackupCodec, BackupImportResult, LauncherPrefs, HomeLayoutConfig, IconStyleConfig, SpacePageConfig, SpaceItem, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: LauncherBackupCodecTest.
 * - Side effects: Reads and clears Robolectric in-memory SharedPreferences ("niagara_core") per test.
 */
package com.gomzen.launcher.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.model.ClockStyle
import com.gomzen.launcher.model.HomeAlign
import com.gomzen.launcher.model.HomeLayoutConfig
import com.gomzen.launcher.model.IconShape
import com.gomzen.launcher.model.IconStyleConfig
import com.gomzen.launcher.model.PlacementMode
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpacePageConfig
import com.gomzen.launcher.model.SpaceSide
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherBackupCodecTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
    }

    @Test
    fun exportResetImport_roundTripsAllFieldsAndStripsNonPortableWidgets() {
        val expectedFavorites = listOf("pkg.mail/Main", "pkg.chat/Main", "pkg.browser/Main")
        val expectedHidden = setOf("pkg.bloat/Main", "pkg.debug/Main")
        val expectedLabels = mapOf(
            "pkg.mail/Main" to "Work Mail",
            "pkg.chat/Main" to "Messages",
        )
        val expectedFolders = mapOf(
            "pkg.mail/Main" to listOf("pkg.calendar/Main", "pkg.notes/Main"),
            "pkg.chat/Main" to listOf("pkg.phone/Main"),
        )
        val expectedIconStyle = IconStyleConfig(
            iconPackPackage = "com.example.iconpack",
            shape = IconShape.SQUIRCLE,
            themedIcons = true,
        )
        val expectedLayout = HomeLayoutConfig(
            topPaddingDp = 164,
            widgetBottomGapDp = 28,
            clockAlign = HomeAlign.CENTER,
            appsAlign = HomeAlign.END,
            clockTextDp = 60f,
            clockStyle = ClockStyle.STACKED,
            rowHeightDp = 64,
            horizontalMarginDp = 32,
            iconSizeDp = 52,
        )
        val leftAppIcon = SpaceItem.AppIcon(
            id = "app-left-1",
            appKey = "pkg.camera/Main",
            xFrac = 0.25f,
            yFrac = 0.2f,
            wFrac = 0.25f,
            hFrac = 0.16f,
            showLabel = false,
        )
        val leftWidget = SpaceItem.Widget(
            id = "wid-left-1",
            appWidgetId = 77,
            providerPackage = "com.example.weather",
            providerClass = "com.example.weather.WidgetProvider",
            label = "Weather",
            xFrac = 0f,
            yFrac = 0.5f,
            wFrac = 1f,
            hFrac = 0.3f,
        )
        val rightAppIcon = SpaceItem.AppIcon(
            id = "app-right-1",
            appKey = "pkg.music/Main",
            xFrac = 0.5f,
            yFrac = 0.1f,
            wFrac = 0.2f,
            hFrac = 0.15f,
            showLabel = true,
        )
        val leftPage = SpacePageConfig(
            id = "space_left_1",
            side = SpaceSide.LEFT,
            placementMode = PlacementMode.FREEFORM,
            gridCols = 5,
            gridRows = 8,
            items = listOf(leftAppIcon, leftWidget),
        )
        val rightPage = SpacePageConfig(
            id = "space_right_1",
            side = SpaceSide.RIGHT,
            placementMode = PlacementMode.SNAP_GRID,
            gridCols = 4,
            gridRows = 6,
            items = listOf(rightAppIcon),
        )

        prefs.setFavorites(expectedFavorites)
        prefs.setHidden(expectedHidden)
        prefs.setCustomLabels(expectedLabels)
        prefs.setPopupFolders(expectedFolders)
        prefs.setHideFavoriteLabels(true)
        prefs.setClock24Hour(true)
        prefs.setClockFontId("inter-bold.ttf")
        prefs.setAppFontId("manrope-medium.ttf")
        prefs.setIconStyle(expectedIconStyle)
        prefs.setHomeLayout(expectedLayout)
        prefs.setShowWeather(false)
        prefs.setUseFahrenheit(true)
        prefs.setShowCalendarAgenda(false)
        prefs.setShowMediaPlayer(false)
        prefs.setDoubleTapToLock(false)
        prefs.setSwipeDownStatusBar(false)
        prefs.setSpacePages(listOf(leftPage, rightPage))

        val exportedJson = LauncherBackupCodec.exportJson(prefs)

        // Verify exported schema metadata, pretty formatting, and widget stripping at export time.
        assertTrue(exportedJson.contains("\n  "))
        val root = JSONObject(exportedJson)
        assertEquals(LauncherBackupCodec.SCHEMA_VERSION, root.getInt("version"))
        assertTrue(root.getLong("exportedAtMs") > 0L)
        assertEquals(1, root.getInt("clock24Hour"))
        val exportedPages = root.getJSONArray("spacePages")
        assertEquals(2, exportedPages.length())
        assertEquals(1, exportedPages.getJSONObject(0).getJSONArray("items").length())
        assertEquals(
            "app",
            exportedPages.getJSONObject(0).getJSONArray("items").getJSONObject(0).getString("type"),
        )

        // Reset everything to defaults before importing back.
        prefs.reset(listOf("pkg.default/Main"))
        assertEquals(listOf("pkg.default/Main"), prefs.favorites())
        assertTrue(prefs.hidden().isEmpty())
        assertTrue(prefs.customLabels().isEmpty())
        assertTrue(prefs.popupFolders().isEmpty())
        assertTrue(prefs.spacePages().isEmpty())

        val importResult = LauncherBackupCodec.importJson(exportedJson, prefs)
        assertTrue(importResult.isSuccess)
        assertEquals(
            BackupImportResult(
                favoritesCount = expectedFavorites.size,
                spacesCount = 2,
                foldersCount = expectedFolders.size,
            ),
            importResult.getOrNull(),
        )

        // Verify both cached instance and a freshly reloaded LauncherPrefs instance.
        for (target in listOf(prefs, LauncherPrefs(context))) {
            assertEquals(expectedFavorites, target.favorites())
            assertEquals(expectedHidden, target.hidden())
            assertEquals(expectedLabels, target.customLabels())
            assertEquals(expectedFolders, target.popupFolders())
            assertTrue(target.hideFavoriteLabels())
            assertEquals(true, target.clock24Hour())
            assertEquals("inter-bold.ttf", target.clockFontId())
            assertEquals("manrope-medium.ttf", target.appFontId())
            assertEquals(expectedIconStyle, target.iconStyle())
            assertEquals(expectedLayout, target.homeLayout())
            assertFalse(target.showWeather())
            assertTrue(target.useFahrenheit())
            assertFalse(target.showCalendarAgenda())
            assertFalse(target.showMediaPlayer())
            assertFalse(target.doubleTapToLock())
            assertFalse(target.swipeDownStatusBar())
            assertTrue(target.onboardingCompleted())

            val pages = target.spacePages()
            assertEquals(2, pages.size)
            assertEquals(leftPage.copy(items = listOf(leftAppIcon)), pages[0])
            assertEquals(rightPage, pages[1])
            assertTrue(pages.flatMap { it.items }.all { it is SpaceItem.AppIcon })
        }
    }

    @Test
    fun exportImport_preservesClock24HourTriStateAndStripsWidgetsOnImport() {
        // Test 12-hour (false -> 0) and system default (null -> -1) round-trips.
        prefs.setClock24Hour(false)
        val json12h = LauncherBackupCodec.exportJson(prefs)
        assertEquals(0, JSONObject(json12h).getInt("clock24Hour"))
        prefs.setClock24Hour(true)
        assertTrue(LauncherBackupCodec.importJson(json12h, prefs).isSuccess)
        assertEquals(false, prefs.clock24Hour())

        prefs.setClock24Hour(null)
        val jsonSystem = LauncherBackupCodec.exportJson(prefs)
        assertEquals(-1, JSONObject(jsonSystem).getInt("clock24Hour"))
        prefs.setClock24Hour(false)
        assertTrue(LauncherBackupCodec.importJson(jsonSystem, prefs).isSuccess)
        assertNull(prefs.clock24Hour())

        // Hand-crafted backup containing a widget inside spacePages must strip the widget on import.
        val handCraftedWithWidget = """
            {
              "version": 1,
              "favorites": ["pkg.a/Main"],
              "spacePages": [
                {
                  "id": "space_custom",
                  "side": "LEFT",
                  "placementMode": "SNAP_GRID",
                  "gridCols": 4,
                  "gridRows": 6,
                  "items": [
                    {
                      "type": "app",
                      "id": "a1",
                      "appKey": "pkg.a/Main",
                      "xFrac": 0.0,
                      "yFrac": 0.0,
                      "wFrac": 0.25,
                      "hFrac": 0.16,
                      "showLabel": true
                    },
                    {
                      "type": "widget",
                      "id": "w1",
                      "appWidgetId": 99,
                      "providerPackage": "com.w",
                      "providerClass": "com.w.P",
                      "label": "Injected Widget",
                      "xFrac": 0.0,
                      "yFrac": 0.5,
                      "wFrac": 1.0,
                      "hFrac": 0.3
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = LauncherBackupCodec.importJson(handCraftedWithWidget, prefs)
        assertTrue(result.isSuccess)
        assertEquals(1, prefs.spacePages().size)
        val items = prefs.spacePages()[0].items
        assertEquals(1, items.size)
        assertTrue(items[0] is SpaceItem.AppIcon)
        assertEquals("pkg.a/Main", (items[0] as SpaceItem.AppIcon).appKey)
    }

    @Test
    fun importJson_rejectsMalformedWrongVersionOrNonObjectWithoutMutatingPrefs() {
        val originalFavorites = listOf("pkg.keep/Main", "pkg.stay/Main")
        val originalHidden = setOf("pkg.secret/Main")
        val originalLabels = mapOf("pkg.keep/Main" to "Keep")
        val originalFolders = mapOf("pkg.keep/Main" to listOf("pkg.sub/Main"))
        val originalIconStyle = IconStyleConfig("com.pack.keep", IconShape.CIRCLE, themedIcons = true)
        val originalLayout = HomeLayoutConfig(topPaddingDp = 200, clockStyle = ClockStyle.STACKED)
        val originalSpace = SpacePageConfig(
            id = "space_keep",
            side = SpaceSide.RIGHT,
            items = listOf(SpaceItem.AppIcon("i1", "pkg.keep/Main", 0f, 0f, 0.25f, 0.16f)),
        )

        prefs.setFavorites(originalFavorites)
        prefs.setHidden(originalHidden)
        prefs.setCustomLabels(originalLabels)
        prefs.setPopupFolders(originalFolders)
        prefs.setHideFavoriteLabels(true)
        prefs.setClock24Hour(true)
        prefs.setClockFontId("keep-clock.ttf")
        prefs.setAppFontId("keep-app.ttf")
        prefs.setIconStyle(originalIconStyle)
        prefs.setHomeLayout(originalLayout)
        prefs.setShowWeather(false)
        prefs.setUseFahrenheit(true)
        prefs.setShowCalendarAgenda(false)
        prefs.setShowMediaPlayer(false)
        prefs.setDoubleTapToLock(false)
        prefs.setSwipeDownStatusBar(false)
        prefs.setSpacePages(listOf(originalSpace))

        val invalidPayloads = listOf(
            "",
            "   ",
            "{not valid json",
            "{\"version\": 1} trailing",
            "[1, 2, 3]",
            "\"just a string\"",
            "42",
            "true",
            "null",
            "{}",
            "{\"version\": 0, \"favorites\": []}",
            "{\"version\": -1, \"favorites\": []}",
            "{\"version\": ${LauncherBackupCodec.SCHEMA_VERSION + 1}, \"favorites\": []}",
            "{\"version\": \"1\", \"favorites\": []}",
            "{\"version\": 1.5, \"favorites\": []}",
            "{\"version\": null, \"favorites\": []}",
        )

        for (payload in invalidPayloads) {
            val result = LauncherBackupCodec.importJson(payload, prefs)
            assertTrue("Expected failure for payload: $payload", result.isFailure)
            assertTrue(
                "Expected IllegalArgumentException for payload: $payload",
                result.exceptionOrNull() is IllegalArgumentException,
            )
        }

        // Verify none of the existing preferences were mutated.
        assertEquals(originalFavorites, prefs.favorites())
        assertEquals(originalHidden, prefs.hidden())
        assertEquals(originalLabels, prefs.customLabels())
        assertEquals(originalFolders, prefs.popupFolders())
        assertTrue(prefs.hideFavoriteLabels())
        assertEquals(true, prefs.clock24Hour())
        assertEquals("keep-clock.ttf", prefs.clockFontId())
        assertEquals("keep-app.ttf", prefs.appFontId())
        assertEquals(originalIconStyle, prefs.iconStyle())
        assertEquals(originalLayout, prefs.homeLayout())
        assertFalse(prefs.showWeather())
        assertTrue(prefs.useFahrenheit())
        assertFalse(prefs.showCalendarAgenda())
        assertFalse(prefs.showMediaPlayer())
        assertFalse(prefs.doubleTapToLock())
        assertFalse(prefs.swipeDownStatusBar())
        assertEquals(listOf(originalSpace), prefs.spacePages())
        assertFalse(prefs.onboardingCompleted())
    }

    @Test
    fun onboardingCompleted_startsFalsePersistsTrueAndSurvivesReset() {
        assertFalse(prefs.onboardingCompleted())

        prefs.ensureInitialized(listOf("pkg.a/Main"))
        assertFalse(prefs.onboardingCompleted())

        prefs.setOnboardingCompleted(true)
        assertTrue(prefs.onboardingCompleted())
        assertTrue(LauncherPrefs(context).onboardingCompleted())

        prefs.reset(listOf("pkg.default/Main"))
        assertTrue(prefs.onboardingCompleted())
        assertTrue(LauncherPrefs(context).onboardingCompleted())
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
    }
}
