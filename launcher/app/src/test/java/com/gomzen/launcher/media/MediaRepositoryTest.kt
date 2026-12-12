/*
 * Header Doc:
 * - Purpose: Robolectric integration tests verifying MediaRepository safe handling of denied notification-listener access, retry resilience, stop state cleanup, and no-op transport controls without an active controller.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: MediaRepository, MediaState, MediaNotificationListener, JUnit 4, Robolectric, AndroidX Test Core, kotlinx.coroutines.flow.MutableStateFlow.
 * - Public entries: MediaRepositoryTest.
 * - Side effects: Updates Robolectric Settings.Secure enabled_notification_listeners in-memory for permission checks and invokes MediaRepository lifecycle methods on the main looper.
 */
package com.gomzen.launcher.media

import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaRepositoryTest {

    private lateinit var context: Context
    private lateinit var repo: MediaRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Secure.putString(context.contentResolver, ENABLED_LISTENERS_KEY, "")
        repo = MediaRepository(context)
    }

    @After
    fun tearDown() {
        repo.stop()
    }

    @Test
    fun start_whenNotificationAccessDenied_doesNotThrowAndAllowsRetry() {
        assertFalse(repo.isAccessGranted())

        repo.start()
        assertNull(repo.state.value)

        // Subsequent refresh / start retries must remain safe and not locked out.
        repo.refresh()
        repo.start()
        assertNull(repo.state.value)

        // Granting listener access afterwards is reflected and retry succeeds cleanly.
        val enabledEntry = "${context.packageName}/${MediaNotificationListener::class.java.name}"
        Settings.Secure.putString(context.contentResolver, ENABLED_LISTENERS_KEY, enabledEntry)
        assertTrue(repo.isAccessGranted())

        repo.refresh()
        assertNull(repo.state.value)
    }

    @Test
    fun startAndRefresh_whenMediaSessionServiceUnavailable_doesNotThrowOrLockOut() {
        val noMediaServiceContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.MEDIA_SESSION_SERVICE) return null
                return super.getSystemService(name)
            }
        }
        val fallbackRepo = MediaRepository(noMediaServiceContext)

        fallbackRepo.start()
        fallbackRepo.refresh()
        fallbackRepo.start()
        assertNull(fallbackRepo.state.value)
        fallbackRepo.stop()
        assertNull(fallbackRepo.state.value)
    }

    @Test
    fun stop_clearsPublishedStateToNullAndIsIdempotent() {
        repo.start()
        setInternalState(
            repo,
            MediaState(
                packageName = "com.example.music",
                title = "Track One",
                artist = "Artist",
                artwork = null,
                isPlaying = true,
                canSkipPrev = true,
                canSkipNext = true,
                canPlayPause = true,
            ),
        )
        assertNotNull(repo.state.value)

        repo.stop()
        assertNull(repo.state.value)

        // Repeated stop() and refresh() while stopped remain safe no-ops.
        repo.stop()
        repo.refresh()
        assertNull(repo.state.value)
    }

    @Test
    fun transportControls_withoutActiveController_areSafeNoOps() {
        // Before start.
        repo.togglePlayPause()
        repo.skipPrevious()
        repo.skipNext()
        repo.openMediaApp(context)
        assertNull(repo.state.value)

        // After start with no active media sessions.
        repo.start()
        repo.togglePlayPause()
        repo.skipPrevious()
        repo.skipNext()
        repo.openMediaApp(context)
        assertNull(repo.state.value)

        // After stop.
        repo.stop()
        repo.togglePlayPause()
        repo.skipPrevious()
        repo.skipNext()
        assertNull(repo.state.value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInternalState(target: MediaRepository, state: MediaState?) {
        val field = MediaRepository::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(target) as MutableStateFlow<MediaState?>
        flow.value = state
    }

    private companion object {
        const val ENABLED_LISTENERS_KEY = "enabled_notification_listeners"
    }
}
