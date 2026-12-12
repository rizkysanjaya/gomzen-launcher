/*
 * Header Doc:
 * - Purpose: Application entry point registering Koin DI singletons for launcher data, icon packs, icons, weather, calendar agenda, media, notification badges, widget host management, in-app updates, and preferences with idempotent startup guard for tests.
 * - Used by: AndroidManifest (.LauncherApp), HomeActivity (KoinComponent), MediaNotificationListener (GlobalContext), LauncherAppDiTest, AppKeyMigrationTest.
 * - Dependencies: org.koin.android, org.koin.core.context.GlobalContext, AppRepository, IconPackManager, IconLoader, LauncherPrefs, WeatherRepository, CalendarRepository, MediaRepository, NotificationBadgeStore, WidgetHostManager, UpdateRepository.
 * - Public entries: appModule, LauncherApp.
 * - Side effects: Starts global Koin container on application startup if not already initialized.
 */
package id.sanja.launcher

import android.app.Application
import id.sanja.launcher.calendar.CalendarRepository
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.IconPackManager
import id.sanja.launcher.data.LauncherPrefs
import id.sanja.launcher.data.NotificationBadgeStore
import id.sanja.launcher.media.MediaRepository
import id.sanja.launcher.update.UpdateRepository
import id.sanja.launcher.weather.WeatherRepository
import id.sanja.launcher.widget.WidgetHostManager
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
