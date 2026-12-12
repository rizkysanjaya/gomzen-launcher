/*
 * Header Doc:
 * - Purpose: Offline Robolectric unit tests for PopupFolder JSON map serialization/sanitization and LauncherPrefs popup folder & calendar agenda integration.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: PopupFolder, LauncherPrefs, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: PopupFolderTest.
 * - Side effects: Reads, writes, and clears Robolectric in-memory SharedPreferences ("niagara_core") per test.
 */
package com.gomzen.launcher.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.data.LauncherPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PopupFolderTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
    }

    @Test
    fun encodeAndDecodeMap_roundTripsPreservingOrder() {
        val folder = PopupFolder(
            ownerKey = "pkg.mail/Main",
            appKeys = listOf("pkg.chat/Main", "pkg.cal/Main"),
        )
        assertEquals("pkg.mail/Main", folder.ownerKey)
        assertEquals(listOf("pkg.chat/Main", "pkg.cal/Main"), folder.appKeys)

        val input = linkedMapOf(
            folder.ownerKey to folder.appKeys,
            "pkg.media/Main" to listOf("pkg.music/Main", "pkg.podcast/Main", "pkg.video/Main"),
        )

        val encoded = PopupFolder.encodeMap(input)
        val decoded = PopupFolder.decodeMap(encoded)

        assertEquals(input, decoded)
        assertEquals(listOf("pkg.mail/Main", "pkg.media/Main"), decoded.keys.toList())
        assertEquals(listOf("pkg.music/Main", "pkg.podcast/Main", "pkg.video/Main"), decoded["pkg.media/Main"])
    }

    @Test
    fun decodeMap_trimsDeduplicatesRemovesSelfAndPrunesEmptyEntries() {
        val raw = """
            {
              "   ": ["pkg.a/A"],
              " pkg.owner/Main ": [" pkg.a/A ", "pkg.owner/Main", "pkg.a/A", "", "   ", "pkg.b/B", null, 42],
              "pkg.selfonly/Main": ["pkg.selfonly/Main", " "],
              "pkg.empty/Main": [],
              "pkg.invalidValue/Main": "not-an-array"
            }
        """.trimIndent()

        val decoded = PopupFolder.decodeMap(raw)

        assertEquals(
            mapOf("pkg.owner/Main" to listOf("pkg.a/A", "pkg.b/B")),
            decoded,
        )
    }

    @Test
    fun encodeMap_normalizesAndPrunesInvalidEntries() {
        val dirty = linkedMapOf(
            "   " to listOf("pkg.a/A"),
            " pkg.owner/Main " to listOf(" pkg.x/X ", "pkg.owner/Main", "pkg.x/X", "", "pkg.y/Y"),
            "pkg.onlyself/Main" to listOf("pkg.onlyself/Main", "   "),
            "pkg.empty/Main" to emptyList(),
        )

        val encoded = PopupFolder.encodeMap(dirty)
        val decoded = PopupFolder.decodeMap(encoded)

        assertEquals(
            mapOf("pkg.owner/Main" to listOf("pkg.x/X", "pkg.y/Y")),
            decoded,
        )
    }

    @Test
    fun decodeMap_recoversCleanlyOnCorruptJson() {
        assertTrue(PopupFolder.decodeMap(null).isEmpty())
        assertTrue(PopupFolder.decodeMap("").isEmpty())
        assertTrue(PopupFolder.decodeMap("   ").isEmpty())
        assertTrue(PopupFolder.decodeMap("{not-valid-json").isEmpty())
        assertTrue(PopupFolder.decodeMap("[1, 2, 3]").isEmpty())
        assertTrue(PopupFolder.decodeMap("<<<corrupt>>>").isEmpty())
    }

    @Test
    fun launcherPrefs_setFolderAppsFolderAppsAndResetIntegration() {
        assertTrue(prefs.popupFolders().isEmpty())
        assertTrue(prefs.folderApps("pkg.mail/Main").isEmpty())
        assertTrue(prefs.showCalendarAgenda())

        prefs.setFolderApps(
            "pkg.mail/Main",
            listOf(" pkg.chat/Main ", "pkg.mail/Main", "pkg.chat/Main", "", "pkg.notes/Main"),
        )
        assertEquals(listOf("pkg.chat/Main", "pkg.notes/Main"), prefs.folderApps("pkg.mail/Main"))
        assertEquals(
            mapOf("pkg.mail/Main" to listOf("pkg.chat/Main", "pkg.notes/Main")),
            prefs.popupFolders(),
        )

        // Verify persistence from a fresh LauncherPrefs instance.
        val reloaded = LauncherPrefs(context)
        assertEquals(listOf("pkg.chat/Main", "pkg.notes/Main"), reloaded.folderApps("pkg.mail/Main"))
        assertEquals(prefs.popupFolders(), reloaded.popupFolders())

        // Blank ownerKey is ignored.
        prefs.setFolderApps("   ", listOf("pkg.a/A"))
        assertEquals(1, prefs.popupFolders().size)

        // Setting self-only or empty list removes the entry cleanly.
        prefs.setFolderApps("pkg.mail/Main", listOf("pkg.mail/Main", "   "))
        assertTrue(prefs.folderApps("pkg.mail/Main").isEmpty())
        assertTrue(prefs.popupFolders().isEmpty())
        assertTrue(LauncherPrefs(context).popupFolders().isEmpty())

        // Populate folder & disable calendar agenda, then verify reset clears cache and restores defaults.
        prefs.setFolderApps("pkg.cam/Main", listOf("pkg.gallery/Main"))
        prefs.setShowCalendarAgenda(false)
        assertFalse(prefs.showCalendarAgenda())
        assertEquals(listOf("pkg.gallery/Main"), prefs.folderApps("pkg.cam/Main"))

        prefs.reset(listOf("def.a/A"))

        assertTrue(prefs.popupFolders().isEmpty())
        assertTrue(prefs.folderApps("pkg.cam/Main").isEmpty())
        assertTrue(prefs.showCalendarAgenda())
        assertTrue(LauncherPrefs(context).popupFolders().isEmpty())
        assertTrue(LauncherPrefs(context).showCalendarAgenda())
    }

    @Test
    fun launcherPrefs_corruptPopupFoldersJsonRecoversCleanly() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("popup_folders", "{broken-json")
            .commit()

        val fresh = LauncherPrefs(context)
        assertTrue(fresh.popupFolders().isEmpty())
        assertTrue(fresh.folderApps("pkg.mail/Main").isEmpty())
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
    }
}
