/*
 * Header Doc:
 * - Purpose: Minimal AccessibilityService performing lock-screen and notification-shade global actions without reading screen content.
 * - Used by: AndroidManifest (.gesture.LauncherAccessibilityService), HomeActivity, SettingsSheetView.
 * - Dependencies: android.accessibilityservice.AccessibilityService, Settings.Secure, StatusBarManager reflection fallback.
 * - Public entries: LauncherAccessibilityService (isEnabled, lockScreen, openNotifications, expandStatusBar).
 * - Side effects: Locks device screen or expands system notification panel via AccessibilityService global actions.
 */
package id.sanja.launcher.gesture

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

class LauncherAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: LauncherAccessibilityService? = null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val component = ComponentName(context, LauncherAccessibilityService::class.java)
            val full = component.flattenToString()
            val short = component.flattenToShortString()
            return enabled.split(':').any { it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true) }
        }

        fun lockScreen(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            return instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
        }

        fun openNotifications(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true

        @SuppressLint("WrongConstant")
        fun expandStatusBar(context: Context): Boolean {
            if (openNotifications()) return true
            return runCatching {
                val service = context.getSystemService("statusbar") ?: return false
                val statusBarManager = Class.forName("android.app.StatusBarManager")
                val expand = statusBarManager.getMethod("expandNotificationsPanel")
                expand.invoke(service)
                true
            }.getOrDefault(false)
        }
    }
}
