/*
 * Header Doc:
 * - Purpose: Robolectric unit tests verifying LauncherPrefs.migrateLegacyAppKeys across all persisted app-key structures, InstalledApp.legacyKey backwards compatibility, Koin singleton WidgetHostManager resolution, applicationContext retention, and safe orphan widget ID reconciliation.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: LauncherApp, LauncherPrefs, AppRepository, SpacePageConfig, SpaceItem, SpaceSide, PlacementMode, WidgetHostManager, Koin GlobalContext, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: AppKeyMigrationTest.
 * - Side effects: Clears Robolectric SharedPreferences ("niagara_core") per test and stops Koin GlobalContext in tearDown.
 */
package com.gomzen.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.LauncherApp
import com.gomzen.launcher.model.PlacementMode
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpacePageConfig
import com.gomzen.launcher.model.SpaceSide
import com.gomzen.launcher.widget.WidgetHostManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppKeyMigrationTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun migrateLegacyAppKeys_migratesAllPersistedStructuresAndPreservesUnmappedKeys() {
        val oldMail = "a:com.example.mail/com.example.mail.Main#10"
        val newMail = "a:com.example.mail/com.example.mail.Main#1001"
        val oldDocs = "a:com.example.docs/com.example.docs.Main#10"
        val newDocs = "a:com.example.docs/com.example.docs.Main#1001"
        val oldHidden = "a:com.example.secret/com.example.secret.Main#10"
        val newHidden = "a:com.example.secret/com.example.secret.Main#1001"
        val oldChild = "a:com.example.chat/com.example.chat.Main#10"
        val newChild = "a:com.example.chat/com.example.chat.Main#1001"

        val unmappedFav = "a:com.example.browser/com.example.browser.Main#0"
        val unmappedHidden = "a:com.example.debug/com.example.debug.Main#0"
        val unmappedOwner = "a:com.example.notes/com.example.notes.Main#0"
        val unmappedChild = "a:com.example.calc/com.example.calc.Main#0"

        prefs.setFavorites(listOf(oldMail, unmappedFav, oldDocs))
        prefs.setHidden(setOf(oldHidden, unmappedHidden))
        prefs.setCustomLabels(
            mapOf(
                oldMail to "Work Mail",
                unmappedFav to "Web",
            )
        )
        prefs.setPopupFolders(
            mapOf(
                oldMail to listOf(oldChild, unmappedChild),
                unmappedOwner to listOf(oldDocs, unmappedChild),
            )
        )
        val widgetItem = SpaceItem.Widget(
            id = "w_1",
            appWidgetId = 77,
            providerPackage = "com.example.clock",
            providerClass = "com.example.clock.ClockWidget",
            label = "Clock",
            xFrac = 0f,
            yFrac = 0.5f,
            wFrac = 0.5f,
            hFrac = 0.25f,
        )
        val page = SpacePageConfig(
            id = "space_work",
            side = SpaceSide.RIGHT,
            placementMode = PlacementMode.SNAP_GRID,
            items = listOf(
                SpaceItem.AppIcon(
                    id = "icon_1",
                    appKey = oldMail,
                    xFrac = 0f,
                    yFrac = 0f,
                    wFrac = 0.25f,
                    hFrac = 0.16f,
                    showLabel = true,
                ),
                SpaceItem.AppIcon(
                    id = "icon_2",
                    appKey = unmappedFav,
                    xFrac = 0.25f,
                    yFrac = 0f,
                    wFrac = 0.25f,
                    hFrac = 0.16f,
                    showLabel = false,
                ),
                widgetItem,
            ),
        )
        prefs.setSpacePages(listOf(page))

        val migrationMap = mapOf(
            oldMail to newMail,
            oldDocs to newDocs,
            oldHidden to newHidden,
            oldChild to newChild,
        )

        assertTrue(prefs.migrateLegacyAppKeys(migrationMap))

        // Verify both cached state and freshly reloaded SharedPreferences state match.
        val expectedFavorites = listOf(newMail, unmappedFav, newDocs)
        val expectedHidden = setOf(newHidden, unmappedHidden)
        val expectedLabels = mapOf(newMail to "Work Mail", unmappedFav to "Web")
        val expectedFolders = mapOf(
            newMail to listOf(newChild, unmappedChild),
            unmappedOwner to listOf(newDocs, unmappedChild),
        )
        val expectedItems = listOf(
            SpaceItem.AppIcon(
                id = "icon_1",
                appKey = newMail,
                xFrac = 0f,
                yFrac = 0f,
                wFrac = 0.25f,
                hFrac = 0.16f,
                showLabel = true,
            ),
            SpaceItem.AppIcon(
                id = "icon_2",
                appKey = unmappedFav,
                xFrac = 0.25f,
                yFrac = 0f,
                wFrac = 0.25f,
                hFrac = 0.16f,
                showLabel = false,
            ),
            widgetItem,
        )

        for (reader in listOf(prefs, LauncherPrefs(context))) {
            assertEquals(expectedFavorites, reader.favorites())
            assertTrue(reader.isFavorite(newMail))
            assertFalse(reader.isFavorite(oldMail))
            assertEquals(expectedHidden, reader.hidden())
            assertEquals(expectedLabels, reader.customLabels())
            assertEquals(expectedFolders, reader.popupFolders())
            assertEquals(1, reader.spacePages().size)
            assertEquals(expectedItems, reader.spacePages().first().items)
        }

        // Running the same migration again must be an idempotent no-op.
        assertFalse(prefs.migrateLegacyAppKeys(migrationMap))
    }

    @Test
    fun migrateLegacyAppKeys_deduplicatesAndResolvesCollisionsCleanly() {
        val oldOwner = "a:com.example.mail/com.example.mail.Main#10"
        val newOwner = "a:com.example.mail/com.example.mail.Main#1001"
        val oldChild = "a:com.example.chat/com.example.chat.Main#10"
        val newChild = "a:com.example.chat/com.example.chat.Main#1001"
        val keepApp = "a:com.example.keep/com.example.keep.Main#0"

        prefs.setFavorites(listOf(oldOwner, newOwner, keepApp))
        prefs.setHidden(setOf(oldChild, newChild))
        prefs.setCustomLabels(
            mapOf(
                oldOwner to "Legacy Mail",
                newOwner to "Current Mail",
            )
        )
        prefs.setPopupFolders(
            mapOf(
                oldOwner to listOf(oldChild, keepApp, newOwner),
                newOwner to listOf(newChild, keepApp),
            )
        )

        assertTrue(
            prefs.migrateLegacyAppKeys(
                mapOf(
                    oldOwner to newOwner,
                    oldChild to newChild,
                )
            )
        )

        assertEquals(listOf(newOwner, keepApp), prefs.favorites())
        assertEquals(setOf(newChild), prefs.hidden())
        assertEquals(mapOf(newOwner to "Current Mail"), prefs.customLabels())
        assertEquals(mapOf(newOwner to listOf(newChild, keepApp)), prefs.popupFolders())
    }

    @Test
    fun migrateLegacyAppKeys_noOpsWhenIdentityEmptyOrUnmatched() {
        val stableKey = "a:com.example.mail/com.example.mail.Main#0"
        prefs.setFavorites(listOf(stableKey))
        prefs.setCustomLabels(mapOf(stableKey to "Mail"))

        assertFalse(prefs.migrateLegacyAppKeys(emptyMap()))
        assertFalse(prefs.migrateLegacyAppKeys(mapOf(stableKey to stableKey)))
        assertFalse(
            prefs.migrateLegacyAppKeys(
                mapOf("a:com.example.other/Main#10" to "a:com.example.other/Main#20")
            )
        )

        assertEquals(listOf(stableKey), prefs.favorites())
        assertEquals(mapOf(stableKey to "Mail"), prefs.customLabels())
    }

    @Test
    fun installedApp_legacyKeyDefaultsToKeyAndSupportsExplicitValue() {
        val user = Process.myUserHandle()
        val component = ComponentName("com.example.mail", "com.example.mail.Main")

        val defaultLegacy = AppRepository.InstalledApp(
            key = "a:com.example.mail/com.example.mail.Main#0",
            component = component,
            label = "Mail",
            user = user,
        )
        assertEquals(defaultLegacy.key, defaultLegacy.legacyKey)

        val migratedApp = AppRepository.InstalledApp(
            key = "a:com.example.mail/com.example.mail.Main#42",
            component = component,
            label = "Mail",
            user = user,
            isWorkProfile = true,
            legacyKey = "a:com.example.mail/com.example.mail.Main#10",
        )
        assertEquals("a:com.example.mail/com.example.mail.Main#42", migratedApp.key)
        assertEquals("a:com.example.mail/com.example.mail.Main#10", migratedApp.legacyKey)
    }

    @Test
    fun koinSingletonWidgetHostManager_resolvesSingleInstanceAndReconcilesOrphansSafely() {
        val app = ApplicationProvider.getApplicationContext<LauncherApp>()
        if (GlobalContext.getOrNull() == null) {
            app.onCreate()
        }
        val koin = GlobalContext.getOrNull()
        assertNotNull("Expected Koin GlobalContext to be started", koin)

        val first = koin!!.get<WidgetHostManager>()
        val second = koin.get<WidgetHostManager>()
        assertNotNull(first)
        assertSame(first, second)

        // Verify WidgetHostManager retains applicationContext rather than a transient ContextWrapper.
        val wrapped = WidgetHostManager(ContextWrapper(context))
        val appContextField = WidgetHostManager::class.java.getDeclaredField("appContext").apply {
            isAccessible = true
        }
        assertSame(context.applicationContext, appContextField.get(wrapped))

        // Orphan reconciliation must execute cleanly on API 34 without crashing.
        assertTrue(first.reconcileOrphanWidgetIds(emptySet()) >= 0)
        assertTrue(first.reconcileOrphanWidgetIds(setOf(101, 202)) >= 0)
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
    }
}
