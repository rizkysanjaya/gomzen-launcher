/*
 * Header Doc:
 * - Purpose: Reactive in-memory store holding active per-package notification badge counts and concise 1-line inline previews.
 * - Used by: LauncherApp (Koin singleton), MediaNotificationListener (producer), HomeActivity/HomeAdapter (consumers).
 * - Dependencies: kotlinx.coroutines.flow.MutableStateFlow, kotlinx.coroutines.flow.StateFlow, asStateFlow.
 * - Public entries: NotificationSummary, NotificationBadgeStore (summaries, summaryFor, updateAll, clear).
 * - Side effects: Updates in-memory StateFlow snapshot emitted to UI collectors.
 */
package com.gomzen.launcher.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NotificationSummary(
    val packageName: String,
    val count: Int,
    val previewText: String?,
)

class NotificationBadgeStore {
    private val _summaries = MutableStateFlow<Map<String, NotificationSummary>>(emptyMap())

    val summaries: StateFlow<Map<String, NotificationSummary>> = _summaries.asStateFlow()

    fun summaryFor(packageName: String): NotificationSummary? = _summaries.value[packageName]

    fun updateAll(entries: Map<String, NotificationSummary>) {
        _summaries.value = if (entries.isEmpty()) emptyMap() else entries.toMap()
    }

    fun clear() {
        _summaries.value = emptyMap()
    }
}
