/*
 * Header Doc:
 * - Purpose: Robolectric unit tests verifying IconPackManager appfilter.xml parsing, malformed/duplicate handling, missing-pack safety, and IconLoader cache invalidation and palette updates.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: IconPackManager, IconLoader, LauncherPrefs, IconStyleConfig, IconShape, AppRepository, android.util.Xml, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: IconPackManagerTest.
 * - Side effects: Uses Robolectric in-memory Context and SharedPreferences ("niagara_core").
 */
package com.gomzen.launcher.data

import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.util.Xml
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.model.IconShape
import com.gomzen.launcher.model.IconStyleConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IconPackManagerTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs
    private lateinit var manager: IconPackManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
        manager = IconPackManager(context)
    }

    @Test
    fun parseAppFilterXml_parsesStandardComponentInfoEntries() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <item component="ComponentInfo{com.android.chrome/com.google.android.apps.chrome.Main}" drawable="ic_chrome" />
                <item component="ComponentInfo{com.example.notes/.MainActivity}" drawable="ic_notes" />
            </resources>
        """.trimIndent()

        val parsed = parse(xml)
        assertEquals(2, parsed.size)
        assertEquals(
            "ic_chrome",
            parsed["ComponentInfo{com.android.chrome/com.google.android.apps.chrome.Main}"],
        )
        assertEquals(
            "ic_notes",
            parsed["ComponentInfo{com.example.notes/.MainActivity}"],
        )
    }

    @Test
    fun parseAppFilterXml_ignoresMalformedEntriesAndNonItemTags() {
        val xml = """
            <resources>
                <iconback img1="iconback" />
                <scale factor="0.85" />
                <calendar component="ComponentInfo{com.cal/com.cal.Main}" prefix="cal_" />
                <item drawable="missing_component" />
                <item component="ComponentInfo{com.missing.drawable/com.missing.Main}" />
                <item component="ComponentInfo{com.blank.drawable/com.blank.Main}" drawable="   " />
                <item component="not_component_info" drawable="ic_bad1" />
                <item component="ComponentInfo{}" drawable="ic_bad2" />
                <item component="ComponentInfo{com.noslash}" drawable="ic_bad3" />
                <item component="ComponentInfo{com.emptyclass/}" drawable="ic_bad4" />
                <item component="ComponentInfo{/EmptyPkg}" drawable="ic_bad5" />
                <item component="ComponentInfo{com.extra/a/b}" drawable="ic_bad6" />
                <item component="ComponentInfo{com.valid.app/com.valid.app.Launcher}" drawable="ic_valid" />
            </resources>
        """.trimIndent()

        val parsed = parse(xml)
        assertEquals(1, parsed.size)
        assertEquals(
            "ic_valid",
            parsed["ComponentInfo{com.valid.app/com.valid.app.Launcher}"],
        )
    }

    @Test
    fun parseAppFilterXml_handlesDuplicateItemsDeterministically() {
        val xml = """
            <resources>
                <item component="ComponentInfo{com.example.app/com.example.app.Main}" drawable="ic_old" />
                <item component="ComponentInfo{com.example.app/com.example.app.Main}" drawable="ic_new" />
            </resources>
        """.trimIndent()

        val parsed = parse(xml)
        assertEquals(1, parsed.size)
        assertEquals(
            "ic_new",
            parsed["ComponentInfo{com.example.app/com.example.app.Main}"],
        )
    }

    @Test
    fun parseAppFilterXml_handlesEmptyAndTruncatedXmlSafely() {
        assertTrue(parse("<resources />").isEmpty())

        val truncated = """
            <resources>
                <item component="ComponentInfo{com.first/com.first.Main}" drawable="ic_first" />
                <item component="ComponentInfo{com.broken/com.broken.Main
        """.trimIndent()

        val parsed = parse(truncated)
        assertEquals("ic_first", parsed["ComponentInfo{com.first/com.first.Main}"])
    }

    @Test
    fun discoverAndLookup_handleMissingPackAndSelfExclusionSafely() {
        val discovered = manager.discoverIconPacks()
        assertFalse(discovered.any { it.packageName == context.packageName })

        assertNull(manager.labelFor(null))
        assertNull(manager.labelFor("   "))
        assertNull(manager.labelFor("com.nonexistent.iconpack.xyz"))

        val component = ComponentName("com.example.app", "com.example.app.MainActivity")
        assertNull(manager.loadIcon("com.nonexistent.iconpack.xyz", component))
        assertNull(manager.loadIcon("   ", component))

        manager.clearCache()
    }

    @Test
    fun iconLoader_invalidateAllAndPaletteUpdatesAreSafe() {
        val defaultLoader = IconLoader(context)
        defaultLoader.invalidateAll()

        val styledLoader = IconLoader(context, prefs, manager)
        prefs.setIconStyle(
            IconStyleConfig(
                iconPackPackage = "com.nonexistent.pack",
                shape = IconShape.SQUIRCLE,
                themedIcons = false,
            ),
        )
        styledLoader.setThemedPalette(0xFF1D4198.toInt(), 0xFFB2C5FF.toInt())

        prefs.setIconStyle(
            IconStyleConfig(
                iconPackPackage = null,
                shape = IconShape.CIRCLE,
                themedIcons = true,
            ),
        )
        styledLoader.setThemedPalette(0xFFDAE1FF.toInt(), 0xFF3859B4.toInt())

        val missingApp = AppRepository.InstalledApp(
            key = "a:com.missing.app/com.missing.app.Main",
            component = ComponentName("com.missing.app", "com.missing.app.Main"),
            label = "Missing",
            user = Process.myUserHandle(),
        )
        assertNull(styledLoader.iconFor(missingApp))

        styledLoader.invalidate(missingApp.key)
        styledLoader.invalidatePackage("com.missing.app")
        styledLoader.invalidateAll()
    }

    private fun parse(xml: String): Map<String, String> {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        return IconPackManager.parseAppFilterXml(parser)
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
    }
}
