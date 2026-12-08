/*
 * Header Doc:
 * - Purpose: Pure surface mode, row list, and alphabet wave entry builders for Home and All Apps.
 * - Used by: HomeActivity, HomeAdapter, AlphabetWaveView.
 * - Dependencies: AppRepository.InstalledApp, sectionOf().
 * - Public entries: SurfaceMode, ListRow (ClockHeader, SectionHeader, AppRow, EmptyFavoritesHint), WaveKind, WaveEntry, buildHomeRows, buildAllAppsRows.
 * - Side effects: None (pure functions).
 */
package id.sanja.launcher.model

import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.sectionOf

enum class SurfaceMode {
    HOME,
    ALL_APPS,
    SEARCH,
}

sealed interface ListRow {
    val key: String

    data object ClockHeader : ListRow {
        override val key: String get() = "clock"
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
 * Calm Niagara Home: Clock header + user's Favorites only (no A–Z section headers).
 */
fun buildHomeRows(favorites: List<AppRepository.InstalledApp>): List<ListRow> {
    val rows = ArrayList<ListRow>(favorites.size + 2)
    rows.add(ListRow.ClockHeader)
    if (favorites.isEmpty()) {
        rows.add(ListRow.EmptyFavoritesHint)
    } else {
        for (app in favorites) {
            rows.add(ListRow.AppRow(app, isFavorite = true))
        }
    }
    return rows
}

/**
 * Full alphabetical app directory with hidden apps excluded, plus matching AlphabetWave entries:
 *   [HOME (★), section letters A..Z/#, SEARCH (🔍)]
 */
fun buildAllAppsRows(
    apps: List<AppRepository.InstalledApp>,
    hiddenKeys: Set<String>,
    favoriteKeys: Set<String>,
): Pair<List<ListRow>, List<WaveEntry>> {
    val visible = apps
        .filter { it.key !in hiddenKeys }
        .sortedWith(compareBy({ sectionOf(it.label) }, { it.label.lowercase() }))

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
