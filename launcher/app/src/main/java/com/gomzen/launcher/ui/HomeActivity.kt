/*
 * Header Doc:
 * - Purpose: Main Gomzen Launcher home activity orchestrating Home (with live inline notification badges/previews, calendar agenda, and favorite pop-up folders) inside a multi-page workspace pager alongside customizable Left/Right Spaces, One UI Workspace Overview (pull-out card carousel with drag-reorder), Move Widget & free layout, alphabet-only All Apps via AlphabetWave (excluding self package, with floating Personal/Work profile switcher & pause control bar), BuildConfig flavor-gated Media/Accessibility gestures, Search, AppPopup, FolderPicker, AppPicker, WidgetPicker, StyleFontSheet, IconStyleSheet, OnboardingSheet, tracked Weather/Rename/SpaceGrid/Confirm/Update dialogs, JSON backup/restore, RoleManager default-home setup, and Settings.
 * - Used by: Android launcher HOME intent (.ui.HomeActivity).
 * - Dependencies: BuildConfig, AppRepository, IconLoader, IconPackManager, LauncherPrefs, LauncherBackupCodec, NotificationBadgeStore, CalendarRepository, WeatherRepository, MediaRepository, UpdateRepository, WidgetHostManager, HomeWidgetController, UiDimensions, LauncherAccessibilityService, HomeWorkspacePager, WorkspaceOverviewView, SpacePageView, SpaceGridDialog, ConfirmDialog, UpdateDialog, HomeGestureController, PullConfirmIndicatorView, MoveWidgetOverlayView, WidgetMenuView, WidgetPickerSheetView, AppPickerSheetView, FolderPickerSheetView, WidgetResizeBarView, StyleFontSheetView, IconStyleSheetView, OnboardingSheetView, LauncherFonts, HomeLayoutConfig, ClockStyle, IconShape, IconStyleConfig, CustomWidgetItem, SpacePageModel, NiagaraState (ProfileFilter), HomeAdapter, AlphabetWaveView, SearchOverlayView, AppPopupView, WeatherDialog, SettingsSheetView, WallpaperTheme, android.app.role.RoleManager.
 * - Public entries: HomeActivity (onCreate, onSaveInstanceState, onNewIntent, onResume, onConfigurationChanged, onStart, onStop, onDestroy, onSearchRequested).
 * - Side effects: Registers time tick receiver, disables system bar contrast scrims, gates media listener and accessibility gestures behind BuildConfig.ENABLE_RESTRICTED_SERVICES, starts/stops media (full flavor), weather, calendar agenda, and Koin-injected AppWidgetHost listening, controls managed work profile quiet mode and All-Apps personal/work filtering via floating workProfileBar, delegates widget bind/configure/orphan-reconciliation and process-death state persistence to HomeWidgetController via ActivityResultContracts, picks wallpaper photos from the native gallery and applies them via WallpaperManager crop intent (with ATTACH_DATA and Dispatchers.IO setStream fallbacks), migrates legacy app keys before rebuilding Home/Space views, collects notification badge summaries and calendar events to live-refresh Home, requests runtime READ_CALENDAR/location permissions and API 29+ ROLE_HOME default launcher role, exports/imports JSON backups via SAF on Dispatchers.IO, shows first-run onboarding once on fresh installs, releases widget picker executors on destroy, loads app popup shortcuts and installed icon packs off the main thread on Dispatchers.IO, resolves custom app labels across Home/All Apps/Search/AppPopup, updates themed icon palettes and invalidates icon caches on theme/icon-style/backup/reset changes, persists pop-up folder selections and slider layouts, tracks and dismisses modal Dialogs across HOME/destroy, shows confirmation/accessibility disclosure modals before destructive or Accessibility actions, dispatches lock/search/status-bar gestures, applies IME bottom insets to search-enabled sheets, and live-reacts to Light/Dark uiMode, rotation, and foldable/tablet viewport changes across Home, Spaces, and all open overlays.
 */
package com.gomzen.launcher.ui

import android.Manifest
import android.app.ActivityOptions
import android.app.Dialog
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.gomzen.launcher.BuildConfig
import com.gomzen.launcher.R
import com.gomzen.launcher.calendar.CalendarRepository
import com.gomzen.launcher.data.AppRepository
import com.gomzen.launcher.data.BackupImportResult
import com.gomzen.launcher.data.IconLoader
import com.gomzen.launcher.data.IconPackManager
import com.gomzen.launcher.data.LauncherBackupCodec
import com.gomzen.launcher.data.LauncherPrefs
import com.gomzen.launcher.data.NotificationBadgeStore
import com.gomzen.launcher.data.defaultFavoriteKeys
import com.gomzen.launcher.data.resolveFavoriteLabel
import com.gomzen.launcher.gesture.LauncherAccessibilityService
import com.gomzen.launcher.media.MediaRepository
import com.gomzen.launcher.model.ClockStyle
import com.gomzen.launcher.model.CustomWidgetItem
import com.gomzen.launcher.model.HomeAlign
import com.gomzen.launcher.model.HomeLayoutConfig
import com.gomzen.launcher.model.IconShape
import com.gomzen.launcher.model.IconStyleConfig
import com.gomzen.launcher.model.ListRow
import com.gomzen.launcher.model.PlacementMode
import com.gomzen.launcher.model.ProfileFilter
import com.gomzen.launcher.model.SpaceItem
import com.gomzen.launcher.model.SpacePageConfig
import com.gomzen.launcher.model.SpaceSide
import com.gomzen.launcher.model.SurfaceMode
import com.gomzen.launcher.model.WaveEntry
import com.gomzen.launcher.model.buildAllAppsRows
import com.gomzen.launcher.model.buildHomeRows
import com.gomzen.launcher.update.UpdateRepository
import com.gomzen.launcher.weather.WeatherRepository
import com.gomzen.launcher.widget.WidgetHostManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.roundToInt

class HomeActivity : AppCompatActivity(), KoinComponent {

    private val repository: AppRepository by inject()
    private val iconLoader: IconLoader by inject()
    private val iconPackManager: IconPackManager by inject()
    private val prefs: LauncherPrefs by inject()
    private val weatherRepository: WeatherRepository by inject()
    private val mediaRepository: MediaRepository by inject()
    private val notificationBadgeStore: NotificationBadgeStore by inject()
    private val calendarRepository: CalendarRepository by inject()
    private val updateRepository: UpdateRepository by inject()
    private val widgetHostManager: WidgetHostManager by inject()

    private lateinit var rootContainer: FrameLayout
    private lateinit var backgroundTint: View
    private lateinit var workspacePager: HomeWorkspacePager
    private lateinit var homePageContainer: FrameLayout
    private lateinit var list: RecyclerView
    private lateinit var workProfileBar: LinearLayout
    private lateinit var wave: AlphabetWaveView
    private lateinit var pullIndicator: PullConfirmIndicatorView
    private lateinit var workspaceOverview: WorkspaceOverviewView
    private lateinit var widgetMenu: WidgetMenuView
    private lateinit var moveWidgetOverlay: MoveWidgetOverlayView
    private lateinit var widgetPickerSheet: WidgetPickerSheetView
    private lateinit var appPickerSheet: AppPickerSheetView
    private lateinit var widgetResizeBar: WidgetResizeBarView
    private lateinit var searchOverlay: SearchOverlayView
    private lateinit var appPopup: AppPopupView
    private lateinit var folderPickerSheet: FolderPickerSheetView
    private lateinit var settingsSheet: SettingsSheetView
    private lateinit var styleFontSheet: StyleFontSheetView
    private lateinit var iconStyleSheet: IconStyleSheetView
    private lateinit var onboardingSheet: OnboardingSheetView
    private lateinit var gestureController: HomeGestureController
    private lateinit var widgetController: HomeWidgetController
    private lateinit var homeAdapter: HomeAdapter
    private val layoutManager = LinearLayoutManager(this)
    private var wallpaperTheme = WallpaperTheme(this)
    private var clockTypefaceCache: Typeface = Typeface.SANS_SERIF
    private var appTypefaceCache: Typeface = Typeface.SANS_SERIF

    private var allApps: List<AppRepository.InstalledApp> = emptyList()
    private var appsByKey: Map<String, AppRepository.InstalledApp> = emptyMap()
    private var customLabelsCache: Map<String, String> = emptyMap()
    private var homeRows: List<ListRow> = emptyList()
    private var allAppsRows: List<ListRow> = emptyList()
    private var waveEntries: List<WaveEntry> = emptyList()
    private var currentMode: SurfaceMode = SurfaceMode.HOME
    private var preSearchMode: SurfaceMode = SurfaceMode.HOME
    private var activeProfileFilter: ProfileFilter = ProfileFilter.ALL
    private var lastMediaVisible: Boolean = false
    private var homeLayoutCache: HomeLayoutConfig = HomeLayoutConfig()
    private var topBarInset: Int = 0
    private var bottomBarInset: Int = 0
    private var activeLocationDialog: Dialog? = null
    private val activeDialogs = LinkedHashSet<Dialog>()
    private val spaceViews = HashMap<String, SpacePageView>()
    private var spacePageIdsInOrder: List<String> = emptyList()
    private var homePageIndex: Int = 0
    private var overviewTapOrigin: Triple<String, Float, Float>? = null
    private var pendingAppTarget: Triple<String, Float, Float>? = null
    private var appPopupLoadJob: Job? = null
    private var iconStyleLoadJob: Job? = null
    private var backupIoJob: Job? = null
    private var wallpaperIoJob: Job? = null
    private var onboardingShownThisSession: Boolean = false
    private val pendingSettingsRefresh = Runnable {
        if (!isFinishing && !isDestroyed && ::settingsSheet.isInitialized && settingsSheet.isOpen) {
            refreshSettingsSheet()
        }
    }

    private val widgetBindLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (::widgetController.isInitialized) {
            widgetController.onBindResult(result.resultCode, result.data)
        }
    }

    private val widgetConfigureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (::widgetController.isInitialized) {
            widgetController.onConfigureResult(result.resultCode, result.data)
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            lifecycleScope.launch {
                val res = weatherRepository.useDeviceLocation()
                if (res.isSuccess) {
                    activeLocationDialog?.takeIf { it.isShowing }?.dismiss()
                    activeLocationDialog = null
                }
                if (settingsSheet.isOpen) refreshSettingsSheet()
            }
        }
    }

    private val calendarPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && prefs.showCalendarAgenda()) {
            calendarRepository.refresh()
        }
        if (::homeAdapter.isInitialized) homeAdapter.refreshClock()
        if (::settingsSheet.isInitialized && settingsSheet.isOpen) refreshSettingsSheet()
    }

    private val defaultHomeRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (::settingsSheet.isInitialized && settingsSheet.isOpen) refreshSettingsSheet()
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) performExportBackup(uri)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) performImportBackup(uri)
    }

    private val pickWallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) applySelectedWallpaper(uri)
        }
    }

    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::homeAdapter.isInitialized) homeAdapter.refreshClock()
            if (prefs.showCalendarAgenda()) calendarRepository.refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        homeLayoutCache = prefs.homeLayout()
        clockTypefaceCache = LauncherFonts.resolve(this, prefs.clockFontId())
        appTypefaceCache = LauncherFonts.resolve(this, prefs.appFontId())
        widgetController = HomeWidgetController(
            context = this,
            widgetHostManager = widgetHostManager,
            prefs = prefs,
            launchBindIntent = { intent -> widgetBindLauncher.launch(intent) },
            launchConfigureIntent = { intent -> widgetConfigureLauncher.launch(intent) },
            callbacks = object : HomeWidgetController.Callbacks {
                override fun onCustomWidgetCommitted(item: CustomWidgetItem) {
                    rebuildLists()
                    if (currentMode != SurfaceMode.HOME) {
                        setMode(SurfaceMode.HOME, scrollToTop = true)
                    } else if (workspacePager.currentPageIndex != homePageIndex) {
                        workspacePager.scrollToPage(homePageIndex, smooth = true)
                    }
                }

                override fun onSpaceWidgetCommitted(updatedPage: SpacePageConfig) {
                    spaceViews[updatedPage.id]?.updateConfig(updatedPage)
                }

                override fun onWidgetBindFailed() {
                    Toast.makeText(this@HomeActivity, R.string.widget_bind_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
        widgetController.restoreInstanceState(savedInstanceState)
        widgetController.reconcileOrphans()
        rootContainer = buildRoot()
        setContentView(rootContainer)

        homeAdapter = HomeAdapter(
            iconLoader = iconLoader,
            widgetHostManager = widgetHostManager,
            theme = { wallpaperTheme.palette },
            layoutConfig = { homeLayoutCache },
            clockTypeface = { clockTypefaceCache },
            appTypeface = { appTypefaceCache },
            use24Hour = { prefs.clock24Hour() },
            hideFavoriteLabels = { prefs.hideFavoriteLabels() },
            favoriteLabel = { app -> resolveFavoriteLabel(app, customLabelsCache) },
            showWeather = { prefs.showWeather() },
            weatherSnapshot = { weatherRepository.weather.value },
            weatherLoading = { weatherRepository.isLoading.value },
            useFahrenheit = { prefs.useFahrenheit() },
            mediaState = { if (BuildConfig.ENABLE_RESTRICTED_SERVICES) mediaRepository.state.value else null },
            onClockClick = ::openClock,
            onDateClick = ::openCalendar,
            onClockLongClick = ::openWidgetMenu,
            onWeatherClick = ::openWeatherModal,
            onMediaOpen = { mediaRepository.openMediaApp(this) },
            onMediaPrev = { mediaRepository.skipPrevious() },
            onMediaPlayPause = { mediaRepository.togglePlayPause() },
            onMediaNext = { mediaRepository.skipNext() },
            onMediaLongClick = ::openWidgetMenu,
            onCustomWidgetLongClick = ::openCustomWidgetMenu,
            onAppClick = ::launchApp,
            onAppLongClick = { app, _ -> openAppPopup(app) },
            notificationSummary = { pkg -> notificationBadgeStore.summaryFor(pkg) },
            calendarEvent = { if (prefs.showCalendarAgenda()) calendarRepository.nextEvent.value else null },
            folderAppCount = { key -> prefs.folderApps(key).size },
            onAppSwipeRight = { app, _ -> openAppPopup(app) },
        )
        list.layoutManager = layoutManager
        list.adapter = homeAdapter

        applyThemeAndBars()
        refreshTypography()
        refreshAppIconSizes()
        wireWaveCallbacks()
        wireWindowInsets()
        rebuildWorkspacePages()

        onBackPressedDispatcher.addCallback(this) {
            when {
                onboardingSheet.isOpen -> onboardingSheet.stepBackOrDismiss()
                iconStyleSheet.isOpen -> iconStyleSheet.dismiss()
                styleFontSheet.isOpen -> styleFontSheet.dismiss()
                settingsSheet.isOpen -> settingsSheet.dismiss()
                folderPickerSheet.isOpen -> folderPickerSheet.dismiss()
                appPopup.isOpen -> appPopup.dismiss()
                widgetPickerSheet.isOpen -> widgetPickerSheet.dismiss()
                appPickerSheet.isOpen -> appPickerSheet.dismiss()
                searchOverlay.isOpen -> searchOverlay.close()
                widgetMenu.isOpen -> widgetMenu.dismiss()
                workspaceOverview.isOpen -> workspaceOverview.dismiss(notifyDismissed = true)
                widgetResizeBar.isOpen -> finishActiveWidgetResize()
                moveWidgetOverlay.isOpen -> moveWidgetOverlay.dismiss()
                activeSpacePageView()?.isEditingOrDragging == true ->
                    activeSpacePageView()?.exitEditMode(commit = true)
                currentMode == SurfaceMode.ALL_APPS -> setMode(SurfaceMode.HOME, scrollToTop = true)
                workspacePager.currentPageIndex != homePageIndex ->
                    workspacePager.scrollToPage(homePageIndex, smooth = true)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repository.apps.collect { apps -> render(apps) }
                }
                launch {
                    weatherRepository.weather.collect {
                        homeAdapter.refreshClock()
                        if (settingsSheet.isOpen) refreshSettingsSheet()
                    }
                }
                launch {
                    weatherRepository.isLoading.collect {
                        homeAdapter.refreshClock()
                    }
                }
                if (BuildConfig.ENABLE_RESTRICTED_SERVICES) {
                    launch {
                        mediaRepository.state.collect { state ->
                            val nowVisible = state != null && prefs.showMediaPlayer()
                            if (nowVisible != lastMediaVisible) {
                                rebuildLists()
                            } else if (nowVisible) {
                                homeAdapter.refreshMedia()
                            }
                        }
                    }
                }
                launch {
                    notificationBadgeStore.summaries.collect {
                        homeAdapter.refreshFavorites()
                    }
                }
                launch {
                    calendarRepository.nextEvent.collect {
                        homeAdapter.refreshClock()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        appPopupLoadJob?.cancel()
        iconStyleLoadJob?.cancel()
        dismissAllDialogs()
        if (::gestureController.isInitialized) {
            gestureController.cancelPending(if (::list.isInitialized) list else null)
        }
        if (::pullIndicator.isInitialized) pullIndicator.hideImmediately()
        spaceViews.values.forEach { it.exitEditMode(commit = true) }
        if (::onboardingSheet.isInitialized && onboardingSheet.isOpen) onboardingSheet.dismiss(notifySkip = false)
        if (::iconStyleSheet.isInitialized && iconStyleSheet.isOpen) iconStyleSheet.dismiss()
        if (::styleFontSheet.isInitialized && styleFontSheet.isOpen) styleFontSheet.dismiss()
        if (::widgetResizeBar.isInitialized && widgetResizeBar.isOpen) finishActiveWidgetResize()
        if (::moveWidgetOverlay.isInitialized && moveWidgetOverlay.isOpen) moveWidgetOverlay.dismiss()
        if (::appPickerSheet.isInitialized && appPickerSheet.isOpen) appPickerSheet.dismiss()
        if (::widgetPickerSheet.isInitialized && widgetPickerSheet.isOpen) widgetPickerSheet.dismiss()
        if (::widgetMenu.isInitialized && widgetMenu.isOpen) widgetMenu.dismiss()
        if (::workspaceOverview.isInitialized && workspaceOverview.isOpen) {
            workspaceOverview.dismiss(notifyDismissed = false)
        }
        if (::settingsSheet.isInitialized && settingsSheet.isOpen) settingsSheet.dismiss()
        if (::folderPickerSheet.isInitialized && folderPickerSheet.isOpen) folderPickerSheet.dismiss()
        if (::appPopup.isInitialized && appPopup.isOpen) appPopup.dismiss()
        if (::searchOverlay.isInitialized && searchOverlay.isOpen) searchOverlay.close()
        if (currentMode != SurfaceMode.HOME) {
            setMode(SurfaceMode.HOME, scrollToTop = true)
        } else {
            if (::workspacePager.isInitialized && workspacePager.currentPageIndex != homePageIndex) {
                workspacePager.scrollToPage(homePageIndex, smooth = false)
            }
            if (::list.isInitialized) {
                layoutManager.scrollToPositionWithOffset(0, 0)
                wave.hideImmediately()
            }
        }
    }

    override fun onSearchRequested(): Boolean {
        if (::searchOverlay.isInitialized) {
            appPopupLoadJob?.cancel()
            iconStyleLoadJob?.cancel()
            dismissAllDialogs()
            if (::onboardingSheet.isInitialized && onboardingSheet.isOpen) onboardingSheet.dismiss(notifySkip = false)
            if (::iconStyleSheet.isInitialized && iconStyleSheet.isOpen) iconStyleSheet.dismiss()
            if (::styleFontSheet.isInitialized && styleFontSheet.isOpen) styleFontSheet.dismiss()
            if (::settingsSheet.isInitialized && settingsSheet.isOpen) settingsSheet.dismiss()
            if (::folderPickerSheet.isInitialized && folderPickerSheet.isOpen) folderPickerSheet.dismiss()
            if (::appPopup.isInitialized && appPopup.isOpen) appPopup.dismiss()
            if (::widgetPickerSheet.isInitialized && widgetPickerSheet.isOpen) widgetPickerSheet.dismiss()
            if (::appPickerSheet.isInitialized && appPickerSheet.isOpen) appPickerSheet.dismiss()
            if (::widgetMenu.isInitialized && widgetMenu.isOpen) widgetMenu.dismiss()
            if (::workspaceOverview.isInitialized && workspaceOverview.isOpen) {
                workspaceOverview.dismiss(notifyDismissed = false)
            }
            if (::widgetResizeBar.isInitialized && widgetResizeBar.isOpen) finishActiveWidgetResize()
            if (::moveWidgetOverlay.isInitialized && moveWidgetOverlay.isOpen) moveWidgetOverlay.dismiss()
            activeSpacePageView()?.exitEditMode(commit = true)
            openSearch()
            return true
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        if (BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.showMediaPlayer()) mediaRepository.refresh()
        if (prefs.showWeather()) weatherRepository.refreshIfStale()
        if (prefs.showCalendarAgenda()) calendarRepository.refresh() else calendarRepository.clear()
        applyThemeAndBars()
        if (::list.isInitialized) {
            applyListPadding()
            updateWorkProfileBar()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nightMask = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (nightMask != Configuration.UI_MODE_NIGHT_UNDEFINED) {
            val resConfig = resources.configuration
            if ((resConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) != nightMask) {
                resConfig.uiMode = (resConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMask
            }
        }
        applyThemeAndBars(newConfig)
        if (::list.isInitialized) {
            applyListPadding()
        }
        if (::homeAdapter.isInitialized) {
            homeAdapter.notifyDataSetChanged()
        }
        spaceViews.values.forEach { it.requestLayout() }
        updateSheetViewports()
        if (::list.isInitialized) {
            list.post { repositionMoveHandles() }
        }
    }

    private fun updateSheetViewports() {
        if (::settingsSheet.isInitialized) settingsSheet.updateViewportSize()
        if (::styleFontSheet.isInitialized) styleFontSheet.updateViewportSize()
        if (::iconStyleSheet.isInitialized) iconStyleSheet.updateViewportSize()
        if (::folderPickerSheet.isInitialized) folderPickerSheet.updateViewportSize()
        if (::onboardingSheet.isInitialized) onboardingSheet.updateViewportSize()
        if (::appPickerSheet.isInitialized) appPickerSheet.updateViewportSize()
        if (::widgetPickerSheet.isInitialized) widgetPickerSheet.updateViewportSize()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::widgetController.isInitialized) {
            widgetController.saveInstanceState(outState)
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, clockReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        repository.start()
        if (BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.showMediaPlayer()) mediaRepository.start()
        widgetHostManager.startListening()
    }

    override fun onStop() {
        appPopupLoadJob?.cancel()
        iconStyleLoadJob?.cancel()
        runCatching { unregisterReceiver(clockReceiver) }
        if (::gestureController.isInitialized) {
            gestureController.cancelPending(if (::list.isInitialized) list else null)
        }
        if (::pullIndicator.isInitialized) pullIndicator.hideImmediately()
        repository.stop()
        if (BuildConfig.ENABLE_RESTRICTED_SERVICES) mediaRepository.stop()
        widgetHostManager.stopListening()
        super.onStop()
    }

    override fun onDestroy() {
        appPopupLoadJob?.cancel()
        iconStyleLoadJob?.cancel()
        backupIoJob?.cancel()
        wallpaperIoJob?.cancel()
        if (::settingsSheet.isInitialized) settingsSheet.removeCallbacks(pendingSettingsRefresh)
        if (::widgetPickerSheet.isInitialized) widgetPickerSheet.release()
        dismissAllDialogs()
        if (::workspaceOverview.isInitialized) workspaceOverview.dismiss(notifyDismissed = false)
        widgetHostManager.clearViewCache()
        super.onDestroy()
    }

    private fun buildRoot(): FrameLayout {
        val root = FrameLayout(this)

        backgroundTint = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        pullIndicator = PullConfirmIndicatorView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        gestureController = HomeGestureController(
            context = this,
            isHomeMode = { currentMode == SurfaceMode.HOME },
            isDoubleTapLockEnabled = { BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.doubleTapToLock() },
            isSwipeDownStatusBarEnabled = { BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.swipeDownStatusBar() },
            onPullProgress = { action, progress, armed ->
                pullIndicator.updatePull(action, progress, armed)
            },
            onPullEnd = { confirmed ->
                pullIndicator.finishPull(confirmed)
            },
            onDoubleTapEmptySpace = ::lockScreen,
            onSwipeDownStatusBar = ::openStatusBar,
        )

        list = object : RecyclerView(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
                gestureController.onDispatchTouchEvent(this, ev) { event ->
                    super.dispatchTouchEvent(event)
                }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            clipToPadding = false
            itemAnimator = null
            isVerticalFadingEdgeEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            setBackgroundColor(0x00000000)
            setPadding(
                dp(Tokens.LIST_INSET_START),
                0,
                dp(Tokens.LIST_INSET_END),
                0,
            )
        }

        wave = AlphabetWaveView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(Tokens.WAVE_WIDTH_DP),
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END,
            )
        }

        searchOverlay = SearchOverlayView(
            context = this,
            iconLoader = iconLoader,
            onLaunch = ::launchApp,
            onAppLongClick = { app, _ -> openAppPopup(app) },
            onOpenSettings = ::openSettings,
            onDismissed = ::onSearchClosed,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        appPopup = AppPopupView(this, iconLoader, ::handlePopupAction).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        folderPickerSheet = FolderPickerSheetView(
            context = this,
            iconLoader = iconLoader,
            callbacks = object : FolderPickerSheetView.Callbacks {
                override fun onSaveFolder(ownerKey: String, selectedAppKeys: List<String>) {
                    prefs.setFolderApps(ownerKey, selectedAppKeys)
                    homeAdapter.refreshFavorites()
                }

                override fun onDismissed() = Unit
            },
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        settingsSheet = SettingsSheetView(this, iconLoader, settingsCallbacks).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        widgetMenu = WidgetMenuView(
            context = this,
            callbacks = object : WidgetMenuView.Callbacks {
                override fun onMoveWidget() = openMoveWidget()
                override fun onOpenClockStyle() = openClockStyle()
                override fun onOpenAppFont() = openAppFont()
                override fun onOpenSettings() = openSettings()
                override fun onChangeWallpaper() = openWallpaperPicker()
                override fun onAddCustomWidget() = openWidgetPicker(HomeWidgetController.WidgetTarget.Home)
                override fun onAddSpace(side: SpaceSide) = addSpace(side)
                override fun onResizeCustomWidget(item: CustomWidgetItem) = openWidgetResize(item)
                override fun onMoveCustomWidget(item: CustomWidgetItem, delta: Int) =
                    moveCustomWidget(item, delta)
                override fun onRemoveCustomWidget(item: CustomWidgetItem) =
                    removeCustomWidget(item)
                override fun onSpaceAddApp(spaceId: String, tapXFrac: Float, tapYFrac: Float) =
                    openAppPicker(spaceId, tapXFrac, tapYFrac)
                override fun onSpaceAddWidget(spaceId: String, tapXFrac: Float, tapYFrac: Float) =
                    openWidgetPicker(HomeWidgetController.WidgetTarget.Space(spaceId, tapXFrac, tapYFrac))
                override fun onSpaceTogglePlacementMode(spaceId: String) =
                    toggleSpacePlacementMode(spaceId)
                override fun onSpaceConfigureGridSize(spaceId: String) =
                    openSpaceGridDialog(spaceId)
                override fun onRemoveSpace(spaceId: String) =
                    confirmRemoveSpace(spaceId, refreshOverview = false)
                override fun onSpaceItemMoveResize(spaceId: String, item: SpaceItem) {
                    spaceViews[spaceId]?.enterEditMode(item.id)
                }
                override fun onSpaceItemToggleLabel(spaceId: String, item: SpaceItem.AppIcon) =
                    toggleSpaceItemLabel(spaceId, item)
                override fun onSpaceItemAppInfo(appKey: String) =
                    openAppInfoByKey(appKey)
                override fun onSpaceItemRemove(spaceId: String, item: SpaceItem) =
                    removeSpaceItem(spaceId, item)
            },
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        moveWidgetOverlay = MoveWidgetOverlayView(
            context = this,
            callbacks = moveWidgetCallbacks,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        widgetResizeBar = WidgetResizeBarView(
            context = this,
            callbacks = object : WidgetResizeBarView.Callbacks {
                override fun onHeightChanged(appWidgetId: Int, heightDp: Int) {
                    homeAdapter.updateLiveWidgetHeightPx(list, appWidgetId, heightDp)
                }

                override fun onFinishResize(appWidgetId: Int, heightDp: Int) {
                    prefs.updateCustomWidgetHeight(appWidgetId, heightDp)
                    rebuildLists()
                }
            },
        )

        widgetPickerSheet = WidgetPickerSheetView(
            context = this,
            widgetHostManager = widgetHostManager,
            callbacks = object : WidgetPickerSheetView.Callbacks {
                override fun onWidgetSelected(option: WidgetHostManager.WidgetOption) {
                    widgetPickerSheet.dismiss()
                    widgetController.handleWidgetOptionSelected(option)
                }

                override fun onDismissed() = Unit
            },
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        appPickerSheet = AppPickerSheetView(
            context = this,
            iconLoader = iconLoader,
            callbacks = object : AppPickerSheetView.Callbacks {
                override fun onAppSelected(app: AppRepository.InstalledApp) {
                    handleAppSelectedForSpace(app)
                }

                override fun onDismissed() {
                    pendingAppTarget = null
                }
            },
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        styleFontSheet = StyleFontSheetView(
            context = this,
            iconLoader = iconLoader,
            callbacks = styleFontCallbacks,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        iconStyleSheet = IconStyleSheetView(
            context = this,
            iconLoader = iconLoader,
            callbacks = iconStyleCallbacks,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        onboardingSheet = OnboardingSheetView(
            context = this,
            iconLoader = iconLoader,
            callbacks = onboardingCallbacks,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        workProfileBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            elevation = dpFloat(6)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            )
        }

        homePageContainer = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(list)
            addView(workProfileBar)
            addView(wave)
        }

        workspaceOverview = WorkspaceOverviewView(
            context = this,
            callbacks = overviewCallbacks,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        workspacePager = HomeWorkspacePager(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isPagingBlocked = {
                currentMode != SurfaceMode.HOME ||
                    wave.isActiveDrag ||
                    moveWidgetOverlay.isOpen ||
                    widgetResizeBar.isOpen ||
                    workspaceOverview.isOpen ||
                    widgetMenu.isOpen ||
                    widgetPickerSheet.isOpen ||
                    appPickerSheet.isOpen ||
                    folderPickerSheet.isOpen ||
                    settingsSheet.isOpen ||
                    styleFontSheet.isOpen ||
                    iconStyleSheet.isOpen ||
                    onboardingSheet.isOpen ||
                    appPopup.isOpen ||
                    searchOverlay.isOpen ||
                    activeSpacePageView()?.isEditingOrDragging == true
            }
        }

        root.addView(backgroundTint)
        root.addView(workspacePager)
        root.addView(pullIndicator)
        root.addView(moveWidgetOverlay)
        root.addView(widgetResizeBar)
        root.addView(workspaceOverview)
        root.addView(widgetMenu)
        root.addView(searchOverlay)
        root.addView(appPickerSheet)
        root.addView(widgetPickerSheet)
        root.addView(appPopup)
        root.addView(folderPickerSheet)
        root.addView(settingsSheet)
        root.addView(styleFontSheet)
        root.addView(iconStyleSheet)
        root.addView(onboardingSheet)
        return root
    }

    private fun wireWaveCallbacks() {
        wave.onSelectHome = {
            if (currentMode != SurfaceMode.HOME) {
                setMode(SurfaceMode.HOME, scrollToTop = true)
            } else {
                layoutManager.scrollToPositionWithOffset(0, 0)
            }
        }
        wave.onSelectLetter = { _, targetPosition ->
            if (currentMode != SurfaceMode.ALL_APPS) {
                setMode(SurfaceMode.ALL_APPS, scrollToTop = false)
            }
            if (targetPosition >= 0) {
                layoutManager.scrollToPositionWithOffset(targetPosition, dp(12))
            }
        }
        wave.onSelectSearch = {
            openSearch()
        }
    }

    private fun wireWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomWithIme = maxOf(bars.bottom, ime.bottom)
            topBarInset = bars.top
            bottomBarInset = bars.bottom
            applyListPadding()
            workspacePager.updateBottomInset(bars.bottom)
            spaceViews.values.forEach { it.updateInsets(bars.top, bars.bottom) }
            wave.updatePadding(top = bars.top, bottom = bars.bottom)
            pullIndicator.updateInsets(top = bars.top, bottom = bars.bottom)
            moveWidgetOverlay.updateInsets(top = bars.top, bottom = bars.bottom)
            widgetResizeBar.updateInsets(bottom = bars.bottom)
            workspaceOverview.updateInsets(top = bars.top, bottom = bars.bottom)
            widgetMenu.updateInsets(top = bars.top, bottom = bars.bottom)
            searchOverlay.updateInsets(
                topBarInset = bars.top,
                bottomInset = bottomWithIme,
            )
            appPopup.updateInsets(top = bars.top, bottom = bars.bottom)
            folderPickerSheet.updateInsets(top = bars.top, bottom = bottomWithIme)
            appPickerSheet.updateInsets(top = bars.top, bottom = bottomWithIme)
            widgetPickerSheet.updateInsets(top = bars.top, bottom = bottomWithIme)
            settingsSheet.updateInsets(bottom = bars.bottom)
            styleFontSheet.updateInsets(top = bars.top, bottom = bottomWithIme)
            iconStyleSheet.updateInsets(top = bars.top, bottom = bars.bottom)
            onboardingSheet.updateInsets(top = bars.top, bottom = bottomWithIme)
            insets
        }
    }

    private fun applyListPadding() {
        if (!::list.isInitialized) return
        val baseLeftPx: Int
        val baseRightPx: Int
        if (currentMode == SurfaceMode.HOME) {
            baseLeftPx = dp(homeLayoutCache.horizontalMarginDp)
            val minRightDp = if (homeLayoutCache.appsAlign == HomeAlign.END) 48 else homeLayoutCache.horizontalMarginDp
            baseRightPx = dp(maxOf(homeLayoutCache.horizontalMarginDp, minRightDp))
        } else {
            baseLeftPx = dp(Tokens.LIST_INSET_START)
            baseRightPx = dp(Tokens.LIST_INSET_END)
        }
        val screenWidthPx = resources.displayMetrics.widthPixels
        val leftPx: Int
        val rightPx: Int
        if (screenWidthPx > dp(600)) {
            val maxContentWidthPx = dp(560)
            val extraHorizontalPx = ((screenWidthPx - maxContentWidthPx) / 2).coerceAtLeast(0)
            leftPx = maxOf(baseLeftPx, extraHorizontalPx)
            rightPx = maxOf(baseRightPx, extraHorizontalPx)
        } else {
            leftPx = baseLeftPx
            rightPx = baseRightPx
        }
        val showWorkBar = currentMode == SurfaceMode.ALL_APPS && repository.hasWorkProfile()
        val extraTopPx = if (showWorkBar) dp(WORK_PROFILE_BAR_CLEARANCE_DP) else 0
        if (::workProfileBar.isInitialized) {
            val lp = workProfileBar.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                val targetTop = topBarInset + dp(8)
                val targetEnd = maxOf(rightPx, dp(Tokens.WAVE_WIDTH_DP + 8))
                if (lp.topMargin != targetTop || lp.marginStart != leftPx || lp.marginEnd != targetEnd) {
                    lp.topMargin = targetTop
                    lp.marginStart = leftPx
                    lp.marginEnd = targetEnd
                    workProfileBar.layoutParams = lp
                }
            }
        }
        list.updatePadding(
            left = leftPx,
            right = rightPx,
            top = topBarInset + extraTopPx,
            bottom = bottomBarInset + dp(24),
        )
    }

    private fun updateWorkProfileBar() {
        if (!::workProfileBar.isInitialized) return
        val shouldShow = currentMode == SurfaceMode.ALL_APPS && repository.hasWorkProfile()
        if (!shouldShow) {
            workProfileBar.visibility = View.GONE
            return
        }
        val ui = wallpaperTheme.palette.ui
        val isWorkPaused = repository.isWorkProfilePaused()
        workProfileBar.background = NiagaraChrome.surfaceCardDrawable(ui, 999, this)
        workProfileBar.removeAllViews()

        val personalSelected = activeProfileFilter != ProfileFilter.WORK
        val workSelected = activeProfileFilter == ProfileFilter.WORK

        workProfileBar.addView(
            buildWorkProfilePill(
                label = getString(R.string.profile_personal),
                selected = personalSelected,
                ui = ui,
            ) {
                if (activeProfileFilter != ProfileFilter.PERSONAL) {
                    activeProfileFilter = ProfileFilter.PERSONAL
                    rebuildLists()
                    layoutManager.scrollToPositionWithOffset(0, 0)
                }
            },
        )

        workProfileBar.addView(
            buildWorkProfilePill(
                label = getString(R.string.profile_work),
                selected = workSelected,
                ui = ui,
                marginStartDp = 4,
                contentDesc = if (isWorkPaused) getString(R.string.profile_work_paused) else null,
            ) {
                if (activeProfileFilter != ProfileFilter.WORK) {
                    activeProfileFilter = ProfileFilter.WORK
                    rebuildLists()
                    layoutManager.scrollToPositionWithOffset(0, 0)
                }
            },
        )

        if (workSelected) {
            val toggleLabel = getString(
                if (isWorkPaused) R.string.profile_work_resume else R.string.profile_work_pause,
            )
            workProfileBar.addView(
                buildWorkProfilePill(
                    label = toggleLabel,
                    selected = isWorkPaused,
                    ui = ui,
                    marginStartDp = 6,
                    chipFillWhenUnselected = true,
                ) {
                    repository.setWorkProfilePaused(!isWorkPaused)
                    updateWorkProfileBar()
                },
            )
        }

        workProfileBar.visibility = View.VISIBLE
    }

    private fun buildWorkProfilePill(
        label: String,
        selected: Boolean,
        ui: UiTheme.Palette,
        marginStartDp: Int = 0,
        chipFillWhenUnselected: Boolean = false,
        contentDesc: String? = null,
        onClick: () -> Unit,
    ): TextView {
        val fill = when {
            selected -> ui.accentContainer
            chipFillWhenUnselected -> ui.surfaceChip
            else -> Color.TRANSPARENT
        }
        val fg = if (selected) ui.accent else ui.onSurface
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = LauncherFonts.ui(this@HomeActivity)
            setTextColor(fg)
            setSingleLine(true)
            isClickable = true
            isFocusable = true
            isSelected = selected
            if (contentDesc != null) {
                contentDescription = contentDesc
            }
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = NiagaraChrome.ripplePill(
                fillColor = fill,
                rippleColor = ui.ripple,
                radiusPx = dpFloat(999),
                focusColor = ui.accent,
                focusStrokeWidthPx = maxOf(2, dp(2)),
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (marginStartDp > 0) marginStart = dp(marginStartDp)
            }
            setOnClickListener { onClick() }
            NiagaraMotion.attachPressScale(this, 0.95f)
        }
    }

    private fun applyThemeAndBars(config: Configuration? = null) {
        val p = wallpaperTheme.refresh(config)
        val (themedBg, themedFg) = resolveThemedIconPalette(p.ui)
        iconLoader.setThemedPalette(themedBg, themedFg)
        val themedActive = prefs.iconStyle().themedIcons
        if (themedActive) {
            iconLoader.invalidateAll()
        }
        workspacePager.applyPalette(p)
        spaceViews.values.forEach {
            it.applyPalette(p)
            if (themedActive) it.updateApps(allApps)
        }
        wave.applyPalette(p)
        pullIndicator.applyPalette(p)
        if (::workProfileBar.isInitialized) updateWorkProfileBar()
        if (::homeAdapter.isInitialized) homeAdapter.notifyDataSetChanged()
        if (::searchOverlay.isInitialized) searchOverlay.applyTheme(p.ui)
        if (::moveWidgetOverlay.isInitialized && moveWidgetOverlay.isOpen) moveWidgetOverlay.applyLiveTheme(p)
        if (::widgetResizeBar.isInitialized && widgetResizeBar.isOpen) widgetResizeBar.applyLiveTheme(p)
        if (::widgetPickerSheet.isInitialized && widgetPickerSheet.isOpen) widgetPickerSheet.applyLiveTheme(p)
        if (::appPickerSheet.isInitialized && appPickerSheet.isOpen) appPickerSheet.applyLiveTheme(p)
        if (::folderPickerSheet.isInitialized && folderPickerSheet.isOpen) folderPickerSheet.applyLiveTheme(p)
        if (::styleFontSheet.isInitialized && styleFontSheet.isOpen) styleFontSheet.applyLiveTheme(p)
        if (::iconStyleSheet.isInitialized && iconStyleSheet.isOpen) iconStyleSheet.applyLiveTheme(p)
        if (::onboardingSheet.isInitialized && onboardingSheet.isOpen) onboardingSheet.applyLiveTheme(p)
        if (::settingsSheet.isInitialized && settingsSheet.isOpen) refreshSettingsSheet()
        if (::workspaceOverview.isInitialized && workspaceOverview.isOpen) {
            refreshOverviewIfOpen(focusKey = null)
        }
        updateSystemBarAppearance(p)
    }

    private fun resolveThemedIconPalette(ui: UiTheme.Palette): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val resolved = runCatching {
                if (ui.isDark) {
                    ContextCompat.getColor(this, android.R.color.system_accent1_700) to
                        ContextCompat.getColor(this, android.R.color.system_accent1_100)
                } else {
                    ContextCompat.getColor(this, android.R.color.system_accent1_100) to
                        ContextCompat.getColor(this, android.R.color.system_accent1_700)
                }
            }.getOrNull()
            if (resolved != null) return resolved
        }
        return ui.accentContainer to ui.accent
    }

    private fun updateSystemBarAppearance(p: WallpaperTheme.Palette) {
        val searchLight = ::searchOverlay.isInitialized && searchOverlay.isOpen && !p.ui.isDark
        val controller = WindowInsetsControllerCompat(window, rootContainer)
        controller.isAppearanceLightStatusBars = searchLight || !p.isDarkWallpaper
        controller.isAppearanceLightNavigationBars = searchLight || !p.isDarkWallpaper
    }

    private fun render(apps: List<AppRepository.InstalledApp>) {
        allApps = apps
        appsByKey = apps.associateBy { it.key }
        val migrated = if (apps.isNotEmpty()) {
            prefs.migrateLegacyAppKeys(apps.associate { it.legacyKey to it.key })
        } else {
            false
        }
        val isFreshInstall = apps.isNotEmpty() && !prefs.onboardingCompleted() && prefs.favorites().isEmpty()
        if (apps.isNotEmpty()) {
            if (!isFreshInstall && !prefs.onboardingCompleted()) {
                prefs.setOnboardingCompleted(true)
            }
            prefs.ensureInitialized(defaultFavoriteKeys(apps, packageName))
        }
        if (migrated) {
            val updatedPages = prefs.spacePages().associateBy { it.id }
            spaceViews.forEach { (id, view) ->
                updatedPages[id]?.let { view.updateConfig(it) }
            }
        }
        rebuildLists()
        spaceViews.values.forEach { it.updateApps(apps) }
        searchOverlay.updateApps(apps.filter { it.key !in prefs.hidden() }, customLabelsCache)
        if (settingsSheet.isOpen) refreshSettingsSheet()
        if (isFreshInstall && !onboardingShownThisSession) {
            onboardingShownThisSession = true
            val hiddenKeys = prefs.hidden()
            val selectable = apps.filter { it.component.packageName != packageName && it.key !in hiddenKeys }
            onboardingSheet.open(
                apps = selectable,
                preselectedKeys = prefs.favorites(),
                palette = wallpaperTheme.palette,
            )
        }
    }

    private fun rebuildLists() {
        val hiddenKeys = prefs.hidden()
        val favOrder = prefs.favorites()
        customLabelsCache = prefs.customLabels()
        val favApps = favOrder.mapNotNull { key ->
            if (key in hiddenKeys) null else appsByKey[key]
        }
        val favKeySet = favApps.mapTo(HashSet()) { it.key }

        val showMedia = BuildConfig.ENABLE_RESTRICTED_SERVICES &&
            prefs.showMediaPlayer() &&
            mediaRepository.state.value != null
        lastMediaVisible = showMedia
        val storedWidgets = prefs.customWidgets()
        val (validWidgets, invalidWidgets) = storedWidgets.partition {
            widgetHostManager.providerInfo(it.appWidgetId) != null
        }
        if (invalidWidgets.isNotEmpty()) {
            invalidWidgets.forEach { widgetHostManager.deleteAppWidgetId(it.appWidgetId) }
            prefs.setCustomWidgets(validWidgets)
        }
        homeRows = buildHomeRows(
            favorites = favApps,
            showMediaPlayer = showMedia,
            customWidgets = validWidgets,
        )
        val hasWork = repository.hasWorkProfile()
        if (!hasWork) {
            activeProfileFilter = ProfileFilter.ALL
        } else if (activeProfileFilter == ProfileFilter.ALL) {
            activeProfileFilter = ProfileFilter.PERSONAL
        }
        val (directoryRows, entries) = buildAllAppsRows(
            apps = allApps,
            hiddenKeys = hiddenKeys,
            favoriteKeys = favKeySet,
            excludePackage = packageName,
            profileFilter = activeProfileFilter,
        )
        allAppsRows = directoryRows
        waveEntries = entries
        wave.submit(entries)
        applyListPadding()
        updateWorkProfileBar()

        if (currentMode == SurfaceMode.HOME) {
            homeAdapter.submit(homeRows, homeMode = true)
        } else if (currentMode == SurfaceMode.ALL_APPS) {
            homeAdapter.submit(allAppsRows, homeMode = false)
        }
    }

    private fun setMode(newMode: SurfaceMode, scrollToTop: Boolean) {
        if (newMode == SurfaceMode.SEARCH) {
            openSearch()
            return
        }
        currentMode = newMode
        if (newMode == SurfaceMode.HOME && ::searchOverlay.isInitialized && searchOverlay.isOpen) {
            searchOverlay.close()
        }
        val hasWork = repository.hasWorkProfile()
        if (newMode == SurfaceMode.HOME) {
            val defaultFilter = if (hasWork) ProfileFilter.PERSONAL else ProfileFilter.ALL
            if (activeProfileFilter != defaultFilter) {
                activeProfileFilter = defaultFilter
                rebuildLists()
            }
        } else if (newMode == SurfaceMode.ALL_APPS) {
            if (hasWork && activeProfileFilter == ProfileFilter.ALL) {
                activeProfileFilter = ProfileFilter.PERSONAL
                rebuildLists()
            } else if (!hasWork && activeProfileFilter != ProfileFilter.ALL) {
                activeProfileFilter = ProfileFilter.ALL
                rebuildLists()
            }
        }
        applyListPadding()
        updateWorkProfileBar()
        wave.setActiveMode(newMode)
        workspacePager.animate().cancel()
        workspacePager.alpha = 1f
        workspacePager.visibility = View.VISIBLE
        if (workspacePager.currentPageIndex != homePageIndex) {
            workspacePager.scrollToPage(homePageIndex, smooth = false)
        }
        list.visibility = View.VISIBLE
        wave.visibility = View.VISIBLE
        list.animate().cancel()
        wave.animate().cancel()
        list.alpha = 1f
        wave.alpha = 1f

        val tintTarget = if (newMode == SurfaceMode.ALL_APPS) {
            Tokens.ALL_APPS_SCRIM_ALPHA / 255f
        } else {
            0f
        }
        backgroundTint.animate().alpha(tintTarget).setDuration(180L).start()

        if (newMode == SurfaceMode.HOME) {
            homeAdapter.submit(homeRows, homeMode = true)
            if (scrollToTop && !wave.isActiveDrag) {
                wave.hideImmediately()
            }
        } else {
            homeAdapter.submit(allAppsRows, homeMode = false)
        }
        if (scrollToTop) {
            layoutManager.scrollToPositionWithOffset(0, 0)
        }
        updateSystemBarAppearance(wallpaperTheme.palette)
    }

    private fun openSearch() {
        if (searchOverlay.isOpen) return
        if (currentMode != SurfaceMode.SEARCH) {
            preSearchMode = currentMode
        }
        currentMode = SurfaceMode.SEARCH
        if (::workProfileBar.isInitialized) workProfileBar.visibility = View.GONE
        wave.hideImmediately()
        workspacePager.animate().cancel()
        list.animate().cancel()
        wave.animate().cancel()
        workspacePager.alpha = 0f
        workspacePager.visibility = View.INVISIBLE
        list.alpha = 0f
        wave.alpha = 0f
        list.visibility = View.INVISIBLE
        wave.visibility = View.INVISIBLE
        searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
        searchOverlay.open()
        updateSystemBarAppearance(wallpaperTheme.palette)
    }

    private fun onSearchClosed() {
        if (currentMode == SurfaceMode.SEARCH) {
            setMode(preSearchMode, scrollToTop = false)
        }
        updateSystemBarAppearance(wallpaperTheme.palette)
    }

    private fun openAppPopup(app: AppRepository.InstalledApp) {
        appPopupLoadJob?.cancel()
        val favList = prefs.favorites()
        val favIdx = favList.indexOf(app.key)
        val isFav = favIdx >= 0
        val isHidden = prefs.isHidden(app.key)
        val displayLabel = resolveFavoriteLabel(app, customLabelsCache)
        val canMoveUp = isFav && favIdx > 0
        val canMoveDown = isFav && favIdx < favList.lastIndex
        val folderApps = if (isFav) {
            prefs.folderApps(app.key).mapNotNull { key -> appsByKey[key] }
        } else {
            emptyList()
        }
        val densityDpi = resources.displayMetrics.densityDpi

        appPopupLoadJob = lifecycleScope.launch {
            val (shortcuts, shortcutIcons) = withContext(Dispatchers.IO) {
                val list = repository.shortcutsFor(app)
                val icons = list.map { repository.shortcutIcon(it, densityDpi) }
                list to icons
            }
            if (isFinishing || isDestroyed) return@launch
            appPopup.show(
                app = app,
                displayLabel = displayLabel,
                isFavorite = isFav,
                isHidden = isHidden,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                shortcuts = shortcuts,
                shortcutIcons = shortcutIcons,
                palette = wallpaperTheme.palette,
                appTypeface = appTypefaceCache,
                folderApps = folderApps,
            )
        }
    }

    private fun openFolderPicker(ownerApp: AppRepository.InstalledApp) {
        val displayLabel = resolveFavoriteLabel(ownerApp, customLabelsCache)
        val hiddenKeys = prefs.hidden()
        val currentSelected = prefs.folderApps(ownerApp.key).toSet()
        val selectable = allApps.filter { it.key !in hiddenKeys || it.key in currentSelected }
        folderPickerSheet.open(
            ownerApp = ownerApp,
            ownerDisplayLabel = displayLabel,
            allApps = selectable,
            selectedKeys = currentSelected,
            palette = wallpaperTheme.palette,
            appTypeface = appTypefaceCache,
        )
    }

    private fun handlePopupAction(action: AppPopupView.PopupAction) {
        when (action) {
            is AppPopupView.PopupAction.LaunchFolderApp -> {
                launchApp(action.app, action.source)
                if (searchOverlay.isOpen) searchOverlay.close()
            }

            is AppPopupView.PopupAction.EditPopupFolder -> {
                openFolderPicker(action.app)
            }

            is AppPopupView.PopupAction.LaunchShortcut -> {
                val opts = ActivityOptions
                    .makeScaleUpAnimation(
                        action.source,
                        0,
                        0,
                        action.source.width.coerceAtLeast(1),
                        action.source.height.coerceAtLeast(1),
                    )
                    .toBundle()
                repository.launchShortcut(action.shortcut, null, opts)
                if (searchOverlay.isOpen) searchOverlay.close()
            }

            is AppPopupView.PopupAction.ToggleFavorite -> {
                prefs.toggleFavorite(action.app.key)
                rebuildLists()
            }

            is AppPopupView.PopupAction.MoveFavorite -> {
                prefs.moveFavorite(action.app.key, action.delta)
                rebuildLists()
            }

            is AppPopupView.PopupAction.RenameApp -> {
                openRenameDialog(action.app)
            }

            is AppPopupView.PopupAction.ToggleHidden -> {
                prefs.toggleHidden(action.app.key)
                rebuildLists()
                searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
            }

            is AppPopupView.PopupAction.OpenAppInfo -> {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${action.app.component.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(intent) }
            }

            is AppPopupView.PopupAction.UninstallApp -> {
                val intent = Intent(
                    Intent.ACTION_DELETE,
                    Uri.parse("package:${action.app.component.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(intent) }
            }
        }
    }

    private fun trackDialog(dialog: Dialog): Dialog {
        activeDialogs.add(dialog)
        return dialog
    }

    private fun untrackDialog(dialog: Dialog) {
        activeDialogs.remove(dialog)
        if (activeLocationDialog === dialog) {
            activeLocationDialog = null
        }
    }

    private fun dismissAllDialogs() {
        val snapshot = activeDialogs.toList()
        activeDialogs.clear()
        activeLocationDialog = null
        for (dialog in snapshot) {
            runCatching {
                if (dialog.isShowing) dialog.dismiss()
            }
        }
    }

    private fun openRenameDialog(app: AppRepository.InstalledApp) {
        if (isFinishing || isDestroyed) return
        trackDialog(
            RenameDialog.show(
                context = this,
                originalLabel = app.label,
                currentCustomLabel = prefs.customLabel(app.key),
                palette = wallpaperTheme.palette,
                onDismiss = ::untrackDialog,
            ) { newName ->
                prefs.setCustomLabel(app.key, newName, app.label)
                rebuildLists()
                searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
                if (settingsSheet.isOpen) refreshSettingsSheet()
            },
        )
    }

    private fun openWeatherModal() {
        if (isFinishing || isDestroyed) return
        val snap = weatherRepository.weather.value
        if (snap != null) {
            trackDialog(
                WeatherDialog.showDetails(
                    context = this,
                    snapshot = snap,
                    useFahrenheit = prefs.useFahrenheit(),
                    palette = wallpaperTheme.palette,
                    onRefresh = { weatherRepository.refreshIfStale(force = true) },
                    onChangeLocation = ::openWeatherLocationPicker,
                    onDismiss = ::untrackDialog,
                ),
            )
        } else {
            openWeatherLocationPicker()
        }
    }

    private fun openWeatherLocationPicker() {
        if (isFinishing || isDestroyed) return
        val currentCity = prefs.weatherLocation()?.cityName
            ?: weatherRepository.weather.value?.cityName
        activeLocationDialog?.takeIf { it.isShowing }?.dismiss()
        activeLocationDialog = trackDialog(
            WeatherDialog.showLocationPicker(
                context = this,
                currentCity = currentCity,
                palette = wallpaperTheme.palette,
                coroutineScope = lifecycleScope,
                onUseGps = {
                    if (weatherRepository.hasLocationPermission()) {
                        weatherRepository.useDeviceLocation()
                    } else {
                        locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        Result.failure(SecurityException("Requesting coarse location"))
                    }
                },
                onSaveCity = { query -> weatherRepository.setManualCity(query) },
                onDismiss = ::untrackDialog,
            ),
        )
    }

    private fun currentWeatherLocationLabel(): String {
        val loc = prefs.weatherLocation()
        return when {
            loc != null && loc.isManual -> loc.cityName
            loc != null -> "${loc.cityName} (${getString(R.string.settings_weather_location_auto)})"
            weatherRepository.hasLocationPermission() -> getString(R.string.settings_weather_location_auto)
            else -> getString(R.string.settings_weather_location_unset)
        }
    }

    private fun buildSettingsState(): SettingsSheetView.SettingsState {
        val is24 = prefs.clock24Hour() ?: android.text.format.DateFormat.is24HourFormat(this)
        val clockFontLabel = LauncherFonts.labelFor(this, prefs.clockFontId())
        val styleName = getString(
            if (homeLayoutCache.clockStyle == ClockStyle.STACKED) R.string.clock_style_stacked else R.string.clock_style_inline,
        )
        return SettingsSheetView.SettingsState(
            apps = allApps,
            favoriteKeys = prefs.favorites().toSet(),
            customLabels = customLabelsCache,
            hiddenKeys = prefs.hidden(),
            hideFavoriteLabels = prefs.hideFavoriteLabels(),
            clockStyleSummary = "$clockFontLabel · $styleName",
            appFontLabel = LauncherFonts.labelFor(this, prefs.appFontId()),
            iconSizeDp = homeLayoutCache.iconSizeDp,
            use24Hour = is24,
            showWeather = prefs.showWeather(),
            weatherLocationLabel = currentWeatherLocationLabel(),
            useFahrenheit = prefs.useFahrenheit(),
            showMediaPlayer = BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.showMediaPlayer(),
            hasMediaAccess = BuildConfig.ENABLE_RESTRICTED_SERVICES && mediaRepository.isAccessGranted(),
            doubleTapToLock = BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.doubleTapToLock(),
            swipeDownStatusBar = BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.swipeDownStatusBar(),
            hasAccessibilityAccess = BuildConfig.ENABLE_RESTRICTED_SERVICES && LauncherAccessibilityService.isEnabled(this),
            palette = wallpaperTheme.palette,
            showCalendarAgenda = prefs.showCalendarAgenda(),
            hasCalendarAccess = calendarRepository.hasCalendarPermission(),
            iconStyleSummary = formatIconStyleSummary(prefs.iconStyle()),
            appVersionLabel = BuildConfig.VERSION_NAME,
        )
    }

    private fun formatIconStyleSummary(style: IconStyleConfig): String {
        val base = iconPackManager.labelFor(style.iconPackPackage)?.takeIf { it.isNotBlank() }
            ?: iconShapeLabel(style.shape)
        return if (style.themedIcons) "$base · Themed" else base
    }

    private fun iconShapeLabel(shape: IconShape): String = getString(
        when (shape) {
            IconShape.SYSTEM -> R.string.icon_shape_system
            IconShape.CIRCLE -> R.string.icon_shape_circle
            IconShape.SQUIRCLE -> R.string.icon_shape_squircle
            IconShape.ROUNDED_SQUARE -> R.string.icon_shape_rounded
            IconShape.TEARDROP -> R.string.icon_shape_teardrop
        },
    )

    private fun openSettings() {
        settingsSheet.open(buildSettingsState())
    }

    private fun openWidgetMenu() {
        openWorkspaceOverview(focusKey = HOME_PAGE_KEY, tapOrigin = null)
    }

    private fun openWorkspaceOverview(focusKey: String, tapOrigin: Triple<String, Float, Float>?) {
        if (::searchOverlay.isInitialized && searchOverlay.isOpen) {
            setMode(SurfaceMode.HOME, scrollToTop = false)
        }
        finishActiveWidgetResize()
        activeSpacePageView()?.exitEditMode(commit = true)
        if (moveWidgetOverlay.isOpen) moveWidgetOverlay.dismiss()
        if (widgetMenu.isOpen) widgetMenu.dismiss()
        overviewTapOrigin = tapOrigin
        workspaceOverview.open(captureOverviewPages(), focusKey, wallpaperTheme.palette)
    }

    private fun refreshOverviewIfOpen(focusKey: String?) {
        if (::workspaceOverview.isInitialized && workspaceOverview.isOpen) {
            workspaceOverview.refreshPages(captureOverviewPages(), focusKey, wallpaperTheme.palette)
        }
    }

    private fun captureOverviewPages(): List<WorkspaceOverviewView.OverviewPage> {
        val pagesById = prefs.spacePages().associateBy { it.id }
        return spacePageIdsInOrder.map { key ->
            if (key == HOME_PAGE_KEY) {
                WorkspaceOverviewView.OverviewPage(
                    key = HOME_PAGE_KEY,
                    isHome = true,
                    title = getString(R.string.overview_home_label),
                    spaceConfig = null,
                    preview = capturePageSnapshot(homePageContainer),
                )
            } else {
                val cfg = pagesById[key]
                val title = getString(
                    if (cfg?.side == SpaceSide.LEFT) R.string.space_title_left else R.string.space_title_right,
                )
                WorkspaceOverviewView.OverviewPage(
                    key = key,
                    isHome = false,
                    title = title,
                    spaceConfig = cfg,
                    preview = spaceViews[key]?.let(::capturePageSnapshot),
                )
            }
        }
    }

    private fun capturePageSnapshot(view: View): Bitmap? {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return null
        val scale = 0.36f
        val bw = (w * scale).roundToInt().coerceAtLeast(1)
        val bh = (h * scale).roundToInt().coerceAtLeast(1)
        return runCatching {
            Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                canvas.scale(scale, scale)
                view.draw(canvas)
            }
        }.getOrNull()
    }

    private fun reorderWorkspacePages(orderedPageKeys: List<String>) {
        val homeIdx = orderedPageKeys.indexOf(HOME_PAGE_KEY)
        if (homeIdx < 0) return
        val byId = prefs.spacePages().associateBy { it.id }
        val reordered = ArrayList<SpacePageConfig>()
        orderedPageKeys.forEachIndexed { idx, key ->
            if (key == HOME_PAGE_KEY) return@forEachIndexed
            val existing = byId[key] ?: return@forEachIndexed
            val side = if (idx < homeIdx) SpaceSide.LEFT else SpaceSide.RIGHT
            reordered.add(existing.copy(side = side))
        }
        if (reordered.size != byId.size) return
        prefs.setSpacePages(reordered)
        rebuildWorkspacePages()
    }

    private val overviewCallbacks = object : WorkspaceOverviewView.Callbacks {
        override fun onSelectPage(pageKey: String) {
            val idx = spacePageIdsInOrder.indexOf(pageKey)
            if (idx >= 0) {
                workspacePager.scrollToPage(idx, smooth = true)
            }
        }

        override fun onPagesReordered(orderedPageKeys: List<String>) {
            reorderWorkspacePages(orderedPageKeys)
        }

        override fun onAddSpace(side: SpaceSide) {
            val created = prefs.addSpacePage(side)
            rebuildWorkspacePages()
            refreshOverviewIfOpen(focusKey = created.id)
        }

        override fun onRemoveSpace(spaceId: String) {
            confirmRemoveSpace(spaceId, refreshOverview = true)
        }

        override fun onOpenMoveWidget() = openMoveWidget()

        override fun onOpenSettings() = openSettings()

        override fun onChangeWallpaper() = openWallpaperPicker()

        override fun onAddHomeWidget() = openWidgetPicker(HomeWidgetController.WidgetTarget.Home)

        override fun onSpaceAddApp(spaceId: String) {
            val origin = overviewTapOrigin?.takeIf { it.first == spaceId }
            val tx = origin?.second ?: 0.5f
            val ty = origin?.third ?: 0.35f
            openAppPicker(spaceId, tx, ty)
        }

        override fun onSpaceAddWidget(spaceId: String) {
            val origin = overviewTapOrigin?.takeIf { it.first == spaceId }
            val tx = origin?.second ?: 0.5f
            val ty = origin?.third ?: 0.4f
            openWidgetPicker(HomeWidgetController.WidgetTarget.Space(spaceId, tx, ty))
        }

        override fun onSpaceToggleMode(spaceId: String) {
            toggleSpacePlacementMode(spaceId)
            refreshOverviewIfOpen(focusKey = spaceId)
        }

        override fun onSpaceConfigureGrid(spaceId: String) {
            openSpaceGridDialog(spaceId)
        }

        override fun onOverviewOpenChanged(open: Boolean) {
            if (!open && currentMode == SurfaceMode.SEARCH) return
            workspacePager.animate().cancel()
            val targetAlpha = if (open) 0f else 1f
            workspacePager.animate()
                .alpha(targetAlpha)
                .setDuration(if (open) 160L else 180L)
                .start()
        }

        override fun onDismissed(focusedPageKey: String?) {
            if (focusedPageKey != null) {
                val idx = spacePageIdsInOrder.indexOf(focusedPageKey)
                if (idx >= 0) {
                    workspacePager.scrollToPage(idx, smooth = true)
                }
            }
        }
    }

    private fun openCustomWidgetMenu(item: CustomWidgetItem) {
        val widgets = prefs.customWidgets()
        val idx = widgets.indexOfFirst { it.appWidgetId == item.appWidgetId }
        val latest = if (idx >= 0) widgets[idx] else item
        widgetMenu.showForCustomWidget(
            item = latest,
            canMoveUp = idx > 0,
            canMoveDown = idx >= 0 && idx < widgets.lastIndex,
            palette = wallpaperTheme.palette,
        )
    }

    private fun openWidgetPicker(
        target: HomeWidgetController.WidgetTarget = HomeWidgetController.WidgetTarget.Home,
    ) {
        widgetController.pendingWidgetTarget = target
        if (::searchOverlay.isInitialized && searchOverlay.isOpen) {
            setMode(SurfaceMode.HOME, scrollToTop = false)
        }
        finishActiveWidgetResize()
        activeSpacePageView()?.exitEditMode(commit = true)
        if (moveWidgetOverlay.isOpen) moveWidgetOverlay.dismiss()
        widgetPickerSheet.open(wallpaperTheme.palette)
    }

    private fun activeSpacePageView(): SpacePageView? {
        if (!::workspacePager.isInitialized) return null
        val pageId = spacePageIdsInOrder.getOrNull(workspacePager.currentPageIndex) ?: return null
        return spaceViews[pageId]
    }

    private fun rebuildWorkspacePages(focusSpaceId: String? = null) {
        if (!::workspacePager.isInitialized) return
        val stored = prefs.spacePages()
        var pruned = false
        val validPages = stored.map { page ->
            val (kept, dropped) = page.items.partition { item ->
                item !is SpaceItem.Widget || widgetHostManager.providerInfo(item.appWidgetId) != null
            }
            if (dropped.isNotEmpty()) {
                pruned = true
                dropped.filterIsInstance<SpaceItem.Widget>().forEach {
                    widgetHostManager.deleteAppWidgetId(it.appWidgetId)
                }
                page.copy(items = kept)
            } else {
                page
            }
        }
        if (pruned) {
            prefs.setSpacePages(validPages)
        }

        val leftPages = validPages.filter { it.side == SpaceSide.LEFT }
        val rightPages = validPages.filter { it.side == SpaceSide.RIGHT }
        val activeIds = validPages.mapTo(HashSet()) { it.id }
        spaceViews.keys.filterNot { it in activeIds }.forEach { spaceViews.remove(it) }

        val prevCurrentKey = spacePageIdsInOrder.getOrNull(workspacePager.currentPageIndex)
        val views = ArrayList<View>(validPages.size + 1)
        val keys = ArrayList<String>(validPages.size + 1)

        for (page in leftPages) {
            views.add(obtainSpaceView(page))
            keys.add(page.id)
        }
        val newHomeIdx = views.size
        views.add(homePageContainer)
        keys.add(HOME_PAGE_KEY)
        for (page in rightPages) {
            views.add(obtainSpaceView(page))
            keys.add(page.id)
        }

        val stayIdx = when {
            prevCurrentKey == null -> newHomeIdx
            prevCurrentKey == HOME_PAGE_KEY -> newHomeIdx
            else -> keys.indexOf(prevCurrentKey).takeIf { it >= 0 } ?: newHomeIdx
        }

        homePageIndex = newHomeIdx
        spacePageIdsInOrder = keys
        workspacePager.setPages(views, homeIndex = newHomeIdx, targetPageIndex = stayIdx)

        if (focusSpaceId != null) {
            val focusIdx = keys.indexOf(focusSpaceId)
            if (focusIdx >= 0) {
                workspacePager.post { workspacePager.scrollToPage(focusIdx, smooth = true) }
            }
        }
    }

    private fun obtainSpaceView(page: SpacePageConfig): SpacePageView {
        val existing = spaceViews[page.id]
        if (existing != null) {
            existing.updateConfig(page)
            return existing
        }
        return SpacePageView(
            context = this,
            config = page,
            iconLoader = iconLoader,
            widgetHostManager = widgetHostManager,
            isDoubleTapLockEnabled = { BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.doubleTapToLock() },
            callbacks = spaceCallbacks,
        ).apply {
            updateInsets(topBarInset, bottomBarInset)
            applyPalette(wallpaperTheme.palette)
            applyAppTypeface(appTypefaceCache)
            applyAppIconSizeDp(homeLayoutCache.iconSizeDp)
            updateApps(allApps)
            spaceViews[page.id] = this
        }
    }

    private fun addSpace(side: SpaceSide) {
        if (currentMode != SurfaceMode.HOME || (::searchOverlay.isInitialized && searchOverlay.isOpen)) {
            setMode(SurfaceMode.HOME, scrollToTop = true)
        }
        val page = prefs.addSpacePage(side)
        rebuildWorkspacePages(focusSpaceId = page.id)
    }

    private fun openSpaceMenu(spaceId: String, tapXFrac: Float, tapYFrac: Float) {
        openWorkspaceOverview(
            focusKey = spaceId,
            tapOrigin = Triple(spaceId, tapXFrac, tapYFrac),
        )
    }

    private fun openSpaceItemMenu(spaceId: String, item: SpaceItem) {
        val title = when (item) {
            is SpaceItem.AppIcon -> appsByKey[item.appKey]?.label ?: item.appKey
            is SpaceItem.Widget -> item.label.ifBlank { getString(R.string.widget_menu_item_title) }
        }
        widgetMenu.showForSpaceItem(spaceId, item, title, wallpaperTheme.palette)
    }

    private fun openAppPicker(spaceId: String, tapXFrac: Float, tapYFrac: Float) {
        activeSpacePageView()?.exitEditMode(commit = true)
        pendingAppTarget = Triple(spaceId, tapXFrac, tapYFrac)
        val visibleApps = allApps.filter { it.key !in prefs.hidden() }
        appPickerSheet.open(visibleApps, wallpaperTheme.palette)
    }

    private fun handleAppSelectedForSpace(app: AppRepository.InstalledApp) {
        val target = pendingAppTarget
        pendingAppTarget = null
        appPickerSheet.dismiss()
        if (target == null) return
        val (spaceId, tapXFrac, tapYFrac) = target
        val page = prefs.spacePages().firstOrNull { it.id == spaceId } ?: return

        val cols = page.gridCols
        val rows = page.gridRows
        val wFrac = 1f / cols.toFloat()
        val hFrac = 1f / rows.toFloat()
        val rect = if (page.placementMode == PlacementMode.SNAP_GRID) {
            val targetCol = (tapXFrac * cols).toInt().coerceIn(0, cols - 1)
            val targetRow = (tapYFrac * rows).toInt().coerceIn(0, rows - 1)
            val (col, row) = SpacePageConfig.findNearestOpenCell(
                targetCol = targetCol,
                targetRow = targetRow,
                spanCols = 1,
                spanRows = 1,
                cols = cols,
                rows = rows,
                occupiedItems = page.items,
            )
            android.graphics.RectF(
                col / cols.toFloat(),
                row / rows.toFloat(),
                (col + 1) / cols.toFloat(),
                (row + 1) / rows.toFloat(),
            )
        } else {
            SpacePageConfig.clampFreeformRect(
                xFrac = tapXFrac - wFrac / 2f,
                yFrac = tapYFrac - hFrac / 2f,
                wFrac = wFrac,
                hFrac = hFrac,
            )
        }

        val iconItem = SpaceItem.AppIcon(
            id = "icon_${UUID.randomUUID().toString().take(8)}",
            appKey = app.key,
            xFrac = rect.left,
            yFrac = rect.top,
            wFrac = rect.width(),
            hFrac = rect.height(),
            showLabel = !prefs.hideFavoriteLabels(),
        )
        val updated = page.copy(items = page.items + iconItem)
        prefs.updateSpacePage(updated)
        spaceViews[page.id]?.updateConfig(updated)
    }

    private fun updateSpaceItem(spaceId: String, updatedItem: SpaceItem) {
        val page = prefs.spacePages().firstOrNull { it.id == spaceId } ?: return
        val updated = page.copy(
            items = page.items.map { if (it.id == updatedItem.id) updatedItem else it },
        )
        prefs.updateSpacePage(updated)
        spaceViews[page.id]?.updateConfig(updated)
    }

    private fun removeSpaceItem(spaceId: String, item: SpaceItem) {
        val page = prefs.spacePages().firstOrNull { it.id == spaceId } ?: return
        if (item is SpaceItem.Widget) {
            widgetHostManager.deleteAppWidgetId(item.appWidgetId)
        }
        val updated = page.copy(items = page.items.filterNot { it.id == item.id })
        prefs.updateSpacePage(updated)
        spaceViews[page.id]?.updateConfig(updated)
    }

    private fun toggleSpacePlacementMode(spaceId: String) {
        val page = prefs.spacePages().firstOrNull { it.id == spaceId } ?: return
        val nextMode = if (page.placementMode == PlacementMode.SNAP_GRID) {
            PlacementMode.FREEFORM
        } else {
            PlacementMode.SNAP_GRID
        }
        val snappedItems = if (nextMode == PlacementMode.SNAP_GRID) {
            page.items.map { item ->
                val rect = SpacePageConfig.snapRect(
                    item.xFrac,
                    item.yFrac,
                    item.wFrac,
                    item.hFrac,
                    page.gridCols,
                    page.gridRows,
                )
                item.withBounds(rect.left, rect.top, rect.width(), rect.height())
            }
        } else {
            page.items
        }
        val updated = page.copy(placementMode = nextMode, items = snappedItems)
        prefs.updateSpacePage(updated)
        spaceViews[page.id]?.updateConfig(updated)
    }

    private fun openSpaceGridDialog(spaceId: String) {
        if (isFinishing || isDestroyed) return
        val page = prefs.spacePages().firstOrNull { it.id == spaceId } ?: return
        trackDialog(
            SpaceGridDialog.show(
                context = this,
                currentCols = page.gridCols,
                currentRows = page.gridRows,
                palette = wallpaperTheme.palette,
                onDismiss = ::untrackDialog,
            ) { cols, rows ->
                applySpaceGridSize(spaceId, cols, rows)
            },
        )
    }

    private fun applySpaceGridSize(spaceId: String, cols: Int, rows: Int) {
        val page = prefs.spacePages().firstOrNull { it.id == spaceId } ?: return
        val safeCols = cols.coerceIn(SpacePageConfig.MIN_GRID_COLS, SpacePageConfig.MAX_GRID_COLS)
        val safeRows = rows.coerceIn(SpacePageConfig.MIN_GRID_ROWS, SpacePageConfig.MAX_GRID_ROWS)
        val snappedItems = page.items.map { item ->
            val rect = SpacePageConfig.snapRect(
                item.xFrac,
                item.yFrac,
                item.wFrac,
                item.hFrac,
                safeCols,
                safeRows,
            )
            item.withBounds(rect.left, rect.top, rect.width(), rect.height())
        }
        val updated = page.copy(gridCols = safeCols, gridRows = safeRows, items = snappedItems)
        prefs.updateSpacePage(updated)
        spaceViews[page.id]?.updateConfig(updated)
        refreshOverviewIfOpen(focusKey = page.id)
    }

    private fun confirmRemoveSpace(spaceId: String, refreshOverview: Boolean) {
        if (isFinishing || isDestroyed) return
        trackDialog(
            ConfirmDialog.show(
                context = this,
                title = getString(R.string.confirm_remove_space_title),
                message = getString(R.string.confirm_remove_space_message),
                confirmLabel = getString(R.string.confirm_remove_space_action),
                cancelLabel = getString(R.string.action_cancel),
                danger = true,
                palette = wallpaperTheme.palette,
                onConfirm = {
                    removeSpace(spaceId)
                    if (refreshOverview) {
                        refreshOverviewIfOpen(focusKey = HOME_PAGE_KEY)
                    }
                },
                onDismiss = ::untrackDialog,
            ),
        )
    }

    private fun removeSpace(spaceId: String) {
        val page = prefs.spacePages().firstOrNull { it.id == spaceId }
        page?.items?.filterIsInstance<SpaceItem.Widget>()?.forEach {
            widgetHostManager.deleteAppWidgetId(it.appWidgetId)
        }
        prefs.removeSpacePage(spaceId)
        spaceViews.remove(spaceId)
        rebuildWorkspacePages()
    }

    private fun toggleSpaceItemLabel(spaceId: String, item: SpaceItem.AppIcon) {
        updateSpaceItem(spaceId, item.copy(showLabel = !item.showLabel))
    }

    private fun openAppInfoByKey(appKey: String) {
        val pkg = appsByKey[appKey]?.component?.packageName
            ?: appKey.removePrefix("a:").substringBefore('/').takeIf { it.isNotBlank() }
            ?: return
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$pkg"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    private val spaceCallbacks = object : SpacePageView.Callbacks {
        override fun onEmptySpaceLongPress(spaceId: String, tapXFrac: Float, tapYFrac: Float) {
            openSpaceMenu(spaceId, tapXFrac, tapYFrac)
        }

        override fun onSpaceItemLongPress(spaceId: String, item: SpaceItem) {
            openSpaceItemMenu(spaceId, item)
        }

        override fun onItemUpdated(spaceId: String, item: SpaceItem) {
            updateSpaceItem(spaceId, item)
        }

        override fun onRemoveItem(spaceId: String, item: SpaceItem) {
            removeSpaceItem(spaceId, item)
        }

        override fun onTogglePlacementMode(spaceId: String) {
            toggleSpacePlacementMode(spaceId)
        }

        override fun onAppClick(app: AppRepository.InstalledApp, source: View) {
            launchApp(app, source)
        }

        override fun onDoubleTapEmptySpace() {
            lockScreen()
        }
    }

    private fun openWidgetResize(item: CustomWidgetItem) {
        if (currentMode != SurfaceMode.HOME) {
            setMode(SurfaceMode.HOME, scrollToTop = true)
        }
        val current = prefs.customWidgets().firstOrNull { it.appWidgetId == item.appWidgetId } ?: item
        widgetResizeBar.show(current, wallpaperTheme.palette)
    }

    private fun finishActiveWidgetResize() {
        if (!widgetResizeBar.isOpen) return
        widgetResizeBar.commitAndDismiss()
    }

    private fun moveCustomWidget(item: CustomWidgetItem, delta: Int) {
        if (prefs.moveCustomWidget(item.appWidgetId, delta)) {
            rebuildLists()
        }
    }

    private fun removeCustomWidget(item: CustomWidgetItem) {
        if (widgetResizeBar.isOpen) widgetResizeBar.dismiss()
        prefs.removeCustomWidget(item.appWidgetId)
        widgetHostManager.deleteAppWidgetId(item.appWidgetId)
        rebuildLists()
    }

    private fun openMoveWidget() {
        if (currentMode != SurfaceMode.HOME || (::searchOverlay.isInitialized && searchOverlay.isOpen)) {
            setMode(SurfaceMode.HOME, scrollToTop = true)
        } else {
            layoutManager.scrollToPositionWithOffset(0, 0)
            wave.hideImmediately()
        }
        list.post {
            val clockContentH = homeAdapter.clockContentHeightPx(list)
            moveWidgetOverlay.open(
                config = homeLayoutCache,
                hasMedia = lastMediaVisible,
                clockContentHeightPx = clockContentH,
                palette = wallpaperTheme.palette,
            )
        }
    }

    private fun repositionMoveHandles() {
        if (!::moveWidgetOverlay.isInitialized || !moveWidgetOverlay.isOpen) return
        val topPadPx = dp(homeLayoutCache.effectiveTopPaddingDp(lastMediaVisible))
        val clockContentH = homeAdapter.clockContentHeightPx(list)
        val gapPx = dp(homeLayoutCache.widgetBottomGapDp)
        val marginPx = dp(homeLayoutCache.horizontalMarginDp)
        moveWidgetOverlay.repositionHandles(topPadPx, clockContentH, gapPx, marginPx)
    }

    private val moveWidgetCallbacks = object : MoveWidgetOverlayView.Callbacks {
        override fun onTopPaddingChanged(topPaddingDp: Int?, liveOnly: Boolean) {
            homeLayoutCache = homeLayoutCache.copy(topPaddingDp = topPaddingDp).sanitized()
            if (!liveOnly) {
                prefs.setHomeLayout(homeLayoutCache)
            }
            homeAdapter.updateLiveTopPaddingPx(list, dp(homeLayoutCache.effectiveTopPaddingDp(lastMediaVisible)))
            repositionMoveHandles()
            list.post { repositionMoveHandles() }
        }

        override fun onWidgetGapChanged(widgetGapDp: Int, liveOnly: Boolean) {
            homeLayoutCache = homeLayoutCache.copy(widgetBottomGapDp = widgetGapDp).sanitized()
            if (!liveOnly) {
                prefs.setHomeLayout(homeLayoutCache)
            }
            homeAdapter.updateLiveWidgetGapPx(list, dp(homeLayoutCache.widgetBottomGapDp))
            repositionMoveHandles()
            list.post { repositionMoveHandles() }
        }

        override fun onLayoutChanged(config: HomeLayoutConfig, liveOnly: Boolean) {
            homeLayoutCache = config.sanitized()
            if (!liveOnly) {
                prefs.setHomeLayout(homeLayoutCache)
            }
            applyListPadding()
            refreshAppIconSizes()
            list.post { repositionMoveHandles() }
        }

        override fun onOpenClockStyle() = openClockStyle()

        override fun onOpenAppFont() = openAppFont()

        override fun onResetAll() {
            homeLayoutCache = HomeLayoutConfig()
            prefs.setHomeLayout(homeLayoutCache)
            applyListPadding()
            refreshAppIconSizes()
            list.post { repositionMoveHandles() }
        }

        override fun onDismissed() {
            prefs.setHomeLayout(homeLayoutCache)
            homeAdapter.notifyDataSetChanged()
            wave.hideImmediately()
        }
    }

    private fun refreshSettingsSheet() {
        settingsSheet.removeCallbacks(pendingSettingsRefresh)
        settingsSheet.refresh(buildSettingsState())
    }

    private fun scheduleSettingsRefresh(delayMs: Long = 200L) {
        settingsSheet.removeCallbacks(pendingSettingsRefresh)
        settingsSheet.postDelayed(pendingSettingsRefresh, delayMs)
    }

    private fun lockScreen() {
        if (!BuildConfig.ENABLE_RESTRICTED_SERVICES) return
        if (!LauncherAccessibilityService.lockScreen()) {
            openAccessibilitySettingsWithHint()
        }
    }

    private fun openStatusBar() {
        if (!BuildConfig.ENABLE_RESTRICTED_SERVICES) return
        if (!LauncherAccessibilityService.expandStatusBar(this)) {
            openAccessibilitySettingsWithHint()
        }
    }

    private fun openAccessibilitySettingsWithHint() {
        if (isFinishing || isDestroyed) return
        trackDialog(
            ConfirmDialog.show(
                context = this,
                title = getString(R.string.a11y_disclosure_title),
                message = getString(R.string.a11y_disclosure_message),
                confirmLabel = getString(R.string.a11y_disclosure_continue),
                cancelLabel = getString(R.string.action_cancel),
                danger = false,
                palette = wallpaperTheme.palette,
                onConfirm = ::openAccessibilitySettings,
                onDismiss = ::untrackDialog,
            ),
        )
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun requestDefaultHome() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (roleManager != null &&
                roleManager.isRoleAvailable(RoleManager.ROLE_HOME) &&
                !roleManager.isRoleHeld(RoleManager.ROLE_HOME)
            ) {
                val launched = runCatching {
                    defaultHomeRoleLauncher.launch(
                        roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME),
                    )
                    true
                }.getOrDefault(false)
                if (launched) return
            }
        }
        runCatching {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun launchExportBackup() {
        val launched = runCatching {
            exportBackupLauncher.launch(DEFAULT_BACKUP_FILENAME)
            true
        }.getOrDefault(false)
        if (!launched) {
            Toast.makeText(this, R.string.backup_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchImportBackup() {
        val launched = runCatching {
            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            true
        }.getOrDefault(false)
        if (!launched) {
            Toast.makeText(this, R.string.backup_import_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun performExportBackup(uri: Uri) {
        backupIoJob?.cancel()
        backupIoJob = lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val json = LauncherBackupCodec.exportJson(prefs)
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Output stream unavailable")
                    true
                }.getOrDefault(false)
            }
            if (isFinishing || isDestroyed) return@launch
            Toast.makeText(
                this@HomeActivity,
                if (ok) R.string.backup_export_success else R.string.backup_export_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun performImportBackup(uri: Uri) {
        backupIoJob?.cancel()
        backupIoJob = lifecycleScope.launch {
            val result: Result<BackupImportResult> = withContext(Dispatchers.IO) {
                val raw = readUtf8Bounded(uri, MAX_BACKUP_BYTES)
                    ?: return@withContext Result.failure<BackupImportResult>(
                        IllegalArgumentException("Backup file unreadable or too large"),
                    )
                LauncherBackupCodec.importJson(raw, prefs)
            }
            if (isFinishing || isDestroyed) return@launch
            val imported = result.getOrNull()
            if (imported != null) {
                homeLayoutCache = prefs.homeLayout()
                iconLoader.invalidateAll()
                applyListPadding()
                refreshTypography()
                refreshAppIconSizes()
                spaceViews.clear()
                rebuildWorkspacePages()
                rebuildLists()
                searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
                if (prefs.showCalendarAgenda()) calendarRepository.refresh() else calendarRepository.clear()
                if (prefs.showWeather()) weatherRepository.refreshIfStale()
                if (BuildConfig.ENABLE_RESTRICTED_SERVICES) {
                    if (prefs.showMediaPlayer()) mediaRepository.start() else mediaRepository.stop()
                }
                if (::settingsSheet.isInitialized && settingsSheet.isOpen) refreshSettingsSheet()
                Toast.makeText(
                    this@HomeActivity,
                    getString(
                        R.string.backup_import_success_fmt,
                        imported.favoritesCount,
                        imported.spacesCount,
                        imported.foldersCount,
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                Toast.makeText(this@HomeActivity, R.string.backup_import_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun readUtf8Bounded(uri: Uri, maxBytes: Int): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return@use null
                buffer.write(chunk, 0, read)
            }
            String(buffer.toByteArray(), Charsets.UTF_8)
        }
    }.getOrNull()

    private val onboardingCallbacks = object : OnboardingSheetView.Callbacks {
        override fun onRequestDefaultHome() {
            requestDefaultHome()
        }

        override fun onComplete(selectedFavoriteKeys: List<String>) {
            prefs.setFavorites(selectedFavoriteKeys)
            prefs.setOnboardingCompleted(true)
            rebuildLists()
            if (::settingsSheet.isInitialized && settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onSkip() {
            prefs.setOnboardingCompleted(true)
        }
    }

    private val settingsCallbacks = object : SettingsSheetView.Callbacks {
        override fun onSetDefaultHome() {
            requestDefaultHome()
        }

        override fun onOpenSearch() {
            settingsSheet.dismiss()
            openSearch()
        }

        override fun onChangeWallpaper() {
            settingsSheet.dismiss()
            openWallpaperPicker()
        }

        override fun onOpenMoveWidget() {
            settingsSheet.dismiss()
            openMoveWidget()
        }

        override fun onOpenClockStyle() {
            settingsSheet.dismiss()
            openClockStyle()
        }

        override fun onOpenAppFont() {
            settingsSheet.dismiss()
            openAppFont()
        }

        override fun onIconSizeChanged(sizeDp: Int, liveOnly: Boolean) {
            homeLayoutCache = homeLayoutCache.copy(iconSizeDp = sizeDp).sanitized()
            if (!liveOnly) {
                prefs.setHomeLayout(homeLayoutCache)
            }
            refreshAppIconSizes()
        }

        override fun onOpenIconStyle() {
            settingsSheet.dismiss()
            openIconStyle()
        }

        override fun onOpenAddWidget() {
            settingsSheet.dismiss()
            openWidgetPicker(HomeWidgetController.WidgetTarget.Home)
        }

        override fun onAddSpace(side: SpaceSide) {
            settingsSheet.dismiss()
            addSpace(side)
        }

        override fun onToggleHideFavoriteLabels(hide: Boolean) {
            prefs.setHideFavoriteLabels(hide)
            homeAdapter.notifyDataSetChanged()
        }

        override fun onClock24HourChanged(use24Hour: Boolean) {
            prefs.setClock24Hour(use24Hour)
            homeAdapter.refreshClock()
        }

        override fun onToggleShowWeather(show: Boolean) {
            prefs.setShowWeather(show)
            if (show) weatherRepository.refreshIfStale()
            homeAdapter.refreshClock()
            scheduleSettingsRefresh()
        }

        override fun onConfigureWeatherLocation() {
            openWeatherLocationPicker()
        }

        override fun onToggleFahrenheit(fahrenheit: Boolean) {
            prefs.setUseFahrenheit(fahrenheit)
            homeAdapter.refreshClock()
        }

        override fun onToggleShowCalendarAgenda(show: Boolean) {
            prefs.setShowCalendarAgenda(show)
            if (show) {
                if (calendarRepository.hasCalendarPermission()) {
                    calendarRepository.refresh()
                } else {
                    calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                }
            } else {
                calendarRepository.clear()
            }
            homeAdapter.refreshClock()
            scheduleSettingsRefresh()
        }

        override fun onGrantCalendarAccess() {
            calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
        }

        override fun onToggleShowMediaPlayer(show: Boolean) {
            if (!BuildConfig.ENABLE_RESTRICTED_SERVICES) return
            prefs.setShowMediaPlayer(show)
            if (show) {
                mediaRepository.start()
            } else {
                mediaRepository.stop()
            }
            rebuildLists()
            if (!mediaRepository.isAccessGranted()) {
                scheduleSettingsRefresh()
            }
        }

        override fun onGrantMediaAccess() {
            if (!BuildConfig.ENABLE_RESTRICTED_SERVICES) return
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }

        override fun onToggleDoubleTapLock(enabled: Boolean) {
            val hasAccessibility = LauncherAccessibilityService.isEnabled(this@HomeActivity)
            val hadGrantRow = (prefs.doubleTapToLock() || prefs.swipeDownStatusBar()) && !hasAccessibility
            prefs.setDoubleTapToLock(enabled)
            val hasGrantRow = (enabled || prefs.swipeDownStatusBar()) && !hasAccessibility
            if (hadGrantRow != hasGrantRow) {
                scheduleSettingsRefresh()
            }
        }

        override fun onToggleSwipeDownStatusBar(enabled: Boolean) {
            val hasAccessibility = LauncherAccessibilityService.isEnabled(this@HomeActivity)
            val hadGrantRow = (prefs.doubleTapToLock() || prefs.swipeDownStatusBar()) && !hasAccessibility
            prefs.setSwipeDownStatusBar(enabled)
            val hasGrantRow = (prefs.doubleTapToLock() || enabled) && !hasAccessibility
            if (hadGrantRow != hasGrantRow) {
                scheduleSettingsRefresh()
            }
        }

        override fun onOpenAccessibilitySettings() {
            openAccessibilitySettingsWithHint()
        }

        override fun onToggleFavorite(app: AppRepository.InstalledApp) {
            prefs.toggleFavorite(app.key)
            rebuildLists()
            refreshSettingsSheet()
        }

        override fun onRenameFavorite(app: AppRepository.InstalledApp) {
            openRenameDialog(app)
        }

        override fun onToggleHidden(app: AppRepository.InstalledApp) {
            prefs.toggleHidden(app.key)
            rebuildLists()
            searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
            refreshSettingsSheet()
        }

        override fun onExportBackup() {
            launchExportBackup()
        }

        override fun onImportBackup() {
            launchImportBackup()
        }

        override fun onCheckForUpdates() {
            if (isFinishing || isDestroyed) return
            var updateDialog: Dialog? = null
            updateDialog = trackDialog(
                UpdateDialog.show(
                    context = this@HomeActivity,
                    scope = lifecycleScope,
                    updateRepository = updateRepository,
                    palette = wallpaperTheme.palette,
                    onLaunchIntent = { intent -> runCatching { startActivity(intent) } },
                    onDismiss = { updateDialog?.let(::untrackDialog) },
                ),
            )
        }

        override fun onResetDefaults() {
            if (isFinishing || isDestroyed) return
            trackDialog(
                ConfirmDialog.show(
                    context = this@HomeActivity,
                    title = getString(R.string.confirm_reset_title),
                    message = getString(R.string.confirm_reset_message),
                    confirmLabel = getString(R.string.confirm_reset_action),
                    cancelLabel = getString(R.string.action_cancel),
                    danger = true,
                    palette = wallpaperTheme.palette,
                    onConfirm = ::performResetDefaults,
                    onDismiss = ::untrackDialog,
                ),
            )
        }

        override fun onDismissed() {
            settingsSheet.removeCallbacks(pendingSettingsRefresh)
        }
    }

    private fun performResetDefaults() {
        prefs.customWidgets().forEach { widgetHostManager.deleteAppWidgetId(it.appWidgetId) }
        prefs.spacePages().forEach { page ->
            page.items.filterIsInstance<SpaceItem.Widget>().forEach {
                widgetHostManager.deleteAppWidgetId(it.appWidgetId)
            }
        }
        spaceViews.clear()
        prefs.reset(defaultFavoriteKeys(allApps, packageName))
        iconLoader.invalidateAll()
        homeLayoutCache = HomeLayoutConfig()
        applyListPadding()
        refreshTypography()
        refreshAppIconSizes()
        weatherRepository.clearCache()
        if (prefs.showWeather()) weatherRepository.refreshIfStale()
        if (prefs.showCalendarAgenda()) calendarRepository.refresh() else calendarRepository.clear()
        if (BuildConfig.ENABLE_RESTRICTED_SERVICES && prefs.showMediaPlayer()) mediaRepository.start()
        rebuildLists()
        rebuildWorkspacePages()
        searchOverlay.updateApps(allApps, customLabelsCache)
        refreshSettingsSheet()
    }

    private fun refreshTypography() {
        clockTypefaceCache = LauncherFonts.resolve(this, prefs.clockFontId())
        appTypefaceCache = LauncherFonts.resolve(this, prefs.appFontId())
        if (::homeAdapter.isInitialized) homeAdapter.notifyDataSetChanged()
        spaceViews.values.forEach { it.applyAppTypeface(appTypefaceCache) }
        if (::searchOverlay.isInitialized) searchOverlay.applyAppTypeface(appTypefaceCache)
        if (::appPickerSheet.isInitialized) appPickerSheet.applyAppTypeface(appTypefaceCache)
        if (::folderPickerSheet.isInitialized) folderPickerSheet.applyAppTypeface(appTypefaceCache)
    }

    private fun refreshAppIconSizes() {
        val sizeDp = homeLayoutCache.iconSizeDp
        if (::homeAdapter.isInitialized) homeAdapter.notifyDataSetChanged()
        spaceViews.values.forEach { it.applyAppIconSizeDp(sizeDp) }
        if (::searchOverlay.isInitialized) searchOverlay.applyAppIconSizeDp(sizeDp)
    }

    private fun openClockStyle() {
        val is24 = prefs.clock24Hour() ?: android.text.format.DateFormat.is24HourFormat(this)
        val snap = weatherRepository.weather.value ?: prefs.cachedWeather()
        val tempText = if (snap != null) {
            WeatherRepository.formatTemp(snap.tempC, prefs.useFahrenheit())
        } else {
            WeatherRepository.formatTemp(24.0, prefs.useFahrenheit())
        }
        styleFontSheet.openClockStyle(
            currentFontId = prefs.clockFontId(),
            currentStyle = homeLayoutCache.clockStyle,
            current24Hour = is24,
            currentSizeDp = homeLayoutCache.clockTextDp,
            showWeather = prefs.showWeather(),
            weatherCode = snap?.weatherCode ?: 2,
            weatherIsDay = snap?.isDay ?: true,
            weatherTempText = tempText,
            palette = wallpaperTheme.palette,
        )
    }

    private fun openAppFont() {
        val favs = prefs.favorites().mapNotNull { appsByKey[it] }
        val samples = if (favs.isNotEmpty()) favs else allApps
        styleFontSheet.openAppFont(
            currentFontId = prefs.appFontId(),
            sampleApps = samples,
            currentIconSizeDp = homeLayoutCache.iconSizeDp,
            palette = wallpaperTheme.palette,
        )
    }

    private fun openIconStyle() {
        iconStyleLoadJob?.cancel()
        val favs = prefs.favorites().mapNotNull { appsByKey[it] }
        val samples = if (favs.size >= 4) {
            favs.take(4)
        } else {
            val favKeys = favs.mapTo(HashSet()) { it.key }
            (favs + allApps.filter { it.key !in favKeys }).take(4)
        }
        iconStyleLoadJob = lifecycleScope.launch {
            val packs = withContext(Dispatchers.IO) {
                iconPackManager.discoverIconPacks()
            }
            if (isFinishing || isDestroyed) return@launch
            iconStyleSheet.open(
                current = prefs.iconStyle(),
                sampleApps = samples,
                packs = packs,
                palette = wallpaperTheme.palette,
            )
        }
    }

    private fun refreshAllIconSurfaces() {
        if (::homeAdapter.isInitialized) homeAdapter.notifyDataSetChanged()
        spaceViews.values.forEach { it.updateApps(allApps) }
        if (::searchOverlay.isInitialized) {
            searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
        }
    }

    private val iconStyleCallbacks = object : IconStyleSheetView.Callbacks {
        override fun onIconStyleChanged(style: IconStyleConfig) {
            prefs.setIconStyle(style)
            iconLoader.invalidateAll()
            refreshAllIconSurfaces()
            if (::iconStyleSheet.isInitialized && iconStyleSheet.isOpen) {
                iconStyleSheet.refreshPreview()
            }
            if (::settingsSheet.isInitialized && settingsSheet.isOpen) {
                refreshSettingsSheet()
            }
        }

        override fun onDismissed() = Unit
    }

    private val styleFontCallbacks = object : StyleFontSheetView.Callbacks {
        override fun onClockFontSelected(fontId: String) {
            prefs.setClockFontId(fontId)
            refreshTypography()
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onClockStyleChanged(style: ClockStyle) {
            homeLayoutCache = homeLayoutCache.copy(clockStyle = style).sanitized()
            prefs.setHomeLayout(homeLayoutCache)
            homeAdapter.notifyDataSetChanged()
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onClock24HourChanged(use24Hour: Boolean) {
            prefs.setClock24Hour(use24Hour)
            homeAdapter.refreshClock()
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onClockSizeChanged(sizeDp: Float, liveOnly: Boolean) {
            homeLayoutCache = homeLayoutCache.copy(clockTextDp = sizeDp).sanitized()
            if (!liveOnly) {
                prefs.setHomeLayout(homeLayoutCache)
            }
            homeAdapter.refreshClock()
        }

        override fun onResetClockStyle() {
            prefs.setClockFontId(LauncherFonts.DEFAULT_FONT_ID)
            homeLayoutCache = homeLayoutCache.copy(
                clockStyle = ClockStyle.INLINE,
                clockTextDp = HomeLayoutConfig.DEFAULT_CLOCK_TEXT_DP,
            ).sanitized()
            prefs.setHomeLayout(homeLayoutCache)
            refreshTypography()
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onAppFontSelected(fontId: String) {
            prefs.setAppFontId(fontId)
            refreshTypography()
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onResetAppFont() {
            prefs.setAppFontId(LauncherFonts.DEFAULT_FONT_ID)
            refreshTypography()
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }

        override fun onDismissed() = Unit
    }

    private fun openClock() {
        val alarms = Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching {
            startActivity(alarms)
            true
        }.getOrDefault(false)
        if (!launched) {
            val clockApp = allApps.firstOrNull {
                it.component.packageName.contains("deskclock", ignoreCase = true) ||
                    it.label.equals("Clock", ignoreCase = true)
            }
            if (clockApp != null) repository.launch(clockApp, null, null)
        }
    }

    private fun openCalendar() {
        val calendarTimeUri = CalendarContract.CONTENT_URI.buildUpon()
            .appendPath("time")
            .appendPath(System.currentTimeMillis().toString())
            .build()
        val viewCalendar = Intent(Intent.ACTION_VIEW, calendarTimeUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { startActivity(viewCalendar); true }.getOrDefault(false)) return

        val categoryCalendar = Intent.makeMainSelectorActivity(
            Intent.ACTION_MAIN,
            Intent.CATEGORY_APP_CALENDAR,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { startActivity(categoryCalendar); true }.getOrDefault(false)) return

        val calendarApp = allApps.firstOrNull {
            it.component.packageName.contains("calendar", ignoreCase = true) ||
                it.label.equals("Calendar", ignoreCase = true)
        }
        if (calendarApp != null) repository.launch(calendarApp, null, null)
    }

    private fun openWallpaperPicker() {
        val galleryIntent = Intent(Intent.ACTION_PICK)
            .setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
        if (runCatching { pickWallpaperLauncher.launch(galleryIntent); true }.getOrDefault(false)) {
            return
        }

        val getContentIntent = Intent(Intent.ACTION_GET_CONTENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        if (runCatching { pickWallpaperLauncher.launch(getContentIntent); true }.getOrDefault(false)) {
            return
        }

        val fallbackIntent = Intent(Intent.ACTION_SET_WALLPAPER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            startActivity(
                Intent.createChooser(fallbackIntent, getString(R.string.action_change_wallpaper))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun applySelectedWallpaper(uri: Uri) {
        val wm = WallpaperManager.getInstance(this)
        val cropLaunched = runCatching {
            val cropIntent = wm.getCropAndSetWallpaperIntent(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(cropIntent)
            true
        }.getOrDefault(false)
        if (cropLaunched) return

        val attachLaunched = runCatching {
            val attachIntent = Intent(Intent.ACTION_ATTACH_DATA)
                .setDataAndType(uri, "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("mimeType", "image/*")
            startActivity(Intent.createChooser(attachIntent, getString(R.string.action_change_wallpaper)))
            true
        }.getOrDefault(false)
        if (attachLaunched) return

        wallpaperIoJob?.cancel()
        wallpaperIoJob = lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        wm.setStream(stream)
                        true
                    } ?: false
                }.getOrDefault(false)
            }
            Toast.makeText(
                this@HomeActivity,
                if (ok) R.string.wallpaper_updated else R.string.wallpaper_set_failed,
                Toast.LENGTH_SHORT,
            ).show()
            if (ok) applyThemeAndBars()
        }
    }

    private fun launchApp(app: AppRepository.InstalledApp, source: View) {
        val width = source.width.coerceAtLeast(1)
        val height = source.height.coerceAtLeast(1)
        val options = ActivityOptions
            .makeScaleUpAnimation(source, 0, 0, width, height)
            .toBundle()
        repository.launch(app, null, options)
    }

    private companion object {
        const val HOME_PAGE_KEY = "__niagara_home__"
        const val DEFAULT_BACKUP_FILENAME = "gomzen-launcher-backup.json"
        const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
        const val WORK_PROFILE_BAR_CLEARANCE_DP = 62
    }
}
