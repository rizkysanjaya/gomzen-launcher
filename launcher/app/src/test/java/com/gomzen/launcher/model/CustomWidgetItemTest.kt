/*
 * Header Doc:
 * - Purpose: Unit tests for CustomWidgetItem JSON codec, height clamping, invalid entry filtering, deduplication, and corrupt JSON recovery.
 * - Used by: Gradle testDebugUnitTest CI suite.
 * - Dependencies: junit:junit, org.json:json, CustomWidgetItem.
 * - Public entries: CustomWidgetItemTest.
 * - Side effects: None (pure in-memory unit tests).
 */
package com.gomzen.launcher.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomWidgetItemTest {

    @Test
    fun encodeDecodeRoundTripPreservesItemsAndOrder() {
        val items = listOf(
            CustomWidgetItem(
                appWidgetId = 101,
                providerPackage = "com.example.weather",
                providerClass = "com.example.weather.WeatherWidgetProvider",
                label = "Weather",
                heightDp = 180,
            ),
            CustomWidgetItem(
                appWidgetId = 202,
                providerPackage = "com.example.calendar",
                providerClass = "com.example.calendar.AgendaWidget",
                label = "Agenda",
                heightDp = 260,
            ),
        )

        val encoded = CustomWidgetItem.encodeList(items)
        val decoded = CustomWidgetItem.decodeList(encoded)

        assertEquals(items, decoded)
    }

    @Test
    fun clampHeightDpEnforcesMinAndMaxBoundaries() {
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, CustomWidgetItem.clampHeightDp(Int.MIN_VALUE))
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, CustomWidgetItem.clampHeightDp(-10))
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, CustomWidgetItem.clampHeightDp(0))
        assertEquals(
            CustomWidgetItem.MIN_HEIGHT_DP,
            CustomWidgetItem.clampHeightDp(CustomWidgetItem.MIN_HEIGHT_DP - 1),
        )
        assertEquals(
            CustomWidgetItem.MIN_HEIGHT_DP,
            CustomWidgetItem.clampHeightDp(CustomWidgetItem.MIN_HEIGHT_DP),
        )
        assertEquals(
            CustomWidgetItem.DEFAULT_HEIGHT_DP,
            CustomWidgetItem.clampHeightDp(CustomWidgetItem.DEFAULT_HEIGHT_DP),
        )
        assertEquals(
            CustomWidgetItem.MAX_HEIGHT_DP,
            CustomWidgetItem.clampHeightDp(CustomWidgetItem.MAX_HEIGHT_DP),
        )
        assertEquals(
            CustomWidgetItem.MAX_HEIGHT_DP,
            CustomWidgetItem.clampHeightDp(CustomWidgetItem.MAX_HEIGHT_DP + 1),
        )
        assertEquals(CustomWidgetItem.MAX_HEIGHT_DP, CustomWidgetItem.clampHeightDp(Int.MAX_VALUE))

        val tooShort = CustomWidgetItem(1, "pkg.a", "cls.A", "A", heightDp = 12)
        val tooTall = CustomWidgetItem(2, "pkg.b", "cls.B", "B", heightDp = 999)
        val decoded = CustomWidgetItem.decodeList(CustomWidgetItem.encodeList(listOf(tooShort, tooTall)))
        assertEquals(CustomWidgetItem.MIN_HEIGHT_DP, decoded[0].heightDp)
        assertEquals(CustomWidgetItem.MAX_HEIGHT_DP, decoded[1].heightDp)
    }

    @Test
    fun fromJsonAndDecodeListFilterInvalidAndBlankEntries() {
        assertNull(CustomWidgetItem.fromJson(null))
        assertNull(
            CustomWidgetItem.fromJson(
                JSONObject()
                    .put("appWidgetId", -1)
                    .put("providerPackage", "com.example.a")
                    .put("providerClass", "com.example.a.W"),
            ),
        )

        val raw = """
            [
              {"appWidgetId": -5, "providerPackage": "com.neg", "providerClass": "com.neg.W", "label": "Neg"},
              {"appWidgetId": 1, "providerPackage": "", "providerClass": "com.blank.W", "label": "BlankPkg"},
              {"appWidgetId": 2, "providerPackage": "   ", "providerClass": "com.blank.W", "label": "SpacePkg"},
              {"appWidgetId": 3, "providerPackage": "com.ok", "providerClass": "   ", "label": "SpaceCls"},
              {"providerPackage": "com.noid", "providerClass": "com.noid.W"},
              "not-an-object",
              123,
              {"appWidgetId": 0, "providerPackage": "com.zero", "providerClass": "com.zero.W"},
              {"appWidgetId": 7, "providerPackage": "com.valid", "providerClass": "com.valid.W", "label": "Valid", "heightDp": 200}
            ]
        """.trimIndent()

        val decoded = CustomWidgetItem.decodeList(raw)

        assertEquals(2, decoded.size)
        assertEquals(
            CustomWidgetItem(
                appWidgetId = 0,
                providerPackage = "com.zero",
                providerClass = "com.zero.W",
                label = "com.zero",
                heightDp = CustomWidgetItem.DEFAULT_HEIGHT_DP,
            ),
            decoded[0],
        )
        assertEquals(
            CustomWidgetItem(
                appWidgetId = 7,
                providerPackage = "com.valid",
                providerClass = "com.valid.W",
                label = "Valid",
                heightDp = 200,
            ),
            decoded[1],
        )
    }

    @Test
    fun decodeListDeduplicatesByAppWidgetIdKeepingFirstOccurrence() {
        val raw = """
            [
              {"appWidgetId": 10, "providerPackage": "com.first", "providerClass": "com.first.W", "label": "First", "heightDp": 150},
              {"appWidgetId": 10, "providerPackage": "com.dup", "providerClass": "com.dup.W", "label": "Duplicate", "heightDp": 300},
              {"appWidgetId": 20, "providerPackage": "com.second", "providerClass": "com.second.W", "label": "Second", "heightDp": 220},
              {"appWidgetId": 10, "providerPackage": "com.third", "providerClass": "com.third.W", "label": "Third", "heightDp": 100}
            ]
        """.trimIndent()

        val decoded = CustomWidgetItem.decodeList(raw)

        assertEquals(2, decoded.size)
        assertEquals(10, decoded[0].appWidgetId)
        assertEquals("First", decoded[0].label)
        assertEquals(150, decoded[0].heightDp)
        assertEquals(20, decoded[1].appWidgetId)
        assertEquals("Second", decoded[1].label)
    }

    @Test
    fun decodeListRecoversFromTruncatedBlankAndCorruptJson() {
        assertTrue(CustomWidgetItem.decodeList(null).isEmpty())
        assertTrue(CustomWidgetItem.decodeList("").isEmpty())
        assertTrue(CustomWidgetItem.decodeList("   ").isEmpty())
        assertTrue(CustomWidgetItem.decodeList("[]").isEmpty())
        assertTrue(
            CustomWidgetItem.decodeList("""[{"appWidgetId":1,"providerPackage":"com.a",""").isEmpty(),
        )
        assertTrue(
            CustomWidgetItem.decodeList("""{"appWidgetId":1,"providerPackage":"com.a","providerClass":"W"}""").isEmpty(),
        )
        assertTrue(CustomWidgetItem.decodeList("not-json-at-all!!!").isEmpty())
    }
}
