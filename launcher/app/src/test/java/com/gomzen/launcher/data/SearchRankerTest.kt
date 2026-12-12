/*
 * Header Doc:
 * - Purpose: Robolectric unit tests for sectionOf, sectionSortKey, foldForSearch, resolveFavoriteLabel, searchApps, recentApps, and defaultFavoriteKeys.
 * - Used by: Gradle testDebugUnitTest CI suite.
 * - Dependencies: junit:junit, org.robolectric:robolectric, android.app.Application, android.content.ComponentName, android.os.Process, AppRepository.InstalledApp, java.util.Locale.
 * - Public entries: SearchRankerTest.
 * - Side effects: Temporarily overrides Locale.getDefault() in Turkish-locale tests and restores it in finally blocks.
 */
package com.gomzen.launcher.data

import android.app.Application
import android.content.ComponentName
import android.os.Process
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SearchRankerTest {

    private fun app(
        pkg: String,
        label: String,
        installTime: Long = 0L,
        cls: String = "$pkg.MainActivity",
    ): AppRepository.InstalledApp = AppRepository.InstalledApp(
        key = "a:$pkg/$cls#0",
        component = ComponentName(pkg, cls),
        label = label,
        user = Process.myUserHandle(),
        firstInstallTime = installTime,
    )

    @Test
    fun sectionOfHandlesAsciiAccentsDigitsSymbolsAndEmpty() {
        assertEquals('A', sectionOf("apple"))
        assertEquals('Z', sectionOf("Zebra"))
        assertEquals('E', sectionOf("Échecs"))
        assertEquals('U', sectionOf("über"))
        assertEquals('N', sectionOf("ñandú"))
        assertEquals('P', sectionOf("1Password"))
        assertEquals('#', sectionOf("2048"))
        assertEquals('#', sectionOf("12345"))
        assertEquals('#', sectionOf("#?!@"))
        assertEquals('#', sectionOf(""))
        assertEquals('#', sectionOf("   "))
    }

    @Test
    fun sectionSortKeyOrdersLettersAThroughZBeforeHash() {
        val letters = ('A'..'Z').toList()
        for (i in 0 until letters.lastIndex) {
            assertTrue(sectionSortKey(letters[i]) < sectionSortKey(letters[i + 1]))
        }
        assertTrue(sectionSortKey('Z') < sectionSortKey('#'))
        assertEquals(Int.MAX_VALUE, sectionSortKey('#'))
    }

    @Test
    fun foldForSearchStripsAccentsAndIsSafeUnderTurkishLocale() {
        assertEquals("echecs", foldForSearch("Échecs"))
        assertEquals("cafe creme", foldForSearch("Café Crème"))
        assertEquals("uber", foldForSearch("Über"))
        assertEquals("naive", foldForSearch("naïve"))

        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("instagram", foldForSearch("INSTAGRAM"))
            assertEquals("istanbul", foldForSearch("İSTANBUL"))
            assertEquals("info", foldForSearch("INFO"))
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun resolveFavoriteLabelPrefersTrimmedCustomLabelAndFallsBack() {
        val mail = app("com.mail", "Mail")
        assertEquals("Inbox", resolveFavoriteLabel(mail, mapOf(mail.key to "  Inbox  ")))
        assertEquals("Mail", resolveFavoriteLabel(mail, mapOf(mail.key to "   ")))
        assertEquals("Mail", resolveFavoriteLabel(mail, emptyMap()))
    }

    @Test
    fun searchAppsRanksPrefixWordBoundarySubstringAndPackageMatchesInOrder() {
        val prefix = app("com.android.a", "Camera")
        val wordSpace = app("com.android.b", "Open Camera")
        val wordHyphen = app("com.android.b2", "Pro-Cam")
        val substring = app("com.android.c", "Scammer")
        val pkgOnly = app("com.vendor.camtool", "Photos")
        val nonMatch = app("com.android.settings", "Settings")

        val results = searchApps(
            apps = listOf(nonMatch, pkgOnly, substring, wordHyphen, wordSpace, prefix),
            rawQuery = "  cam  ",
        )

        assertEquals(
            listOf(prefix, wordSpace, wordHyphen, substring, pkgOnly),
            results,
        )
        assertTrue(searchApps(listOf(prefix), "   ").isEmpty())
    }

    @Test
    fun searchAppsMatchesCustomLabelsAndAccentedQueriesAndTurkishLocale() {
        val mms = app("com.android.mms", "Messaging")
        val mail = app("com.android.mail", "Quick Mail")
        val chess = app("com.games.chess", "Échecs")
        val cafe = app("com.food.cafe", "Cafe Finder")
        val insta = app("com.INSTAGRAM.app", "INSTAGRAM")

        val customLabels = mapOf(
            mms.key to "Chat Box",
            mail.key to "Mail",
        )

        // Custom label matches new alias while original label still matches
        assertEquals(listOf(mms), searchApps(listOf(mms, chess), "chat", customLabels))
        assertEquals(listOf(mms), searchApps(listOf(mms, chess), "mess", customLabels))

        // Best rank between custom label (rank 0) and original label (rank 1) wins
        val mailOther = app("com.other.mail", "A Mail Client")
        val mailRanked = searchApps(listOf(mailOther, mail), "mail", customLabels)
        assertEquals(listOf(mail, mailOther), mailRanked)

        // Diacritic-insensitive matching both ways
        assertEquals(listOf(chess), searchApps(listOf(chess, cafe), "echec"))
        assertEquals(listOf(cafe), searchApps(listOf(chess, cafe), "café"))

        // Turkish locale safety during search
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(listOf(insta), searchApps(listOf(insta, mms), "insta"))
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun recentAppsExcludesLauncherAndZeroInstallTimeTieBreaksAndCapsMaxCount() {
        val launcherPkg = "com.gomzen.launcher"
        val launcher = app(launcherPkg, "Launcher", installTime = 9999L)
        val zeroInstall = app("com.zero", "Zero", installTime = 0L)
        val newest = app("com.newest", "Newest", installTime = 5000L)
        val tieB = app("com.tie.b", "Bravo", installTime = 3000L)
        val tieA = app("com.tie.a", "Alpha", installTime = 3000L)
        val tieAccent = app("com.tie.e", "Éclair", installTime = 3000L)
        val oldest = app("com.oldest", "Oldest", installTime = 1000L)

        val topThree = recentApps(
            apps = listOf(oldest, tieB, launcher, zeroInstall, tieAccent, newest, tieA),
            excludePackage = launcherPkg,
            maxCount = 3,
        )
        assertEquals(listOf(newest, tieA, tieB), topThree)

        val allValid = recentApps(
            apps = listOf(oldest, tieB, launcher, zeroInstall, tieAccent, newest, tieA),
            excludePackage = launcherPkg,
            maxCount = 10,
        )
        assertEquals(listOf(newest, tieA, tieB, tieAccent, oldest), allValid)
    }

    @Test
    fun defaultFavoriteKeysOrdersPriorityBucketsExcludesLauncherAndFillsUnderFourWithoutDuplicates() {
        val launcherPkg = "com.gomzen.launcher"
        val launcher = app(launcherPkg, "Phone Launcher")
        val settings = app("com.android.settings", "Settings")
        val camera = app("com.android.camera2", "Camera")
        val browser = app("com.android.chrome", "Chrome")
        val messages = app("com.google.android.apps.messaging", "Messages")
        val phone = app("com.google.android.dialer", "Phone")
        val photos = app("com.google.android.apps.photos", "Photos")
        val calendar = app("com.google.android.calendar", "Calendar")
        val extraGame = app("com.game.sudoku", "Sudoku")

        // >= 4 priority matches: follows priority bucket order, excludes launcher, respects maxCount
        val standard = defaultFavoriteKeys(
            apps = listOf(launcher, extraGame, settings, calendar, photos, camera, browser, messages, phone),
            excludePackage = launcherPkg,
            maxCount = 6,
        )
        assertEquals(
            listOf(phone.key, messages.key, browser.key, camera.key, photos.key, calendar.key),
            standard,
        )
        assertEquals(standard.size, standard.toSet().size)

        // < 4 priority matches: fills remaining slots from non-excluded apps with no duplicates
        val spare1 = app("com.spare.one", "Notes")
        val spare2 = app("com.spare.two", "Music")
        val spare3 = app("com.spare.three", "Weather")
        val spare4 = app("com.spare.four", "Files")
        val filled = defaultFavoriteKeys(
            apps = listOf(launcher, spare1, camera, spare2, phone, spare3, spare4),
            excludePackage = launcherPkg,
            maxCount = 5,
        )
        assertEquals(
            listOf(phone.key, camera.key, spare1.key, spare2.key, spare3.key),
            filled,
        )
        assertEquals(filled.size, filled.toSet().size)
    }
}
