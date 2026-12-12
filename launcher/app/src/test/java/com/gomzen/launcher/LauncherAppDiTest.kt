/*
 * Header Doc:
 * - Purpose: Robolectric DI graph integration tests verifying LauncherApp Koin module resolution, singleton identity, and GlobalContext guard idempotency across repeated test runs.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: LauncherApp, appModule, LauncherPrefs, AppRepository, IconLoader, WeatherRepository, MediaRepository, Koin GlobalContext, JUnit 4, Robolectric, AndroidX Test Core.
 * - Public entries: LauncherAppDiTest.
 * - Side effects: Starts and stops Koin GlobalContext during test execution and cleanup.
 */
package com.gomzen.launcher

import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.data.AppRepository
import com.gomzen.launcher.data.IconLoader
import com.gomzen.launcher.data.LauncherPrefs
import com.gomzen.launcher.media.MediaRepository
import com.gomzen.launcher.weather.WeatherRepository
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherAppDiTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun koinGraph_resolvesAllCoreSingletonsCleanly() {
        val koin = GlobalContext.getOrNull()
        assertNotNull("Expected LauncherApp.onCreate() to start Koin", koin)

        val prefs = koin!!.get<LauncherPrefs>()
        val iconLoader = koin.get<IconLoader>()
        val appRepository = koin.get<AppRepository>()
        val weatherRepository = koin.get<WeatherRepository>()
        val mediaRepository = koin.get<MediaRepository>()

        assertNotNull(prefs)
        assertNotNull(iconLoader)
        assertNotNull(appRepository)
        assertNotNull(weatherRepository)
        assertNotNull(mediaRepository)

        // Verify singletons return identical instances across repeated resolutions.
        assertSame(prefs, koin.get<LauncherPrefs>())
        assertSame(iconLoader, koin.get<IconLoader>())
        assertSame(appRepository, koin.get<AppRepository>())
        assertSame(weatherRepository, koin.get<WeatherRepository>())
        assertSame(mediaRepository, koin.get<MediaRepository>())
    }

    @Test
    fun globalContextGuard_allowsRepeatedLauncherAppOnCreateWithoutCrashing() {
        val app = ApplicationProvider.getApplicationContext<LauncherApp>()
        assertNotNull(GlobalContext.getOrNull())

        // Second onCreate() call must be safely guarded and not throw KoinApplicationAlreadyStartedException.
        app.onCreate()

        val koin = GlobalContext.getOrNull()
        assertNotNull(koin)
        assertNotNull(koin!!.get<LauncherPrefs>())
        assertNotNull(koin.get<AppRepository>())
        assertNotNull(koin.get<IconLoader>())
        assertNotNull(koin.get<WeatherRepository>())
        assertNotNull(koin.get<MediaRepository>())
    }

    @Test
    fun restartingKoinViaLauncherAppOnCreate_resolvesFreshGraphCleanly() {
        stopKoin()
        assertNull(GlobalContext.getOrNull())

        val app = ApplicationProvider.getApplicationContext<LauncherApp>()
        app.onCreate()

        val koin = GlobalContext.getOrNull()
        assertNotNull(koin)
        assertNotNull(koin!!.get<LauncherPrefs>())
        assertNotNull(koin.get<AppRepository>())
        assertNotNull(koin.get<IconLoader>())
        assertNotNull(koin.get<WeatherRepository>())
        assertNotNull(koin.get<MediaRepository>())
    }
}
