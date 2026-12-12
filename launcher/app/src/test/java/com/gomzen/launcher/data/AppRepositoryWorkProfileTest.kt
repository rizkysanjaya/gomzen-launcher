/*
 * Header Doc:
 * - Purpose: Robolectric unit tests for InstalledApp.isWorkProfile, AppRepository work-profile/quiet-mode/lifecycle safety, and WidgetHostManager.loadAvailableWidgets multi-profile aggregation and deduplication.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: AppRepository, WidgetHostManager, JUnit 4, Robolectric (ShadowUserManager, ShadowAppWidgetManager), AndroidX Test Core.
 * - Public entries: AppRepositoryWorkProfileTest.
 * - Side effects: Mutates Robolectric ShadowUserManager and ShadowAppWidgetManager state per test and starts/stops AppRepository receivers/callbacks.
 */
package com.gomzen.launcher.data

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.widget.WidgetHostManager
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
class AppRepositoryWorkProfileTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun installedApp_isWorkProfileDefaultsFalseAndSupportsExplicitFlag() {
        val personalUser = Process.myUserHandle()
        val workUser = UserHandle.getUserHandleForUid(10 * 100_000)

        val defaultApp = AppRepository.InstalledApp(
            key = "a:com.example.mail/com.example.mail.Main#0",
            component = ComponentName("com.example.mail", "com.example.mail.Main"),
            label = "Mail",
            user = personalUser,
        )
        assertFalse(defaultApp.isWorkProfile)

        val explicitPersonal = AppRepository.InstalledApp(
            key = "a:com.example.notes/com.example.notes.Main#0",
            component = ComponentName("com.example.notes", "com.example.notes.Main"),
            label = "Notes",
            user = personalUser,
            firstInstallTime = 1234L,
            isSystemApp = false,
            isWorkProfile = false,
        )
        assertFalse(explicitPersonal.isWorkProfile)

        val workApp = AppRepository.InstalledApp(
            key = "a:com.example.mail/com.example.mail.Main#10",
            component = ComponentName("com.example.mail", "com.example.mail.Main"),
            label = "Mail",
            user = workUser,
            firstInstallTime = 5678L,
            isSystemApp = false,
            isWorkProfile = true,
        )
        assertTrue(workApp.isWorkProfile)
        assertFalse(workApp.copy(isWorkProfile = false).isWorkProfile)
    }

    @Test
    fun appRepository_workProfileQueriesAndLifecycleAreSafeOnSingleUserDevice() {
        val repo = AppRepository(context)

        assertFalse(repo.hasWorkProfile())
        assertFalse(repo.isWorkProfilePaused())

        // Start/stop lifecycle including managed-profile receiver registration must be idempotent.
        repo.start()
        repo.start()
        repo.stop()
        repo.stop()
    }

    @Test
    fun appRepository_detectsWorkProfileAndQuietModeWhenManagedProfileExists() {
        val userManager = context.getSystemService(UserManager::class.java)
        val shadowUserManager = Shadows.shadowOf(userManager)
        val workUser = UserHandle.getUserHandleForUid(10 * 100_000)
        shadowUserManager.addProfile(0, 10, "Work", ShadowUserManager.FLAG_MANAGED_PROFILE)

        val repo = AppRepository(context)
        assertTrue(repo.hasWorkProfile())
        assertFalse(repo.isWorkProfilePaused())

        userManager.requestQuietModeEnabled(true, workUser)
        assertTrue(repo.isWorkProfilePaused())

        userManager.requestQuietModeEnabled(false, workUser)
        assertFalse(repo.isWorkProfilePaused())
    }

    @Test
    fun widgetHostManager_loadAvailableWidgets_isSafeOnSingleProfileAndAggregatesMultiProfile() {
        val widgetHostManager = WidgetHostManager(context)

        // Safe empty result on default single-profile Robolectric environment.
        assertTrue(widgetHostManager.loadAvailableWidgets().isEmpty())
        assertTrue(widgetHostManager.loadGroupedWidgets().isEmpty())

        val userManager = context.getSystemService(UserManager::class.java)
        val shadowUserManager = Shadows.shadowOf(userManager)
        val personalUser = Process.myUserHandle()
        val workUser = UserHandle.getUserHandleForUid(10 * 100_000)
        shadowUserManager.addProfile(0, 10, "Work", ShadowUserManager.FLAG_MANAGED_PROFILE)

        val sharedComponent = ComponentName("com.example.shared", "com.example.shared.WidgetProvider")
        val workOnlyComponent = ComponentName("com.example.work", "com.example.work.WorkWidgetProvider")

        val shadowAppWidgetManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        shadowAppWidgetManager.addInstalledProvidersForProfile(
            personalUser,
            AppWidgetProviderInfo().apply { provider = sharedComponent },
        )
        // Duplicate in same profile should be deduplicated cleanly.
        shadowAppWidgetManager.addInstalledProvidersForProfile(
            personalUser,
            AppWidgetProviderInfo().apply { provider = sharedComponent },
        )
        // Same component in work profile must remain distinct from personal profile.
        shadowAppWidgetManager.addInstalledProvidersForProfile(
            workUser,
            AppWidgetProviderInfo().apply { provider = sharedComponent },
        )
        shadowAppWidgetManager.addInstalledProvidersForProfile(
            workUser,
            AppWidgetProviderInfo().apply { provider = workOnlyComponent },
        )

        val available = widgetHostManager.loadAvailableWidgets()
        assertEquals(3, available.size)
        assertEquals(2, available.count { it.provider == sharedComponent })
        assertEquals(1, available.count { it.provider == workOnlyComponent })
    }
}
