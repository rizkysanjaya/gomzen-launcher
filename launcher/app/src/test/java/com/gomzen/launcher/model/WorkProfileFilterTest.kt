/*
 * Header Doc:
 * - Purpose: Robolectric unit tests verifying ProfileFilter (ALL / PERSONAL / WORK) row filtering and exact AlphabetWave targetPosition offsets in buildAllAppsRows, plus AppRepository.setWorkProfilePaused safety on single-user devices and managed-profile quiet mode toggling.
 * - Used by: Gradle unit test suite (testFullDebugUnitTest / testLiteDebugUnitTest).
 * - Dependencies: AppRepository, NiagaraState (ProfileFilter, ListRow, WaveKind, buildAllAppsRows), JUnit 4, Robolectric (ShadowUserManager), AndroidX Test Core.
 * - Public entries: WorkProfileFilterTest.
 * - Side effects: Mutates Robolectric ShadowUserManager state in the managed-profile quiet-mode test.
 */
package com.gomzen.launcher.model

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.data.AppRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUserManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WorkProfileFilterTest {

    private lateinit var context: Context
    private lateinit var personalUser: UserHandle
    private lateinit var workUser: UserHandle

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        personalUser = Process.myUserHandle()
        workUser = UserHandle.getUserHandleForUid(10 * 100_000)
    }

    private fun fakeApp(
        pkg: String,
        label: String,
        isWork: Boolean,
    ): AppRepository.InstalledApp {
        val user = if (isWork) workUser else personalUser
        val suffix = if (isWork) "10" else "0"
        return AppRepository.InstalledApp(
            key = "a:$pkg/$pkg.Main#$suffix",
            component = ComponentName(pkg, "$pkg.Main"),
            label = label,
            user = user,
            isWorkProfile = isWork,
        )
    }

    @Test
    fun buildAllAppsRows_defaultAndAllFilterIncludesBothProfilesWithExactWaveOffsets() {
        val alphaPersonal = fakeApp("com.personal.alpha", "Alpha", isWork = false)
        val apexWork = fakeApp("com.work.apex", "Apex", isWork = true)
        val betaWork = fakeApp("com.work.beta", "Beta", isWork = true)
        val charliePersonal = fakeApp("com.personal.charlie", "Charlie", isWork = false)
        val apps = listOf(charliePersonal, betaWork, apexWork, alphaPersonal)

        val defaultResult = buildAllAppsRows(
            apps = apps,
            hiddenKeys = emptySet(),
            favoriteKeys = setOf(alphaPersonal.key),
        )
        val allResult = buildAllAppsRows(
            apps = apps,
            hiddenKeys = emptySet(),
            favoriteKeys = setOf(alphaPersonal.key),
            profileFilter = ProfileFilter.ALL,
        )

        assertEquals(defaultResult, allResult)

        val (rows, wave) = allResult
        // Expected rows:
        // 0: SectionHeader('A')
        // 1: AppRow(Alpha)
        // 2: AppRow(Apex)
        // 3: SectionHeader('B')
        // 4: AppRow(Beta)
        // 5: SectionHeader('C')
        // 6: AppRow(Charlie)
        assertEquals(7, rows.size)
        assertEquals(ListRow.SectionHeader('A'), rows[0])
        assertEquals(ListRow.AppRow(alphaPersonal, isFavorite = true), rows[1])
        assertEquals(ListRow.AppRow(apexWork, isFavorite = false), rows[2])
        assertEquals(ListRow.SectionHeader('B'), rows[3])
        assertEquals(ListRow.AppRow(betaWork, isFavorite = false), rows[4])
        assertEquals(ListRow.SectionHeader('C'), rows[5])
        assertEquals(ListRow.AppRow(charliePersonal, isFavorite = false), rows[6])

        assertEquals(
            listOf(
                WaveEntry('\u2605', WaveKind.HOME, 0),
                WaveEntry('A', WaveKind.LETTER, 0),
                WaveEntry('B', WaveKind.LETTER, 3),
                WaveEntry('C', WaveKind.LETTER, 5),
                WaveEntry('\u2315', WaveKind.SEARCH, -1),
            ),
            wave,
        )
    }

    @Test
    fun buildAllAppsRows_personalFilterExcludesWorkAppsAndRecomputesWaveOffsets() {
        val alphaPersonal = fakeApp("com.personal.alpha", "Alpha", isWork = false)
        val betaWork = fakeApp("com.work.beta", "Beta", isWork = true)
        val charliePersonal = fakeApp("com.personal.charlie", "Charlie", isWork = false)
        val deltaPersonal = fakeApp("com.personal.delta", "Delta", isWork = false)
        val hiddenPersonal = fakeApp("com.personal.hidden", "Echo", isWork = false)
        val apps = listOf(alphaPersonal, betaWork, charliePersonal, deltaPersonal, hiddenPersonal)

        val (rows, wave) = buildAllAppsRows(
            apps = apps,
            hiddenKeys = setOf(hiddenPersonal.key),
            favoriteKeys = setOf(charliePersonal.key),
            profileFilter = ProfileFilter.PERSONAL,
        )

        val appRows = rows.filterIsInstance<ListRow.AppRow>()
        assertEquals(listOf(alphaPersonal, charliePersonal, deltaPersonal), appRows.map { it.app })
        assertTrue(appRows.none { it.app.isWorkProfile })

        // Expected rows:
        // 0: Section('A'), 1: Alpha, 2: Section('C'), 3: Charlie, 4: Section('D'), 5: Delta
        assertEquals(
            listOf(
                WaveEntry('\u2605', WaveKind.HOME, 0),
                WaveEntry('A', WaveKind.LETTER, 0),
                WaveEntry('C', WaveKind.LETTER, 2),
                WaveEntry('D', WaveKind.LETTER, 4),
                WaveEntry('\u2315', WaveKind.SEARCH, -1),
            ),
            wave,
        )
        wave.filter { it.kind == WaveKind.LETTER }.forEach { entry ->
            assertEquals(ListRow.SectionHeader(entry.symbol), rows[entry.targetPosition])
        }
    }

    @Test
    fun buildAllAppsRows_workFilterIncludesOnlyWorkAppsAndRecomputesWaveOffsets() {
        val alphaPersonal = fakeApp("com.personal.alpha", "Alpha", isWork = false)
        val slackWork = fakeApp("com.work.slack", "Slack", isWork = true)
        val mailWork = fakeApp("com.work.mail", "Mail", isWork = true)
        val meetWork = fakeApp("com.work.meet", "Meet", isWork = true)
        val excludedWork = fakeApp("com.gomzen.launcher", "Gomzen Launcher", isWork = true)
        val apps = listOf(alphaPersonal, slackWork, mailWork, meetWork, excludedWork)

        val (rows, wave) = buildAllAppsRows(
            apps = apps,
            hiddenKeys = emptySet(),
            favoriteKeys = setOf(mailWork.key),
            excludePackage = "com.gomzen.launcher",
            profileFilter = ProfileFilter.WORK,
        )

        val appRows = rows.filterIsInstance<ListRow.AppRow>()
        assertEquals(listOf(mailWork, meetWork, slackWork), appRows.map { it.app })
        assertTrue(appRows.all { it.app.isWorkProfile })

        // Expected rows:
        // 0: Section('M'), 1: Mail, 2: Meet, 3: Section('S'), 4: Slack
        assertEquals(
            listOf(
                WaveEntry('\u2605', WaveKind.HOME, 0),
                WaveEntry('M', WaveKind.LETTER, 0),
                WaveEntry('S', WaveKind.LETTER, 3),
                WaveEntry('\u2315', WaveKind.SEARCH, -1),
            ),
            wave,
        )
        wave.filter { it.kind == WaveKind.LETTER }.forEach { entry ->
            assertEquals(ListRow.SectionHeader(entry.symbol), rows[entry.targetPosition])
        }
    }

    @Test
    fun buildAllAppsRows_workFilterWithNoWorkAppsReturnsEmptyRowsAndMinimalWave() {
        val alphaPersonal = fakeApp("com.personal.alpha", "Alpha", isWork = false)

        val (rows, wave) = buildAllAppsRows(
            apps = listOf(alphaPersonal),
            hiddenKeys = emptySet(),
            favoriteKeys = emptySet(),
            profileFilter = ProfileFilter.WORK,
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

    @Test
    fun appRepository_setWorkProfilePaused_returnsFalseSafelyOnSingleUserDevice() {
        val repo = AppRepository(context)

        assertFalse(repo.hasWorkProfile())
        assertFalse(repo.setWorkProfilePaused(true))
        assertFalse(repo.setWorkProfilePaused(false))
        assertFalse(repo.isWorkProfilePaused())
    }

    @Test
    fun appRepository_setWorkProfilePaused_togglesManagedProfileQuietModeWhenPresent() {
        val userManager = context.getSystemService(UserManager::class.java)
        val shadowUserManager = Shadows.shadowOf(userManager)
        shadowUserManager.addProfile(0, 10, "Work", ShadowUserManager.FLAG_MANAGED_PROFILE)

        val repo = AppRepository(context)
        assertTrue(repo.hasWorkProfile())
        assertFalse(repo.isWorkProfilePaused())

        assertTrue(repo.setWorkProfilePaused(true))
        assertTrue(repo.isWorkProfilePaused())

        assertTrue(repo.setWorkProfilePaused(false))
        assertFalse(repo.isWorkProfilePaused())
    }
}
