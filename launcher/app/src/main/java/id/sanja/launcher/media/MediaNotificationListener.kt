/*
 * Header Doc:
 * - Purpose: System NotificationListenerService enabling MediaSessionManager access for active audio/video players.
 * - Used by: Android system (via BIND_NOTIFICATION_LISTENER_SERVICE) and MediaRepository.
 * - Dependencies: MediaRepository, org.koin.core.context.GlobalContext.
 * - Public entries: MediaNotificationListener.
 * - Side effects: Refreshes MediaRepository session state on listener bind/unbind.
 */
package id.sanja.launcher.media

import android.service.notification.NotificationListenerService
import org.koin.core.context.GlobalContext

class MediaNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        GlobalContext.getOrNull()?.getOrNull<MediaRepository>()?.refresh()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        GlobalContext.getOrNull()?.getOrNull<MediaRepository>()?.refresh()
    }
}
