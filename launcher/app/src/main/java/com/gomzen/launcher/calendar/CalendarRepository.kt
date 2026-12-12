/*
 * Header Doc:
 * - Purpose: Queries Android CalendarContract.Instances asynchronously to surface the next active or upcoming calendar event within 24 hours for the Home agenda line.
 * - Used by: LauncherApp (Koin), HomeActivity, HomeAdapter, SettingsSheetView, CalendarRepositoryTest.
 * - Dependencies: LauncherPrefs, android.provider.CalendarContract, androidx.core.content.ContextCompat, kotlinx.coroutines, java.text.SimpleDateFormat.
 * - Public entries: CalendarEvent, CalendarRepository (nextEvent, hasCalendarPermission, refresh, clear, formatEventSummary).
 * - Side effects: Reads device calendar provider via ContentResolver on ioDispatcher (default Dispatchers.IO) when READ_CALENDAR permission and agenda preference are enabled.
 */
package com.gomzen.launcher.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.gomzen.launcher.data.LauncherPrefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CalendarEvent(
    val id: Long,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
)

class CalendarRepository(
    private val context: Context,
    private val prefs: LauncherPrefs,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val jobLock = Any()
    private var refreshJob: Job? = null

    private val _nextEvent = MutableStateFlow<CalendarEvent?>(null)
    val nextEvent: StateFlow<CalendarEvent?> = _nextEvent.asStateFlow()

    fun hasCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun refresh() {
        if (!prefs.showCalendarAgenda() || !hasCalendarPermission()) {
            clear()
            return
        }

        synchronized(jobLock) {
            refreshJob?.cancel()
            refreshJob = scope.launch {
                if (!prefs.showCalendarAgenda() || !hasCalendarPermission()) {
                    _nextEvent.value = null
                    return@launch
                }
                val next = runCatching { queryNextEvent(clockMs()) }.getOrNull()
                if (isActive && prefs.showCalendarAgenda() && hasCalendarPermission()) {
                    _nextEvent.value = next
                }
            }
        }
    }

    fun clear() {
        synchronized(jobLock) {
            refreshJob?.cancel()
            refreshJob = null
        }
        _nextEvent.value = null
    }

    private fun queryNextEvent(nowMs: Long): CalendarEvent? {
        val windowEndMs = nowMs + LOOKAHEAD_WINDOW_MS
        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, nowMs)
        ContentUris.appendId(uriBuilder, windowEndMs)

        val selection =
            "(${CalendarContract.Instances.SELF_ATTENDEE_STATUS} IS NULL OR " +
                "${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ?)"
        val selectionArgs = arrayOf(CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED.toString())
        val sortOrder =
            "${CalendarContract.Instances.BEGIN} ASC, ${CalendarContract.Instances.END} ASC"

        val cursor = context.contentResolver.query(
            uriBuilder.build(),
            PROJECTION,
            selection,
            selectionArgs,
            sortOrder,
        ) ?: return null

        cursor.use { c ->
            val idIdx = c.getColumnIndex(CalendarContract.Instances.EVENT_ID)
            val titleIdx = c.getColumnIndex(CalendarContract.Instances.TITLE)
            val beginIdx = c.getColumnIndex(CalendarContract.Instances.BEGIN)
            val endIdx = c.getColumnIndex(CalendarContract.Instances.END)
            val allDayIdx = c.getColumnIndex(CalendarContract.Instances.ALL_DAY)
            val statusIdx = c.getColumnIndex(CalendarContract.Instances.SELF_ATTENDEE_STATUS)
            if (titleIdx < 0 || beginIdx < 0 || endIdx < 0) return null

            var best: CalendarEvent? = null
            while (c.moveToNext()) {
                val attendeeStatus = if (statusIdx >= 0 && !c.isNull(statusIdx)) {
                    c.getInt(statusIdx)
                } else {
                    CalendarContract.Attendees.ATTENDEE_STATUS_NONE
                }
                if (attendeeStatus == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue

                val title = c.getString(titleIdx)?.trim().orEmpty()
                if (title.isEmpty()) continue

                val startMs = c.getLong(beginIdx)
                val endMs = c.getLong(endIdx)
                if (endMs <= nowMs) continue

                val id = if (idIdx >= 0 && !c.isNull(idIdx)) c.getLong(idIdx) else 0L
                val allDay = if (allDayIdx >= 0 && !c.isNull(allDayIdx)) c.getInt(allDayIdx) != 0 else false

                val candidate = CalendarEvent(
                    id = id,
                    title = title,
                    startMs = startMs,
                    endMs = endMs,
                    allDay = allDay,
                )
                if (best == null ||
                    candidate.startMs < best.startMs ||
                    (candidate.startMs == best.startMs && candidate.endMs < best.endMs)
                ) {
                    best = candidate
                }
            }
            return best
        }
    }

    companion object {
        private const val LOOKAHEAD_WINDOW_MS = 24 * 60 * 60 * 1000L

        private val PROJECTION = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )

        fun formatEventSummary(
            event: CalendarEvent,
            nowMs: Long,
            is24Hour: Boolean,
            allDayLabel: String,
            nowLabel: String,
        ): String {
            val prefix = when {
                event.allDay -> allDayLabel
                event.startMs <= nowMs -> nowLabel
                else -> {
                    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
                    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(event.startMs))
                }
            }
            return "$prefix · ${event.title.trim()}"
        }
    }
}
