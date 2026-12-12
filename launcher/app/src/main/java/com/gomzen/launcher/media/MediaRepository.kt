/*
 * Header Doc:
 * - Purpose: Tracks active system MediaSession controllers and exposes Niagara-ready media state and playback transport controls with cached IO artwork scaling and app-label resolution.
 * - Used by: LauncherApp (Koin), HomeActivity, HomeAdapter, MediaNotificationListener.
 * - Dependencies: MediaSessionManager, NotificationManagerCompat, MediaNotificationListener, android.util.LruCache, kotlinx.coroutines.
 * - Public entries: MediaState, MediaRepository (state, isAccessGranted, start, stop, refresh, togglePlayPause, skipPrevious, skipNext, openMediaApp).
 * - Side effects: Registers MediaSessionManager and MediaController callbacks; offloads bitmap scaling and PackageManager lookups to Dispatchers.IO; dispatches transport controls and opens media apps.
 */
package com.gomzen.launcher.media

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class MediaState(
    val packageName: String,
    val title: String,
    val artist: String,
    val artwork: Bitmap?,
    val isPlaying: Boolean,
    val canSkipPrev: Boolean,
    val canSkipNext: Boolean,
    val canPlayPause: Boolean,
)

class MediaRepository(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listenerComponent = ComponentName(context, MediaNotificationListener::class.java)
    private val sessionManager: MediaSessionManager? =
        context.getSystemService(MediaSessionManager::class.java)

    private val appLabelCache = LruCache<String, String>(32)
    private val artworkCache = LruCache<String, Bitmap>(8)

    private val _state = MutableStateFlow<MediaState?>(null)
    val state: StateFlow<MediaState?> = _state.asStateFlow()

    private var started = false
    private var listenerRegistered = false
    private var trackedControllers: List<MediaController> = emptyList()
    private var activeController: MediaController? = null
    private var stateBuildJob: Job? = null
    private var stateBuildGeneration = 0L

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            syncControllers(trackedControllers)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            syncControllers(trackedControllers)
        }

        override fun onSessionDestroyed() {
            refreshOnMain()
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncControllers(controllers.orEmpty())
    }

    fun isAccessGranted(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun start() {
        runOnMain {
            started = true
            ensureListenerRegistered()
            refreshOnMain()
        }
    }

    fun stop() {
        runOnMain {
            started = false
            if (listenerRegistered) {
                runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
                listenerRegistered = false
            }
            clearTrackedControllers()
            activeController = null
            stateBuildGeneration++
            stateBuildJob?.cancel()
            stateBuildJob = null
            artworkCache.evictAll()
            _state.value = null
        }
    }

    fun refresh() {
        runOnMain {
            if (!started) return@runOnMain
            if (listenerRegistered) {
                runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
                listenerRegistered = false
            }
            ensureListenerRegistered()
            refreshOnMain()
        }
    }

    fun togglePlayPause() {
        val controller = activeController ?: return
        runCatching {
            val controls = controller.transportControls
            val pbState = controller.playbackState?.state
            if (pbState == PlaybackState.STATE_PLAYING || pbState == PlaybackState.STATE_BUFFERING) {
                controls.pause()
            } else {
                controls.play()
            }
        }
    }

    fun skipPrevious() {
        runCatching { activeController?.transportControls?.skipToPrevious() }
    }

    fun skipNext() {
        runCatching { activeController?.transportControls?.skipToNext() }
    }

    fun openMediaApp(launchContext: Context) {
        val controller = activeController ?: return
        val pending = runCatching { controller.sessionActivity }.getOrNull()
        if (pending != null) {
            val sent = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                        )
                        .toBundle()
                    pending.send(launchContext, 0, null, null, null, null, opts)
                } else {
                    pending.send()
                }
                true
            }.getOrDefault(false)
            if (sent) return
        }
        val launchIntent = launchContext.packageManager.getLaunchIntentForPackage(controller.packageName)
        if (launchIntent != null) {
            runCatching { launchContext.startActivity(launchIntent) }
        }
    }

    private fun ensureListenerRegistered() {
        if (listenerRegistered) return
        val sm = sessionManager ?: return
        listenerRegistered = runCatching {
            sm.addOnActiveSessionsChangedListener(
                sessionsListener,
                listenerComponent,
                mainHandler,
            )
            true
        }.getOrDefault(false)
    }

    private fun refreshOnMain() {
        val controllers = runCatching {
            sessionManager?.getActiveSessions(listenerComponent).orEmpty()
        }.getOrNull()
        if (controllers == null) {
            clearTrackedControllers()
            activeController = null
            stateBuildGeneration++
            stateBuildJob?.cancel()
            stateBuildJob = null
            _state.value = null
            return
        }
        syncControllers(controllers)
    }

    private fun syncControllers(controllers: List<MediaController>) {
        if (controllers !== trackedControllers) {
            clearTrackedControllers()
            trackedControllers = controllers
            for (c in controllers) {
                runCatching { c.registerCallback(controllerCallback, mainHandler) }
            }
        }
        val chosen = pickBestController(controllers)
        activeController = chosen
        publishStateForController(chosen)
    }

    private fun clearTrackedControllers() {
        for (c in trackedControllers) {
            runCatching { c.unregisterCallback(controllerCallback) }
        }
        trackedControllers = emptyList()
    }

    private fun pickBestController(controllers: List<MediaController>): MediaController? {
        val playing = controllers.firstOrNull { controller ->
            val st = controller.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        }
        if (playing != null) return playing

        return controllers.firstOrNull { controller ->
            val st = controller.playbackState?.state ?: return@firstOrNull false
            val isActivePaused = st == PlaybackState.STATE_PAUSED ||
                st == PlaybackState.STATE_CONNECTING ||
                st == PlaybackState.STATE_FAST_FORWARDING ||
                st == PlaybackState.STATE_REWINDING
            if (!isActivePaused) return@firstOrNull false
            val meta = controller.metadata
            val title = extractTitle(meta)
            val artist = extractArtist(meta)
            title.isNotEmpty() || artist.isNotEmpty()
        }
    }

    private fun publishStateForController(controller: MediaController?) {
        stateBuildGeneration++
        val generation = stateBuildGeneration
        stateBuildJob?.cancel()
        stateBuildJob = null

        if (controller == null) {
            _state.value = null
            return
        }
        val pb = controller.playbackState
        if (pb == null) {
            _state.value = null
            return
        }

        val pkg = controller.packageName
        val meta = controller.metadata
        val rawTitle = extractTitle(meta)
        val artist = extractArtist(meta)
        val rawArt = extractRawArt(meta)
        val actions = pb.actions
        val isPlaying = pb.state == PlaybackState.STATE_PLAYING || pb.state == PlaybackState.STATE_BUFFERING
        val canSkipPrev = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
        val canSkipNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
        val canPlayPause = (actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L ||
            pb.state != PlaybackState.STATE_NONE

        val resolvedTitle = rawTitle.ifEmpty { appLabelCache.get(pkg) }
        val needsLabelLookup = resolvedTitle == null

        val validRawArt = rawArt?.takeUnless { it.isRecycled }
        val artKey = if (validRawArt != null) artworkCacheKey(pkg, meta, rawTitle, artist, validRawArt) else null
        val cachedArt: Bitmap? = when {
            validRawArt == null -> null
            validRawArt.width <= MAX_ART_PX && validRawArt.height <= MAX_ART_PX -> validRawArt
            artKey != null -> artworkCache.get(artKey)?.takeUnless { it.isRecycled }
            else -> null
        }
        val needsArtScale = validRawArt != null &&
            (validRawArt.width > MAX_ART_PX || validRawArt.height > MAX_ART_PX) &&
            cachedArt == null

        if (!needsLabelLookup && !needsArtScale) {
            _state.value = MediaState(
                packageName = pkg,
                title = resolvedTitle.orEmpty(),
                artist = artist,
                artwork = cachedArt,
                isPlaying = isPlaying,
                canSkipPrev = canSkipPrev,
                canSkipNext = canSkipNext,
                canPlayPause = canPlayPause,
            )
            return
        }

        // Emit immediate state with cached/available fields so transport state updates without waiting on IO.
        val prev = _state.value
        val interimArt = if (prev != null && prev.packageName == pkg && prev.title == (resolvedTitle ?: prev.title) && prev.artist == artist) {
            prev.artwork?.takeUnless { it.isRecycled }
        } else {
            cachedArt
        }
        _state.value = MediaState(
            packageName = pkg,
            title = resolvedTitle.orEmpty(),
            artist = artist,
            artwork = interimArt,
            isPlaying = isPlaying,
            canSkipPrev = canSkipPrev,
            canSkipNext = canSkipNext,
            canPlayPause = canPlayPause,
        )

        stateBuildJob = ioScope.launch {
            val finalTitle = if (needsLabelLookup) {
                appLabelFor(pkg).also { appLabelCache.put(pkg, it) }
            } else {
                resolvedTitle.orEmpty()
            }
            val finalArt = if (needsArtScale && validRawArt != null) {
                scaleArtwork(validRawArt)?.also { scaled ->
                    if (artKey != null && !scaled.isRecycled) {
                        artworkCache.put(artKey, scaled)
                    }
                }
            } else {
                cachedArt
            }
            if (!isActive) return@launch
            runOnMain {
                if (!started || generation != stateBuildGeneration) return@runOnMain
                _state.value = MediaState(
                    packageName = pkg,
                    title = finalTitle,
                    artist = artist,
                    artwork = finalArt,
                    isPlaying = isPlaying,
                    canSkipPrev = canSkipPrev,
                    canSkipNext = canSkipNext,
                    canPlayPause = canPlayPause,
                )
            }
        }
    }

    private fun extractRawArt(meta: MediaMetadata?): Bitmap? =
        meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

    private fun artworkCacheKey(
        packageName: String,
        meta: MediaMetadata?,
        title: String,
        artist: String,
        bitmap: Bitmap,
    ): String {
        val mediaId = meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
        val artUri = (meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ART_URI)).orEmpty()
        return "$packageName|$mediaId|$title|$artist|$artUri|${bitmap.width}x${bitmap.height}"
    }

    private fun extractTitle(meta: MediaMetadata?): String =
        (meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_TITLE))
            ?.trim()
            .orEmpty()

    private fun extractArtist(meta: MediaMetadata?): String =
        (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
            ?.trim()
            .orEmpty()

    private fun appLabelFor(packageName: String): String = runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrDefault("")

    private fun scaleArtwork(bitmap: Bitmap?): Bitmap? {
        if (bitmap == null || bitmap.isRecycled) return null
        if (bitmap.width <= MAX_ART_PX && bitmap.height <= MAX_ART_PX) return bitmap
        val ratio = MAX_ART_PX.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return runCatching { Bitmap.createScaledBitmap(bitmap, w, h, true) }.getOrNull()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private companion object {
        const val MAX_ART_PX = 192
    }
}
