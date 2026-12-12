/*
 * Header Doc:
 * - Purpose: Application entry point registering Koin DI singletons for launcher data, icon packs, icons, weather, calendar agenda, media, notification badges, widget host management, in-app updates, and preferences with idempotent startup guard for tests.
 * - Used by: AndroidManifest (.LauncherApp), HomeActivity (KoinComponent), MediaNotificationListener (GlobalContext), LauncherAppDiTest, AppKeyMigrationTest.
 * - Dependencies: org.koin.android, org.koin.core.context.GlobalContext, AppRepository, IconPackManager, IconLoader, LauncherPrefs, WeatherRepository, CalendarRepository, MediaRepository, NotificationBadgeStore, WidgetHostManager, UpdateRepository.
 * - Public entries: appModule, LauncherApp.
 * - Side effects: Starts global Koin container on application startup if not already initialized.
 */
package com.gomzen.launcher

import android.app.Application
import com.gomzen.launcher.calendar.CalendarRepository
import com.gomzen.launcher.data.AppRepository
import com.gomzen.launcher.data.IconLoader
import com.gomzen.launcher.data.IconPackManager
import com.gomzen.launcher.data.LauncherPrefs
import com.gomzen.launcher.data.NotificationBadgeStore
import com.gomzen.launcher.media.MediaRepository
import com.gomzen.launcher.update.UpdateRepository
import com.gomzen.launcher.weather.WeatherRepository
import com.gomzen.launcher.widget.WidgetHostManager
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.dsl.module

/**
 * DI module. Everything the home surface needs is a singleton so the package
 * cache, the icon LruCache, prefs, weather, and media survive Activity recreation.
 */
val appModule = module {
    single { LauncherPrefs(androidContext()) }
    single { IconPackManager(androidContext()) }
    single { IconLoader(androidContext(), get(), get()) }
    single { AppRepository(androidContext(), get()) }
    single { WeatherRepository(androidContext(), get()) }
    single { CalendarRepository(androidContext(), get()) }
    single { MediaRepository(androidContext()) }
    single { NotificationBadgeStore() }
    single { WidgetHostManager(androidContext()) }
    single { UpdateRepository(androidContext()) }
}

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (GlobalContext.getOrNull() == null) {
            startKoin {
                androidContext(this@LauncherApp)
                modules(appModule)
            }
        }
    }
}
