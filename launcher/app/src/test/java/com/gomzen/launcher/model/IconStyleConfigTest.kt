/*
 * Header Doc:
 * - Purpose: Robolectric unit tests verifying IconShape parsing, IconStyleConfig JSON serialization/recovery, and LauncherPrefs icon style persistence and reset behavior.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: IconShape, IconStyleConfig, LauncherPrefs, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: IconStyleConfigTest.
 * - Side effects: Reads and clears Robolectric in-memory SharedPreferences ("niagara_core") per test.
 */
package com.gomzen.launcher.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.data.LauncherPrefs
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
class IconStyleConfigTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
    }

    @Test
    fun defaultConfig_hasExpectedDefaults() {
        val config = IconStyleConfig()
        assertNull(config.iconPackPackage)
        assertEquals(IconShape.SYSTEM, config.shape)
        assertFalse(config.themedIcons)
    }

    @Test
    fun toJsonAndFromJson_roundTripsAllShapesAndFields() {
        for (shape in IconShape.entries) {
            val original = IconStyleConfig(
                iconPackPackage = "com.example.iconpack",
                shape = shape,
                themedIcons = shape != IconShape.SYSTEM,
            )
            val decoded = IconStyleConfig.fromJson(original.toJson().toString())
            assertEquals(original, decoded)
        }
    }

    @Test
    fun toJsonAndFromJson_normalizesBlankIconPackToNull() {
        val blankPack = IconStyleConfig(
            iconPackPackage = "   ",
            shape = IconShape.SQUIRCLE,
            themedIcons = true,
        )
        val json = blankPack.toJson()
        assertFalse(json.has("iconPackPackage"))

        val decoded = IconStyleConfig.fromJson(json.toString())
        assertNull(decoded.iconPackPackage)
        assertEquals(IconShape.SQUIRCLE, decoded.shape)
        assertTrue(decoded.themedIcons)
    }

    @Test
    fun fromName_resolvesCaseInsensitivelyAndFallsBackToSystem() {
        assertEquals(IconShape.CIRCLE, IconShape.fromName("circle"))
        assertEquals(IconShape.SQUIRCLE, IconShape.fromName("SQUIRCLE"))
        assertEquals(IconShape.ROUNDED_SQUARE, IconShape.fromName("Rounded_Square"))
        assertEquals(IconShape.TEARDROP, IconShape.fromName("  teardrop  "))
        assertEquals(IconShape.SYSTEM, IconShape.fromName("SYSTEM"))
        assertEquals(IconShape.SYSTEM, IconShape.fromName("hexagon"))
        assertEquals(IconShape.SYSTEM, IconShape.fromName(""))
        assertEquals(IconShape.SYSTEM, IconShape.fromName(null))
    }

    @Test
    fun fromJson_recoversFromCorruptBlankAndMalformedPayloads() {
        assertEquals(IconStyleConfig(), IconStyleConfig.fromJson(null))
        assertEquals(IconStyleConfig(), IconStyleConfig.fromJson(""))
        assertEquals(IconStyleConfig(), IconStyleConfig.fromJson("   "))
        assertEquals(IconStyleConfig(), IconStyleConfig.fromJson("{not-valid-json"))
        assertEquals(IconStyleConfig(), IconStyleConfig.fromJson("[1, 2, 3]"))

        val partial = IconStyleConfig.fromJson(
            """{"iconPackPackage": null, "shape": "UNKNOWN_SHAPE", "themedIcons": true}""",
        )
        assertNull(partial.iconPackPackage)
        assertEquals(IconShape.SYSTEM, partial.shape)
        assertTrue(partial.themedIcons)
    }

    @Test
    fun launcherPrefs_persistsIconStyleAndClearsCacheOnReset() {
        assertEquals(IconStyleConfig(), prefs.iconStyle())

        val updated = IconStyleConfig(
            iconPackPackage = "com.delta.icons",
            shape = IconShape.TEARDROP,
            themedIcons = true,
        )
        prefs.setIconStyle(updated)

        assertEquals(updated, prefs.iconStyle())
        assertEquals(updated, LauncherPrefs(context).iconStyle())

        prefs.reset(emptyList())

        assertEquals(IconStyleConfig(), prefs.iconStyle())
        assertEquals(IconStyleConfig(), LauncherPrefs(context).iconStyle())
    }

    @Test
    fun launcherPrefs_recoversFromCorruptStoredIconStyleJson() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("icon_style", "<<<corrupt>>>")
            .commit()

        assertEquals(IconStyleConfig(), LauncherPrefs(context).iconStyle())
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
    }
}
