/*
 * Header Doc:
 * - Purpose: Robolectric unit tests for NiagaraState buildHomeRows and buildAllAppsRows builders and AlphabetWave index alignment.
 * - Used by: Gradle testDebugUnitTest CI suite.
 * - Dependencies: junit:junit, org.robolectric:robolectric, android.app.Application, android.content.ComponentName, android.os.Process, AppRepository.InstalledApp, CustomWidgetItem, ListRow, WaveKind, WaveEntry, buildHomeRows, buildAllAppsRows.
 * - Public entries: NiagaraStateTest.
 * - Side effects: None (runs under Robolectric SDK 34 with plain Application).
 */
package com.gomzen.launcher.model

import android.app.Application
import android.content.ComponentName
import android.os.Process
import com.gomzen.launcher.data.AppRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NiagaraStateTest {

    private fun app(
        pkg: String,
        label: String,
        cls: String = "$pkg.MainActivity",
    ): AppRepository.InstalledApp = AppRepository.InstalledApp(
        key = "a:$pkg/$cls#0",
        component = ComponentName(pkg, cls),
        label = label,
        user = Process.myUserHandle(),
    )

    private fun widget(id: Int, label: String): CustomWidgetItem = CustomWidgetItem(
        appWidgetId = id,
        providerPackage = "com.widget.p$id",
        providerClass = "com.widget.p$id.Provider",
        label = label,
        heightDp = 160,
    )

    @Test
    fun buildHomeRowsEmptyFavoritesAndNoWidgetsShowsEmptyHint() {
        val rows = buildHomeRows(
            favorites = emptyList(),
            showMediaPlayer = false,
            customWidgets = emptyList(),
        )

        assertEquals(
            listOf(
                ListRow.TopPadding,
                ListRow.ClockHeader,
                ListRow.EmptyFavoritesHint,
            ),
            rows,
        )
    }

    @Test
    fun buildHomeRowsTogglesMediaPlayerAndPreservesWidgetAndFavoriteOrder() {
        val w1 = widget(11, "Weather")
        val w2 = widget(22, "Calendar")
        val fav1 = app("com.phone", "Phone")
        val fav2 = app("com.browser", "Browser")

        val withMedia = buildHomeRows(
            favorites = listOf(fav1, fav2),
            showMediaPlayer = true,
            customWidgets = listOf(w1, w2),
        )

        assertEquals(
            listOf(
                ListRow.TopPadding,
                ListRow.ClockHeader,
                ListRow.MediaPlayer,
                ListRow.CustomWidget(w1),
                ListRow.CustomWidget(w2),
                ListRow.AppRow(fav1, isFavorite = true),
                ListRow.AppRow(fav2, isFavorite = true),
            ),
            withMedia,
        )
        assertEquals("widget:11", withMedia[3].key)
        assertEquals("widget:22", withMedia[4].key)

        val withoutMedia = buildHomeRows(
            favorites = listOf(fav1),
            showMediaPlayer = false,
            customWidgets = listOf(w1),
        )
        assertFalse(withoutMedia.contains(ListRow.MediaPlayer))
        assertEquals(
            listOf(
                ListRow.TopPadding,
                ListRow.ClockHeader,
                ListRow.CustomWidget(w1),
                ListRow.AppRow(fav1, isFavorite = true),
            ),
            withoutMedia,
        )
    }

    @Test
    fun buildHomeRowsOmitsEmptyFavoritesHintWhenCustomWidgetsPresent() {
        val w1 = widget(5, "Notes")
        val rows = buildHomeRows(
            favorites = emptyList(),
            showMediaPlayer = true,
            customWidgets = listOf(w1),
        )

        assertEquals(
            listOf(
                ListRow.TopPadding,
                ListRow.ClockHeader,
                ListRow.MediaPlayer,
                ListRow.CustomWidget(w1),
            ),
            rows,
        )
        assertFalse(rows.contains(ListRow.EmptyFavoritesHint))
    }

    @Test
    fun buildAllAppsRowsFiltersHiddenGroupsAccentsAndSortsHashAfterZ() {
        val alpha = app("com.alpha", "Alpha")
        val hiddenBeta = app("com.beta", "Beta")
        val echecs = app("com.echecs", "Échecs")
        val echo = app("com.echo", "Echo")
        val ecole = app("com.ecole", "École")
        val zebra = app("com.zebra", "Zebra")
        val numeric = app("com.num", "2048")
        val symbolOnly = app("com.sym", "#!?")

        val (rows, wave) = buildAllAppsRows(
            apps = listOf(numeric, zebra, ecole, hiddenBeta, echo, alpha, symbolOnly, echecs),
            hiddenKeys = setOf(hiddenBeta.key),
            favoriteKeys = setOf(alpha.key, echecs.key),
        )

        val sectionHeaders = rows.filterIsInstance<ListRow.SectionHeader>().map { it.letter }
        assertEquals(listOf('A', 'E', 'Z', '#'), sectionHeaders)

        // Hidden app and its section ('B') are completely omitted
        val appRows = rows.filterIsInstance<ListRow.AppRow>()
        assertFalse(appRows.any { it.app.key == hiddenBeta.key })
        assertFalse(sectionHeaders.contains('B'))

        // Exact row sequence: A -> E (Échecs, Echo, École) -> Z -> # (#!?, 2048)
        assertEquals(
            listOf(
                ListRow.SectionHeader('A'),
                ListRow.AppRow(alpha, isFavorite = true),
                ListRow.SectionHeader('E'),
                ListRow.AppRow(echecs, isFavorite = true),
                ListRow.AppRow(echo, isFavorite = false),
                ListRow.AppRow(ecole, isFavorite = false),
                ListRow.SectionHeader('Z'),
                ListRow.AppRow(zebra, isFavorite = false),
                ListRow.SectionHeader('#'),
                ListRow.AppRow(symbolOnly, isFavorite = false),
                ListRow.AppRow(numeric, isFavorite = false),
            ),
            rows,
        )

        // Verify WaveEntry structure: HOME -> exact LETTER positions -> SEARCH
        assertEquals(WaveEntry('\u2605', WaveKind.HOME, 0), wave.first())
        assertEquals(WaveEntry('\u2315', WaveKind.SEARCH, -1), wave.last())

        val letterEntries = wave.subList(1, wave.size - 1)
        assertEquals(listOf('A', 'E', 'Z', '#'), letterEntries.map { it.symbol })
        assertTrue(letterEntries.all { it.kind == WaveKind.LETTER })
        for (entry in letterEntries) {
            assertEquals(ListRow.SectionHeader(entry.symbol), rows[entry.targetPosition])
        }
        assertEquals(listOf(0, 2, 6, 8), letterEntries.map { it.targetPosition })
    }

    @Test
    fun buildAllAppsRowsWhenAllAppsHiddenReturnsEmptyRowsAndHomeSearchWave() {
        val onlyApp = app("com.only", "Only")
        val (rows, wave) = buildAllAppsRows(
            apps = listOf(onlyApp),
            hiddenKeys = setOf(onlyApp.key),
            favoriteKeys = emptySet(),
        )

        assertTrue(rows.isEmpty())
        assertEquals(
            listOf(
                WaveEntry('\u2605', WaveKind.HOME, 0),
                WaveEntry('\u2315', WaveKind.SEARCH, -1),
            ),
            wave,
        )
    }
}
