/*
 * Header Doc:
 * - Purpose: Tracks active system MediaSession controllers and exposes Niagara-ready media state and playback transport controls.
 * - Used by: LauncherApp (Koin), HomeActivity, HomeAdapter, MediaNotificationListener.
 * - Dependencies: MediaSessionManager, NotificationManagerCompat, MediaNotificationListener, kotlinx.coroutines.
 * - Public entries: MediaState, MediaRepository (state, isAccessGranted, start, stop, refresh, togglePlayPause, skipPrevious, skipNext, openMediaApp).
 * - Side effects: Registers MediaSessionManager and MediaController callbacks; dispatches transport controls and opens media apps.
 */
package id.sanja.launcher.media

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
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    private val listenerComponent = ComponentName(context, MediaNotificationListener::class.java)
    private val sessionManager: MediaSessionManager? =
        context.getSystemService(MediaSessionManager::class.java)

    private val _state = MutableStateFlow<MediaState?>(null)
    val state: StateFlow<MediaState?> = _state.asStateFlow()

    private var started = false
    private var trackedControllers: List<MediaController> = emptyList()
    private var activeController: MediaController? = null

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
            if (!started) {
                started = true
                runCatching {
                    sessionManager?.addOnActiveSessionsChangedListener(
                        sessionsListener,
                        listenerComponent,
                        mainHandler,
                    )
                }
            }
            refreshOnMain()
        }
    }

    fun stop() {
        runOnMain {
            started = false
            runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
            clearTrackedControllers()
            activeController = null
        }
    }

    fun refresh() {
        runOnMain {
            if (!started) return@runOnMain
            runCatching {
                sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
                sessionManager?.addOnActiveSessionsChangedListener(
                    sessionsListener,
                    listenerComponent,
                    mainHandler,
                )
            }
            refreshOnMain()
        }
    }

    fun togglePlayPause() {
        val controller = activeController ?: return
        val controls = controller.transportControls
        val pbState = controller.playbackState?.state
        if (pbState == PlaybackState.STATE_PLAYING || pbState == PlaybackState.STATE_BUFFERING) {
            controls.pause()
        } else {
            controls.play()
        }
    }

    fun skipPrevious() {
        activeController?.transportControls?.skipToPrevious()
    }

    fun skipNext() {
        activeController?.transportControls?.skipToNext()
    }

    fun openMediaApp(launchContext: Context) {
        val controller = activeController ?: return
        val pending = controller.sessionActivity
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

    private fun refreshOnMain() {
        val controllers = runCatching {
            sessionManager?.getActiveSessions(listenerComponent).orEmpty()
        }.getOrNull()
        if (controllers == null) {
            clearTrackedControllers()
            activeController = null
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
        _state.value = chosen?.let(::buildMediaState)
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

    private fun buildMediaState(controller: MediaController): MediaState? {
        val pb = controller.playbackState ?: return null
        val meta = controller.metadata
        val title = extractTitle(meta).ifEmpty { appLabelFor(controller.packageName) }
        val artist = extractArtist(meta)
        val rawArt = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val art = scaleArtwork(rawArt)
        val actions = pb.actions
        val isPlaying = pb.state == PlaybackState.STATE_PLAYING || pb.state == PlaybackState.STATE_BUFFERING

        return MediaState(
            packageName = controller.packageName,
            title = title,
            artist = artist,
            artwork = art,
            isPlaying = isPlaying,
            canSkipPrev = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            canSkipNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
            canPlayPause = (actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L ||
                pb.state != PlaybackState.STATE_NONE,
        )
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
        return runCatching { Bitmap.createScaledBitmap(bitmap, w, h, true) }.getOrDefault(bitmap)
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
