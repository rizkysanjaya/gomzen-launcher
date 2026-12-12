/*
 * Header Doc:
 * - Purpose: System NotificationListenerService enabling MediaSessionManager access and feeding per-package notification badge counts and 1-line previews into NotificationBadgeStore.
 * - Used by: Android system (via BIND_NOTIFICATION_LISTENER_SERVICE), MediaRepository, and NotificationBadgeStore consumers.
 * - Dependencies: MediaRepository, NotificationBadgeStore, NotificationSummary, android.service.notification.NotificationListenerService, org.koin.core.context.GlobalContext.
 * - Public entries: MediaNotificationListener (onListenerConnected, onNotificationPosted, onNotificationRemoved, onListenerDisconnected, summarizeNotifications).
 * - Side effects: Refreshes MediaRepository session state and updates/clears NotificationBadgeStore from active system notifications.
 */
package com.gomzen.launcher.media

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.gomzen.launcher.data.NotificationBadgeStore
import com.gomzen.launcher.data.NotificationSummary
import org.koin.core.context.GlobalContext

class MediaNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        GlobalContext.getOrNull()?.getOrNull<MediaRepository>()?.refresh()
        refreshNotificationBadges()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        refreshNotificationBadges()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        refreshNotificationBadges()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        GlobalContext.getOrNull()?.getOrNull<MediaRepository>()?.refresh()
        runCatching {
            GlobalContext.getOrNull()?.get<NotificationBadgeStore>()?.clear()
        }
    }

    private fun refreshNotificationBadges() {
        runCatching {
            val store = GlobalContext.getOrNull()?.get<NotificationBadgeStore>() ?: return
            val summaries = summarizeNotifications(activeNotifications, packageName)
            store.updateAll(summaries)
        }
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun summarizeNotifications(
            notifications: Array<StatusBarNotification>?,
            selfPackage: String?,
        ): Map<String, NotificationSummary> {
            if (notifications.isNullOrEmpty()) return emptyMap()

            val grouped = LinkedHashMap<String, MutableList<StatusBarNotification>>()
            for (sbn in notifications) {
                val pkg = sbn.packageName
                if (pkg.isNullOrBlank() || pkg == selfPackage) continue
                if (sbn.isOngoing || !sbn.isClearable) continue
                val notification = sbn.notification ?: continue
                if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
                grouped.getOrPut(pkg) { ArrayList() }.add(sbn)
            }

            if (grouped.isEmpty()) return emptyMap()

            val result = LinkedHashMap<String, NotificationSummary>(grouped.size)
            for ((pkg, list) in grouped) {
                val newest = list.maxByOrNull { it.postTime }
                val preview = newest?.notification?.let(::extractPreviewText)
                result[pkg] = NotificationSummary(
                    packageName = pkg,
                    count = list.size,
                    previewText = preview,
                )
            }
            return result
        }

        private fun extractPreviewText(notification: Notification): String? {
            val extras = notification.extras ?: return null
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()
                ?.normalizePreviewLine()
            val text = (
                extras.getCharSequence(Notification.EXTRA_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                )
                ?.toString()
                ?.normalizePreviewLine()

            return when {
                title != null && text != null -> "$title: $text"
                title != null -> title
                text != null -> text
                else -> null
            }
        }

        private fun String.normalizePreviewLine(): String? =
            replace(WHITESPACE_REGEX, " ").trim().takeIf { it.isNotEmpty() }
    }
}
