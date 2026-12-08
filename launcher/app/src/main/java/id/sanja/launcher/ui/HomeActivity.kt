/*
 * Header Doc:
 * - Purpose: Main Niagara home activity orchestrating Home (Clock + Favorites), All Apps (triggered via AlphabetWave scroll area), scroll-triggered AlphabetWave, Search, AppPopup, and Settings.
 * - Used by: Android launcher HOME intent (.ui.HomeActivity).
 * - Dependencies: AppRepository, IconLoader, LauncherPrefs, NiagaraState, HomeAdapter, AlphabetWaveView, SearchOverlayView, AppPopupView, SettingsSheetView, WallpaperTheme.
 * - Public entries: HomeActivity (onCreate, onNewIntent, onResume, onStart, onStop, onSearchRequested).
 * - Side effects: Registers time tick receiver, reads/writes LauncherPrefs, updates window bar appearance, launches apps/shortcuts/settings.
 */
package id.sanja.launcher.ui

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.addCallback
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
import id.sanja.launcher.data.AppRepository
import id.sanja.launcher.data.IconLoader
import id.sanja.launcher.data.LauncherPrefs
import id.sanja.launcher.data.defaultFavoriteKeys
import id.sanja.launcher.model.ListRow
import id.sanja.launcher.model.SurfaceMode
import id.sanja.launcher.model.WaveEntry
import id.sanja.launcher.model.buildAllAppsRows
import id.sanja.launcher.model.buildHomeRows
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.math.abs

class HomeActivity : AppCompatActivity(), KoinComponent {

    private val repository: AppRepository by inject()
    private val iconLoader: IconLoader by inject()
    private val prefs: LauncherPrefs by inject()

    private lateinit var rootContainer: FrameLayout
    private lateinit var backgroundTint: View
    private lateinit var list: RecyclerView
    private lateinit var wave: AlphabetWaveView
    private lateinit var searchOverlay: SearchOverlayView
    private lateinit var appPopup: AppPopupView
    private lateinit var settingsSheet: SettingsSheetView
    private lateinit var homeAdapter: HomeAdapter
    private val layoutManager = LinearLayoutManager(this)
    private var wallpaperTheme = WallpaperTheme(this)

    private var allApps: List<AppRepository.InstalledApp> = emptyList()
    private var appsByKey: Map<String, AppRepository.InstalledApp> = emptyMap()
    private var homeRows: List<ListRow> = emptyList()
    private var allAppsRows: List<ListRow> = emptyList()
    private var waveEntries: List<WaveEntry> = emptyList()
    private var currentMode: SurfaceMode = SurfaceMode.HOME
    private var preSearchMode: SurfaceMode = SurfaceMode.HOME

    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::homeAdapter.isInitialized) homeAdapter.refreshClock()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        rootContainer = buildRoot()
        setContentView(rootContainer)

        homeAdapter = HomeAdapter(
            iconLoader = iconLoader,
            theme = { wallpaperTheme.palette },
            use24Hour = { prefs.clock24Hour() },
            hideFavoriteLabels = { prefs.hideFavoriteLabels() },
            onClockClick = ::openClock,
            onClockLongClick = ::openSettings,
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
                settingsSheet.isOpen -> settingsSheet.dismiss()
                appPopup.isOpen -> appPopup.dismiss()
                searchOverlay.isOpen -> searchOverlay.close()
                currentMode == SurfaceMode.ALL_APPS -> setMode(SurfaceMode.HOME, scrollToTop = true)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.apps.collect { apps -> render(apps) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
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
        if (::homeAdapter.isInitialized) homeAdapter.notifyDataSetChanged()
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
    }

    override fun onStop() {
        runCatching { unregisterReceiver(clockReceiver) }
        repository.stop()
        super.onStop()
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

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val pullDownPx = dp(Tokens.PULL_DOWN_TRIGGER_DP)
        val swipeRightPx = dp(Tokens.SWIPE_RIGHT_TRIGGER_DP)

        list = object : RecyclerView(this) {
            private var mode = GestureMode.NONE
            private var downX = 0f
            private var downY = 0f
            private var swipedApp: AppRepository.InstalledApp? = null
            private var swipedRowView: View? = null

            private fun cancelChildren(ev: MotionEvent) {
                val cancel = MotionEvent.obtain(ev).apply {
                    action = MotionEvent.ACTION_CANCEL
                }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        mode = GestureMode.PENDING
                        downX = ev.x
                        downY = ev.y
                        val rowRoot = findChildViewUnder(ev.x, ev.y)
                        val pos = if (rowRoot != null) getChildAdapterPosition(rowRoot) else NO_POSITION
                        val candidateApp = homeAdapter.appAtAdapterPosition(pos)
                        val hitTarget = rowRoot?.let { homeAdapter.interactiveViewOf(it) }
                        if (rowRoot != null && candidateApp != null && hitTarget != null) {
                            val localX = ev.x - rowRoot.left
                            if (localX >= hitTarget.left && localX <= hitTarget.right) {
                                swipedApp = candidateApp
                                swipedRowView = hitTarget
                            } else {
                                swipedApp = null
                                swipedRowView = null
                            }
                        } else {
                            swipedApp = null
                            swipedRowView = null
                        }
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - downX
                        val dy = ev.y - downY

                        if (mode == GestureMode.PENDING) {
                            when {
                                dx > touchSlop && dx > abs(dy) * 1.5f && swipedApp != null -> {
                                    mode = GestureMode.SWIPE_RIGHT
                                    cancelChildren(ev)
                                    return true
                                }

                                currentMode == SurfaceMode.HOME &&
                                    !canScrollVertically(-1) &&
                                    dy > touchSlop &&
                                    dy > abs(dx) * 1.3f -> {
                                    mode = GestureMode.PULL_DOWN
                                    cancelChildren(ev)
                                    return true
                                }

                                abs(dx) > touchSlop || abs(dy) > touchSlop -> {
                                    mode = GestureMode.PASS_THROUGH
                                }
                            }
                        }

                        when (mode) {
                            GestureMode.PULL_DOWN -> {
                                val pull = (dy - touchSlop).coerceAtLeast(0f)
                                translationY = (pull * 0.35f).coerceAtMost(dp(56).toFloat())
                                if (dy > pullDownPx) {
                                    mode = GestureMode.PASS_THROUGH
                                    animate().translationY(0f).setDuration(120L).start()
                                    openSearch()
                                }
                                return true
                            }

                            GestureMode.SWIPE_RIGHT -> {
                                val nudge = (dx - touchSlop).coerceIn(0f, dp(28).toFloat())
                                swipedRowView?.translationX = nudge
                                if (dx > swipeRightPx) {
                                    val app = swipedApp
                                    swipedRowView?.animate()?.translationX(0f)?.setDuration(120L)?.start()
                                    mode = GestureMode.PASS_THROUGH
                                    swipedApp = null
                                    swipedRowView = null
                                    if (app != null) openAppPopup(app)
                                }
                                return true
                            }

                            else -> Unit
                        }
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        when (mode) {
                            GestureMode.PULL_DOWN -> {
                                animate().translationY(0f).setDuration(140L).start()
                                mode = GestureMode.NONE
                                swipedApp = null
                                swipedRowView = null
                                return true
                            }

                            GestureMode.SWIPE_RIGHT -> {
                                swipedRowView?.animate()?.translationX(0f)?.setDuration(140L)?.start()
                                mode = GestureMode.NONE
                                swipedApp = null
                                swipedRowView = null
                                return true
                            }

                            else -> {
                                mode = GestureMode.NONE
                                swipedApp = null
                                swipedRowView = null
                            }
                        }
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            clipToPadding = false
            itemAnimator = null
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(Tokens.FADING_EDGE_DP))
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

        root.addView(backgroundTint)
        root.addView(list)
        root.addView(wave)
        root.addView(searchOverlay)
        root.addView(appPopup)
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
            list.updatePadding(
                left = dp(Tokens.LIST_INSET_START),
                right = dp(Tokens.LIST_INSET_END),
                top = bars.top,
                bottom = bars.bottom + dp(24),
            )
            wave.updatePadding(top = bars.top, bottom = bars.bottom)
            searchOverlay.updateInsets(
                topBarInset = bars.top,
                bottomInset = maxOf(bars.bottom, ime.bottom),
            )
            appPopup.updateInsets(top = bars.top, bottom = bars.bottom)
            settingsSheet.updateInsets(bottom = bars.bottom)
            insets
        }
    }

    private fun applyThemeAndBars() {
        val p = wallpaperTheme.refresh()
        wave.applyPalette(p)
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
        searchOverlay.updateApps(apps.filter { it.key !in prefs.hidden() })
        if (settingsSheet.isOpen) refreshSettingsSheet()
    }

    private fun rebuildLists() {
        val hiddenKeys = prefs.hidden()
        val favOrder = prefs.favorites()
        val favApps = favOrder.mapNotNull { key ->
            if (key in hiddenKeys) null else appsByKey[key]
        }
        val favKeySet = favApps.mapTo(HashSet()) { it.key }

        homeRows = buildHomeRows(favApps)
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
        searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() })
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

            is AppPopupView.PopupAction.ToggleHidden -> {
                prefs.toggleHidden(action.app.key)
                rebuildLists()
                searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() })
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

    private fun openSettings() {
        val is24 = prefs.clock24Hour() ?: android.text.format.DateFormat.is24HourFormat(this)
        settingsSheet.open(
            apps = allApps,
            favoriteKeys = prefs.favorites().toSet(),
            hiddenKeys = prefs.hidden(),
            hideFavoriteLabels = prefs.hideFavoriteLabels(),
            use24Hour = is24,
            palette = wallpaperTheme.palette,
        )
    }

    private fun refreshSettingsSheet() {
        val is24 = prefs.clock24Hour() ?: android.text.format.DateFormat.is24HourFormat(this)
        settingsSheet.refresh(
            apps = allApps,
            favoriteKeys = prefs.favorites().toSet(),
            hiddenKeys = prefs.hidden(),
            hideFavoriteLabels = prefs.hideFavoriteLabels(),
            use24Hour = is24,
            palette = wallpaperTheme.palette,
        )
    }

    private val settingsCallbacks = object : SettingsSheetView.Callbacks {
        override fun onSetDefaultHome() {
            runCatching {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        override fun onToggleHideFavoriteLabels(hide: Boolean) {
            prefs.setHideFavoriteLabels(hide)
            homeAdapter.notifyDataSetChanged()
        }

        override fun onClock24HourChanged(use24Hour: Boolean) {
            prefs.setClock24Hour(use24Hour)
            homeAdapter.refreshClock()
        }

        override fun onToggleFavorite(app: AppRepository.InstalledApp) {
            prefs.toggleFavorite(app.key)
            rebuildLists()
            refreshSettingsSheet()
        }

        override fun onToggleHidden(app: AppRepository.InstalledApp) {
            prefs.toggleHidden(app.key)
            rebuildLists()
            searchOverlay.updateApps(allApps.filter { it.key !in prefs.hidden() })
            refreshSettingsSheet()
        }

        override fun onResetDefaults() {
            prefs.reset(defaultFavoriteKeys(allApps, packageName))
            rebuildLists()
            searchOverlay.updateApps(allApps)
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

    private enum class GestureMode {
        NONE,
        PENDING,
        PULL_DOWN,
        SWIPE_RIGHT,
        PASS_THROUGH,
    }
}
