/*
 * Header Doc:
 * - Purpose: Application entry point registering Koin DI singletons for launcher data & preferences.
 * - Used by: AndroidManifest (.LauncherApp), HomeActivity (KoinComponent injection).
 * - Dependencies: org.koin.android, AppRepository, IconLoader, LayoutStore, LauncherPrefs.
 * - Public entries: appModule, LauncherApp.
 * - Side effects: Starts global Koin container on application startup.
 */
package id.sanja.launcher

import android.app.Application
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.LauncherPrefs
import id.sanja.launcher.data.LayoutStore
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.dsl.module

/**
 * DI module. Everything the home surface needs is a singleton so the package
 * cache, the icon LruCache, prefs, and the saved layout survive Activity recreation.
 */
val appModule = module {
    single { AppRepository(androidContext()) }
    single { IconLoader(androidContext()) }
    single { LayoutStore(androidContext()) }
    single { LauncherPrefs(androidContext()) }
}

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@LauncherApp)
            modules(appModule)
        }
    }
}
