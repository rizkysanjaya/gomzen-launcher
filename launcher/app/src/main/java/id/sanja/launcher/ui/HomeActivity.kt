/*
 * Header Doc:
 * - Purpose: Main Niagara home activity orchestrating Home (resizable TopPadding + Clock + Weather + Media Player + Custom AppWidgets + Favorites), Move Widget & free layout editor, All Apps, scroll-triggered AlphabetWave, pull gestures, Search, AppPopup, WidgetPicker, Weather/Rename dialogs, and Settings.
 * - Used by: Android launcher HOME intent (.ui.HomeActivity).
 * - Dependencies: AppRepository, IconLoader, LauncherPrefs, WeatherRepository, MediaRepository, WidgetHostManager, LauncherAccessibilityService, HomeGestureController, PullConfirmIndicatorView, MoveWidgetOverlayView, WidgetMenuView, WidgetPickerSheetView, WidgetResizeBarView, HomeLayoutConfig, CustomWidgetItem, NiagaraState, HomeAdapter, AlphabetWaveView, SearchOverlayView, AppPopupView, WeatherDialog, SettingsSheetView, WallpaperTheme.
 * - Public entries: HomeActivity (onCreate, onNewIntent, onResume, onStart, onStop, onDestroy, onActivityResult, onSearchRequested).
 * - Side effects: Registers time tick receiver, disables system bar contrast scrims, starts/stops media, weather, and AppWidgetHost listening, dispatches lock/search/status-bar gestures, binds/configures/removes AppWidgets, persists layout & widgets, requests coarse location permission, launches apps/shortcuts/settings.
 */
package id.sanja.launcher.ui

import android.Manifest
import android.app.ActivityOptions
import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import id.sanja.launcher.R
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.LauncherPrefs
import id.sanja.launcher.data.defaultFavoriteKeys
import id.sanja.launcher.data.resolveFavoriteLabel
import id.sanja.launcher.gesture.LauncherAccessibilityService
import id.sanja.launcher.media.MediaRepository
import id.sanja.launcher.model.CustomWidgetItem
import id.sanja.launcher.model.HomeAlign
import id.sanja.launcher.model.HomeLayoutConfig
import id.sanja.launcher.model.ListRow
import id.sanja.launcher.model.SurfaceMode
import id.sanja.launcher.model.WaveEntry
import id.sanja.launcher.model.buildAllAppsRows
import id.sanja.launcher.model.buildHomeRows
import id.sanja.launcher.weather.WeatherRepository
import id.sanja.launcher.widget.WidgetHostManager
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class HomeActivity : AppCompatActivity(), KoinComponent {

    private val repository: AppRepository by inject()
    private val iconLoader: IconLoader by inject()
    private val prefs: LauncherPrefs by inject()
    private val weatherRepository: WeatherRepository by inject()
    private val mediaRepository: MediaRepository by inject()

    private lateinit var rootContainer: FrameLayout
    private lateinit var backgroundTint: View
    private lateinit var list: RecyclerView
    private lateinit var wave: AlphabetWaveView
    private lateinit var pullIndicator: PullConfirmIndicatorView
    private lateinit var widgetMenu: WidgetMenuView
    private lateinit var moveWidgetOverlay: MoveWidgetOverlayView
    private lateinit var widgetPickerSheet: WidgetPickerSheetView
    private lateinit var widgetResizeBar: WidgetResizeBarView
    private lateinit var searchOverlay: SearchOverlayView
    private lateinit var appPopup: AppPopupView
    private lateinit var settingsSheet: SettingsSheetView
    private lateinit var gestureController: HomeGestureController
    private lateinit var widgetHostManager: WidgetHostManager
    private lateinit var homeAdapter: HomeAdapter
    private val layoutManager = LinearLayoutManager(this)
    private var wallpaperTheme = WallpaperTheme(this)

    private var allApps: List<AppRepository.InstalledApp> = emptyList()
    private var appsByKey: Map<String, AppRepository.InstalledApp> = emptyMap()
    private var customLabelsCache: Map<String, String> = emptyMap()
    private var homeRows: List<ListRow> = emptyList()
    private var allAppsRows: List<ListRow> = emptyList()
    private var waveEntries: List<WaveEntry> = emptyList()
    private var currentMode: SurfaceMode = SurfaceMode.HOME
    private var preSearchMode: SurfaceMode = SurfaceMode.HOME
    private var lastMediaVisible: Boolean = false
    private var homeLayoutCache: HomeLayoutConfig = HomeLayoutConfig()
    private var topBarInset: Int = 0
    private var bottomBarInset: Int = 0
    private var activeLocationDialog: Dialog? = null
    private var pendingBindWidgetId: Int = -1
    private var pendingBindLabel: String? = null
    private var pendingBindHeightDp: Int? = null
    private var pendingConfigureWidgetId: Int = -1
    private var pendingConfigureItem: CustomWidgetItem? = null

    private val widgetBindLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val widgetId = result.data?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            pendingBindWidgetId,
        ) ?: pendingBindWidgetId
        val fallbackLabel = pendingBindLabel
        val fallbackHeightDp = pendingBindHeightDp
        pendingBindWidgetId = -1
        pendingBindLabel = null
        pendingBindHeightDp = null

        if (result.resultCode == RESULT_OK && widgetId >= 0) {
            proceedAfterBind(widgetId, fallbackLabel, fallbackHeightDp)
        } else if (widgetId >= 0) {
            widgetHostManager.deleteAppWidgetId(widgetId)
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            lifecycleScope.launch {
                val res = weatherRepository.useDeviceLocation()
                if (res.isSuccess) {
                    activeLocationDialog?.dismiss()
                    activeLocationDialog = null
                }
                if (settingsSheet.isOpen) refreshSettingsSheet()
            }
        }
    }

    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::homeAdapter.isInitialized) homeAdapter.refreshClock()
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
        widgetHostManager = WidgetHostManager(this)
        rootContainer = buildRoot()
        setContentView(rootContainer)

        homeAdapter = HomeAdapter(
            iconLoader = iconLoader,
            widgetHostManager = widgetHostManager,
            theme = { wallpaperTheme.palette },
            layoutConfig = { homeLayoutCache },
            use24Hour = { prefs.clock24Hour() },
            hideFavoriteLabels = { prefs.hideFavoriteLabels() },
            favoriteLabel = { app -> resolveFavoriteLabel(app, customLabelsCache) },
            showWeather = { prefs.showWeather() },
            weatherSnapshot = { weatherRepository.weather.value },
            weatherLoading = { weatherRepository.isLoading.value },
            useFahrenheit = { prefs.useFahrenheit() },
            mediaState = { mediaRepository.state.value },
            onClockClick = ::openClock,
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
            onEmptyFavoritesClick = { setMode(SurfaceMode.ALL_APPS, scrollToTop = true) },
        )
        list.layoutManager = layoutManager
        list.adapter = homeAdapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (currentMode != SurfaceMode.SEARCH) {
                    wave.onListScrollStateChanged(newState != RecyclerView.SCROLL_STATE_IDLE)
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0 && currentMode != SurfaceMode.SEARCH) {
                    wave.revealTemporarily()
                }
            }
        })

        applyThemeAndBars()
        wireWaveCallbacks()
        wireWindowInsets()

        onBackPressedDispatcher.addCallback(this) {
            when {
                widgetResizeBar.isOpen -> finishActiveWidgetResize()
                moveWidgetOverlay.isOpen -> moveWidgetOverlay.dismiss()
                widgetPickerSheet.isOpen -> widgetPickerSheet.dismiss()
                widgetMenu.isOpen -> widgetMenu.dismiss()
                settingsSheet.isOpen -> settingsSheet.dismiss()
                appPopup.isOpen -> appPopup.dismiss()
                searchOverlay.isOpen -> searchOverlay.close()
                currentMode == SurfaceMode.ALL_APPS -> setMode(SurfaceMode.HOME, scrollToTop = true)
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
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (::gestureController.isInitialized) {
            gestureController.cancelPending(if (::list.isInitialized) list else null)
        }
        if (::pullIndicator.isInitialized) pullIndicator.hideImmediately()
        if (::widgetResizeBar.isInitialized && widgetResizeBar.isOpen) finishActiveWidgetResize()
        if (::moveWidgetOverlay.isInitialized && moveWidgetOverlay.isOpen) moveWidgetOverlay.dismiss()
        if (::widgetPickerSheet.isInitialized && widgetPickerSheet.isOpen) widgetPickerSheet.dismiss()
        if (::widgetMenu.isInitialized && widgetMenu.isOpen) widgetMenu.dismiss()
        if (::settingsSheet.isInitialized && settingsSheet.isOpen) settingsSheet.dismiss()
        if (::appPopup.isInitialized && appPopup.isOpen) appPopup.dismiss()
        if (::searchOverlay.isInitialized && searchOverlay.isOpen) searchOverlay.close()
        if (currentMode != SurfaceMode.HOME) {
            setMode(SurfaceMode.HOME, scrollToTop = true)
        } else if (::list.isInitialized) {
            layoutManager.scrollToPositionWithOffset(0, 0)
            wave.hideImmediately()
        }
    }

    override fun onSearchRequested(): Boolean {
        if (::searchOverlay.isInitialized) {
            openSearch()
            return true
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        applyThemeAndBars()
        if (prefs.showMediaPlayer()) mediaRepository.refresh()
        if (prefs.showWeather()) weatherRepository.refreshIfStale()
        if (::homeAdapter.isInitialized) homeAdapter.notifyDataSetChanged()
        if (::settingsSheet.isInitialized && settingsSheet.isOpen) refreshSettingsSheet()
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
        if (prefs.showMediaPlayer()) mediaRepository.start()
        if (::widgetHostManager.isInitialized) widgetHostManager.startListening()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(clockReceiver) }
        if (::gestureController.isInitialized) {
            gestureController.cancelPending(if (::list.isInitialized) list else null)
        }
        if (::pullIndicator.isInitialized) pullIndicator.hideImmediately()
        repository.stop()
        mediaRepository.stop()
        if (::widgetHostManager.isInitialized) widgetHostManager.stopListening()
        super.onStop()
    }

    override fun onDestroy() {
        if (::widgetHostManager.isInitialized) widgetHostManager.clearViewCache()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CONFIGURE_WIDGET) {
            val widgetId = data?.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                pendingConfigureWidgetId,
            ) ?: pendingConfigureWidgetId
            val item = pendingConfigureItem
            pendingConfigureWidgetId = -1
            pendingConfigureItem = null

            if (resultCode == RESULT_OK && widgetId >= 0 && item != null) {
                commitCustomWidget(item)
            } else if (widgetId >= 0) {
                widgetHostManager.deleteAppWidgetId(widgetId)
            }
        }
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
            isDoubleTapLockEnabled = { prefs.doubleTapToLock() },
            isSwipeDownStatusBarEnabled = { prefs.swipeDownStatusBar() },
            isSwipeUpSearchEnabled = { prefs.swipeUpSearch() },
            onPullProgress = { action, progress, armed ->
                pullIndicator.updatePull(action, progress, armed)
            },
            onPullEnd = { confirmed ->
                pullIndicator.finishPull(confirmed)
            },
            onDoubleTapEmptySpace = ::lockScreen,
            onSwipeDownStatusBar = ::openStatusBar,
            onSwipeUpSearch = ::openSearch,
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
                override fun onOpenSettings() = openSettings()
                override fun onAddCustomWidget() = openWidgetPicker()
                override fun onResizeCustomWidget(item: CustomWidgetItem) = openWidgetResize(item)
                override fun onMoveCustomWidget(item: CustomWidgetItem, delta: Int) =
                    moveCustomWidget(item, delta)
                override fun onRemoveCustomWidget(item: CustomWidgetItem) =
                    removeCustomWidget(item)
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
                    handleWidgetOptionSelected(option)
                }

                override fun onDismissed() = Unit
            },
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        root.addView(backgroundTint)
        root.addView(list)
        root.addView(wave)
        root.addView(pullIndicator)
        root.addView(moveWidgetOverlay)
        root.addView(widgetResizeBar)
        root.addView(widgetMenu)
        root.addView(searchOverlay)
        root.addView(appPopup)
        root.addView(widgetPickerSheet)
        root.addView(settingsSheet)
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
            topBarInset = bars.top
            bottomBarInset = bars.bottom
            applyListPadding()
            wave.updatePadding(top = bars.top, bottom = bars.bottom)
            pullIndicator.updateInsets(top = bars.top, bottom = bars.bottom)
            moveWidgetOverlay.updateInsets(top = bars.top, bottom = bars.bottom)
            widgetResizeBar.updateInsets(bottom = bars.bottom)
            widgetMenu.updateInsets(top = bars.top, bottom = bars.bottom)
            searchOverlay.updateInsets(
                topBarInset = bars.top,
                bottomInset = maxOf(bars.bottom, ime.bottom),
            )
            appPopup.updateInsets(top = bars.top, bottom = bars.bottom)
            widgetPickerSheet.updateInsets(top = bars.top, bottom = bars.bottom)
            settingsSheet.updateInsets(bottom = bars.bottom)
            insets
        }
    }

    private fun applyListPadding() {
        val leftPx: Int
        val rightPx: Int
        if (currentMode == SurfaceMode.HOME) {
            leftPx = dp(homeLayoutCache.horizontalMarginDp)
            val minRightDp = if (homeLayoutCache.appsAlign == HomeAlign.END) 48 else homeLayoutCache.horizontalMarginDp
            rightPx = dp(maxOf(homeLayoutCache.horizontalMarginDp, minRightDp))
        } else {
            leftPx = dp(Tokens.LIST_INSET_START)
            rightPx = dp(Tokens.LIST_INSET_END)
        }
        list.updatePadding(
            left = leftPx,
            right = rightPx,
            top = topBarInset,
            bottom = bottomBarInset + dp(24),
        )
    }

    private fun applyThemeAndBars() {
        val p = wallpaperTheme.refresh()
        wave.applyPalette(p)
        pullIndicator.applyPalette(p)
        val controller = WindowInsetsControllerCompat(window, rootContainer)
        controller.isAppearanceLightStatusBars = !p.isDarkWallpaper
        controller.isAppearanceLightNavigationBars = !p.isDarkWallpaper
    }

    private fun render(apps: List<AppRepository.InstalledApp>) {
        allApps = apps
        appsByKey = apps.associateBy { it.key }
        if (apps.isNotEmpty()) {
            prefs.ensureInitialized(defaultFavoriteKeys(apps, packageName))
        }
        rebuildLists()
        searchOverlay.updateApps(apps.filter { it.key !in prefs.hidden() }, customLabelsCache)
        if (settingsSheet.isOpen) refreshSettingsSheet()
    }

    private fun rebuildLists() {
        val hiddenKeys = prefs.hidden()
        val favOrder = prefs.favorites()
        customLabelsCache = prefs.customLabels()
        val favApps = favOrder.mapNotNull { key ->
            if (key in hiddenKeys) null else appsByKey[key]
        }
        val favKeySet = favApps.mapTo(HashSet()) { it.key }

        val showMedia = prefs.showMediaPlayer() && mediaRepository.state.value != null
        lastMediaVisible = showMedia
        val storedWidgets = prefs.customWidgets()
        val validWidgets = storedWidgets.filter { widgetHostManager.providerInfo(it.appWidgetId) != null }
        if (validWidgets.size != storedWidgets.size) {
            prefs.setCustomWidgets(validWidgets)
        }
        homeRows = buildHomeRows(
            favorites = favApps,
            showMediaPlayer = showMedia,
            customWidgets = validWidgets,
        )
        val (directoryRows, entries) = buildAllAppsRows(allApps, hiddenKeys, favKeySet)
        allAppsRows = directoryRows
        waveEntries = entries
        wave.submit(entries)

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
        applyListPadding()
        wave.setActiveMode(newMode)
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
            wave.revealTemporarily()
        }
        if (scrollToTop) {
            layoutManager.scrollToPositionWithOffset(0, 0)
        }
    }

    private fun openSearch() {
        if (searchOverlay.isOpen) return
        if (currentMode != SurfaceMode.SEARCH) {
            preSearchMode = currentMode
        }
        currentMode = SurfaceMode.SEARCH
        wave.hideImmediately()
        list.animate().cancel()
        wave.animate().cancel()
        list.alpha = 0f
        wave.alpha = 0f
        list.visibility = View.INVISIBLE
        wave.visibility = View.INVISIBLE
        searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
        searchOverlay.open()
    }

    private fun onSearchClosed() {
        setMode(preSearchMode, scrollToTop = false)
    }

    private fun openAppPopup(app: AppRepository.InstalledApp) {
        val favList = prefs.favorites()
        val favIdx = favList.indexOf(app.key)
        val isFav = favIdx >= 0
        val isHidden = prefs.isHidden(app.key)
        val shortcuts = repository.shortcutsFor(app)
        val shortcutIcons = shortcuts.map { repository.shortcutIcon(it, resources.displayMetrics.densityDpi) }
        appPopup.show(
            app = app,
            displayLabel = if (isFav) resolveFavoriteLabel(app, customLabelsCache) else app.label,
            isFavorite = isFav,
            isHidden = isHidden,
            canMoveUp = isFav && favIdx > 0,
            canMoveDown = isFav && favIdx < favList.lastIndex,
            shortcuts = shortcuts,
            shortcutIcons = shortcutIcons,
            palette = wallpaperTheme.palette,
        )
    }

    private fun handlePopupAction(action: AppPopupView.PopupAction) {
        when (action) {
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

    private fun openRenameDialog(app: AppRepository.InstalledApp) {
        RenameDialog.show(
            context = this,
            originalLabel = app.label,
            currentCustomLabel = prefs.customLabel(app.key),
            palette = wallpaperTheme.palette,
        ) { newName ->
            prefs.setCustomLabel(app.key, newName, app.label)
            rebuildLists()
            searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() }, customLabelsCache)
            if (settingsSheet.isOpen) refreshSettingsSheet()
        }
    }

    private fun openWeatherModal() {
        val snap = weatherRepository.weather.value
        if (snap != null) {
            WeatherDialog.showDetails(
                context = this,
                snapshot = snap,
                useFahrenheit = prefs.useFahrenheit(),
                palette = wallpaperTheme.palette,
                onRefresh = { weatherRepository.refreshIfStale(force = true) },
                onChangeLocation = ::openWeatherLocationPicker,
            )
        } else {
            openWeatherLocationPicker()
        }
    }

    private fun openWeatherLocationPicker() {
        val currentCity = prefs.weatherLocation()?.cityName
            ?: weatherRepository.weather.value?.cityName
        activeLocationDialog?.dismiss()
        activeLocationDialog = WeatherDialog.showLocationPicker(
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
        return SettingsSheetView.SettingsState(
            apps = allApps,
            favoriteKeys = prefs.favorites().toSet(),
            customLabels = customLabelsCache,
            hiddenKeys = prefs.hidden(),
            hideFavoriteLabels = prefs.hideFavoriteLabels(),
            use24Hour = is24,
            showWeather = prefs.showWeather(),
            weatherLocationLabel = currentWeatherLocationLabel(),
            useFahrenheit = prefs.useFahrenheit(),
            showMediaPlayer = prefs.showMediaPlayer(),
            hasMediaAccess = mediaRepository.isAccessGranted(),
            doubleTapToLock = prefs.doubleTapToLock(),
            swipeDownStatusBar = prefs.swipeDownStatusBar(),
            swipeUpSearch = prefs.swipeUpSearch(),
            hasAccessibilityAccess = LauncherAccessibilityService.isEnabled(this),
            palette = wallpaperTheme.palette,
        )
    }

    private fun openSettings() {
        settingsSheet.open(buildSettingsState())
    }

    private fun openWidgetMenu() {
        widgetMenu.show(wallpaperTheme.palette)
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

    private fun openWidgetPicker() {
        finishActiveWidgetResize()
        if (moveWidgetOverlay.isOpen) moveWidgetOverlay.dismiss()
        widgetPickerSheet.open(wallpaperTheme.palette)
    }

    private fun handleWidgetOptionSelected(option: WidgetHostManager.WidgetOption) {
        widgetPickerSheet.dismiss()
        val appWidgetId = widgetHostManager.allocateAppWidgetId()
        val provider = option.providerInfo
        if (widgetHostManager.bindIfAllowed(appWidgetId, provider)) {
            proceedAfterBind(appWidgetId, option.label, option.defaultHeightDp)
        } else {
            pendingBindWidgetId = appWidgetId
            pendingBindLabel = option.label
            pendingBindHeightDp = option.defaultHeightDp
            val launched = runCatching {
                widgetBindLauncher.launch(widgetHostManager.buildBindIntent(appWidgetId, provider))
                true
            }.getOrDefault(false)
            if (!launched) {
                pendingBindWidgetId = -1
                pendingBindLabel = null
                pendingBindHeightDp = null
                widgetHostManager.deleteAppWidgetId(appWidgetId)
                Toast.makeText(this, R.string.widget_bind_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun proceedAfterBind(
        appWidgetId: Int,
        fallbackLabel: String?,
        fallbackHeightDp: Int?,
    ) {
        val provider = widgetHostManager.providerInfo(appWidgetId)
        if (provider == null) {
            widgetHostManager.deleteAppWidgetId(appWidgetId)
            Toast.makeText(this, R.string.widget_bind_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val label = fallbackLabel?.takeIf { it.isNotBlank() }
            ?: runCatching { provider.loadLabel(packageManager).toString() }.getOrNull()
            ?: provider.provider.packageName
        val heightDp = fallbackHeightDp ?: widgetHostManager.defaultHeightDp(provider)
        val item = CustomWidgetItem(
            appWidgetId = appWidgetId,
            providerPackage = provider.provider.packageName,
            providerClass = provider.provider.className,
            label = label,
            heightDp = heightDp,
        )
        if (widgetHostManager.requiresConfiguration(provider)) {
            pendingConfigureWidgetId = appWidgetId
            pendingConfigureItem = item
            if (!widgetHostManager.startConfigure(this, appWidgetId, REQUEST_CONFIGURE_WIDGET)) {
                pendingConfigureWidgetId = -1
                pendingConfigureItem = null
                widgetHostManager.deleteAppWidgetId(appWidgetId)
                Toast.makeText(this, R.string.widget_bind_failed, Toast.LENGTH_SHORT).show()
            }
        } else {
            commitCustomWidget(item)
        }
    }

    private fun commitCustomWidget(item: CustomWidgetItem) {
        prefs.addCustomWidget(item)
        rebuildLists()
        if (currentMode != SurfaceMode.HOME) {
            setMode(SurfaceMode.HOME, scrollToTop = true)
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
        if (currentMode != SurfaceMode.HOME) {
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

        override fun onLayoutChanged(config: HomeLayoutConfig) {
            homeLayoutCache = config.sanitized()
            prefs.setHomeLayout(homeLayoutCache)
            applyListPadding()
            homeAdapter.notifyDataSetChanged()
            list.post { repositionMoveHandles() }
        }

        override fun onResetAll() {
            homeLayoutCache = HomeLayoutConfig()
            prefs.setHomeLayout(homeLayoutCache)
            applyListPadding()
            homeAdapter.notifyDataSetChanged()
            list.post { repositionMoveHandles() }
        }

        override fun onDismissed() {
            prefs.setHomeLayout(homeLayoutCache)
            homeAdapter.notifyDataSetChanged()
        }
    }

    private fun refreshSettingsSheet() {
        settingsSheet.refresh(buildSettingsState())
    }

    private fun lockScreen() {
        if (!LauncherAccessibilityService.lockScreen()) {
            openAccessibilitySettingsWithHint()
        }
    }

    private fun openStatusBar() {
        if (!LauncherAccessibilityService.expandStatusBar(this)) {
            openAccessibilitySettingsWithHint()
        }
    }

    private fun openAccessibilitySettingsWithHint() {
        Toast.makeText(this, R.string.gesture_accessibility_required, Toast.LENGTH_SHORT).show()
        openAccessibilitySettings()
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private val settingsCallbacks = object : SettingsSheetView.Callbacks {
        override fun onSetDefaultHome() {
            runCatching {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        override fun onOpenMoveWidget() {
            settingsSheet.dismiss()
            openMoveWidget()
        }

        override fun onOpenAddWidget() {
            settingsSheet.dismiss()
            openWidgetPicker()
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
            refreshSettingsSheet()
        }

        override fun onConfigureWeatherLocation() {
            openWeatherLocationPicker()
        }

        override fun onToggleFahrenheit(fahrenheit: Boolean) {
            prefs.setUseFahrenheit(fahrenheit)
            homeAdapter.refreshClock()
            refreshSettingsSheet()
        }

        override fun onToggleShowMediaPlayer(show: Boolean) {
            prefs.setShowMediaPlayer(show)
            if (show) {
                mediaRepository.start()
            } else {
                mediaRepository.stop()
            }
            rebuildLists()
            refreshSettingsSheet()
        }

        override fun onGrantMediaAccess() {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }

        override fun onToggleDoubleTapLock(enabled: Boolean) {
            prefs.setDoubleTapToLock(enabled)
            refreshSettingsSheet()
        }

        override fun onToggleSwipeDownStatusBar(enabled: Boolean) {
            prefs.setSwipeDownStatusBar(enabled)
            refreshSettingsSheet()
        }

        override fun onToggleSwipeUpSearch(enabled: Boolean) {
            prefs.setSwipeUpSearch(enabled)
            refreshSettingsSheet()
        }

        override fun onOpenAccessibilitySettings() {
            openAccessibilitySettings()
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

        override fun onResetDefaults() {
            prefs.customWidgets().forEach { widgetHostManager.deleteAppWidgetId(it.appWidgetId) }
            prefs.reset(defaultFavoriteKeys(allApps, packageName))
            homeLayoutCache = HomeLayoutConfig()
            applyListPadding()
            weatherRepository.clearCache()
            if (prefs.showWeather()) weatherRepository.refreshIfStale()
            if (prefs.showMediaPlayer()) mediaRepository.start()
            rebuildLists()
            searchOverlay.updateApps(allApps, customLabelsCache)
            refreshSettingsSheet()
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

    private fun launchApp(app: AppRepository.InstalledApp, source: View) {
        val width = source.width.coerceAtLeast(1)
        val height = source.height.coerceAtLeast(1)
        val options = ActivityOptions
            .makeScaleUpAnimation(source, 0, 0, width, height)
            .toBundle()
        repository.launch(app, null, options)
    }

    private fun dp(value: Number): Int =
        (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val REQUEST_CONFIGURE_WIDGET = 4102
    }
}
