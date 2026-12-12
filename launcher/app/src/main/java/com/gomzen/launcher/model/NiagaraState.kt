/*
 * Header Doc:
 * - Purpose: Pure surface mode, profile filter, row list, and alphabet wave entry builders for Home and All Apps (sorting '#' after 'Z', with optional self-package exclusion and personal/work profile filtering).
 * - Used by: HomeActivity, HomeAdapter, AlphabetWaveView, WorkProfileFilterTest.
 * - Dependencies: AppRepository.InstalledApp, CustomWidgetItem, sectionOf(), sectionSortKey(), foldForSearch().
 * - Public entries: SurfaceMode, ProfileFilter, ListRow (TopPadding, ClockHeader, MediaPlayer, CustomWidget, SectionHeader, AppRow, EmptyFavoritesHint), WaveKind, WaveEntry, buildHomeRows, buildAllAppsRows.
 * - Side effects: None (pure functions).
 */
package com.gomzen.launcher.model

import com.gomzen.launcher.data.AppRepository
import com.gomzen.launcher.data.foldForSearch
import com.gomzen.launcher.data.sectionOf
import com.gomzen.launcher.data.sectionSortKey
import java.util.Locale

enum class SurfaceMode {
    HOME,
    ALL_APPS,
    SEARCH,
}

enum class ProfileFilter {
    ALL,
    PERSONAL,
    WORK,
}

sealed interface ListRow {
    val key: String

    data object TopPadding : ListRow {
        override val key: String get() = "top_padding"
    }

    data object ClockHeader : ListRow {
        override val key: String get() = "clock"
    }

    data object MediaPlayer : ListRow {
        override val key: String get() = "media_player"
    }

    data class CustomWidget(val item: CustomWidgetItem) : ListRow {
        override val key: String get() = "widget:${item.appWidgetId}"
    }

    data class SectionHeader(val letter: Char) : ListRow {
        override val key: String get() = "section:$letter"
    }

    data class AppRow(
        val app: AppRepository.InstalledApp,
        val isFavorite: Boolean,
    ) : ListRow {
        override val key: String get() = app.key
    }

    data object EmptyFavoritesHint : ListRow {
        override val key: String get() = "empty_favorites"
    }
}

enum class WaveKind {
    HOME,
    LETTER,
    SEARCH,
}

data class WaveEntry(
    val symbol: Char,
    val kind: WaveKind,
    val targetPosition: Int,
)

/**
 * Calm Niagara Home: Resizable TopPadding (res/ww.xml) + Clock header + optional inline Media Player + user's Favorites only.
 */
fun buildHomeRows(
    favorites: List<AppRepository.InstalledApp>,
    showMediaPlayer: Boolean = false,
    customWidgets: List<CustomWidgetItem> = emptyList(),
): List<ListRow> {
    val rows = ArrayList<ListRow>(favorites.size + customWidgets.size + 4)
    rows.add(ListRow.TopPadding)
    rows.add(ListRow.ClockHeader)
    if (showMediaPlayer) {
        rows.add(ListRow.MediaPlayer)
    }
    for (widget in customWidgets) {
        rows.add(ListRow.CustomWidget(widget))
    }
    if (favorites.isEmpty()) {
        if (customWidgets.isEmpty()) {
            rows.add(ListRow.EmptyFavoritesHint)
        }
    } else {
        for (app in favorites) {
            rows.add(ListRow.AppRow(app, isFavorite = true))
        }
    }
    return rows
}

/**
 * Full alphabetical app directory with hidden apps and optional excluded package omitted, plus matching AlphabetWave entries:
 *   [HOME (★), section letters A..Z/#, SEARCH (🔍)]
 */
fun buildAllAppsRows(
    apps: List<AppRepository.InstalledApp>,
    hiddenKeys: Set<String>,
    favoriteKeys: Set<String>,
    excludePackage: String? = null,
    profileFilter: ProfileFilter = ProfileFilter.ALL,
): Pair<List<ListRow>, List<WaveEntry>> {
    val visible = apps
        .filter { app ->
            app.key !in hiddenKeys &&
                (excludePackage == null || app.component.packageName != excludePackage) &&
                when (profileFilter) {
                    ProfileFilter.ALL -> true
                    ProfileFilter.PERSONAL -> !app.isWorkProfile
                    ProfileFilter.WORK -> app.isWorkProfile
                }
        }
        .sortedWith(
            compareBy(
                { sectionSortKey(sectionOf(it.label)) },
                { foldForSearch(it.label) },
                { it.label.lowercase(Locale.ROOT) },
            )
        )

    val rows = ArrayList<ListRow>(visible.size + 28)
    val wave = ArrayList<WaveEntry>(30)
    wave.add(WaveEntry('\u2605', WaveKind.HOME, 0))

    var lastLetter: Char? = null
    for (app in visible) {
        val letter = sectionOf(app.label)
        if (letter != lastLetter) {
            val sectionPos = rows.size
            rows.add(ListRow.SectionHeader(letter))
            wave.add(WaveEntry(letter, WaveKind.LETTER, sectionPos))
            lastLetter = letter
        }
        rows.add(ListRow.AppRow(app, isFavorite = app.key in favoriteKeys))
    }

    wave.add(WaveEntry('\u2315', WaveKind.SEARCH, -1))
    return rows to wave
}
