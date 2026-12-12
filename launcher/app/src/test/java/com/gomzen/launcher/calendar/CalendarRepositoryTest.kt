/*
 * Header Doc:
 * - Purpose: Deterministic offline Robolectric and coroutine tests for CalendarRepository formatting, permission gating, preference toggle clearing, and CalendarContract.Instances filtering.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: CalendarRepository, CalendarEvent, LauncherPrefs, CalendarContract, JUnit 4, Robolectric, AndroidX Test Core, kotlinx-coroutines-test.
 * - Public entries: CalendarRepositoryTest.
 * - Side effects: Temporarily overrides JVM default Locale/TimeZone per test (restored in @After) and registers fake Robolectric ContentProviders in memory.
 */
package com.gomzen.launcher.calendar

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.data.LauncherPrefs
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CalendarRepositoryTest {

    private lateinit var app: Application
    private lateinit var prefs: LauncherPrefs
    private lateinit var savedLocale: Locale
    private lateinit var savedTimeZone: TimeZone

    @Before
    fun setUp() {
        savedLocale = Locale.getDefault()
        savedTimeZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(app)
    }

    @After
    fun tearDown() {
        Locale.setDefault(savedLocale)
        TimeZone.setDefault(savedTimeZone)
    }

    @Test
    fun formatEventSummary_formatsUpcoming12h24hOngoingAndAllDay() {
        val startMs = utcMillis(2026, Calendar.MAY, 15, 14, 30)
        val endMs = startMs + 30 * 60_000L
        val beforeStartMs = startMs - 30 * 60_000L
        val duringEventMs = startMs + 5 * 60_000L

        val timed = CalendarEvent(
            id = 1L,
            title = "Standup",
            startMs = startMs,
            endMs = endMs,
            allDay = false,
        )

        assertEquals(
            "14:30 · Standup",
            CalendarRepository.formatEventSummary(
                event = timed,
                nowMs = beforeStartMs,
                is24Hour = true,
                allDayLabel = "All day",
                nowLabel = "Now",
            ),
        )
        assertEquals(
            "2:30 PM · Standup",
            CalendarRepository.formatEventSummary(
                event = timed,
                nowMs = beforeStartMs,
                is24Hour = false,
                allDayLabel = "All day",
                nowLabel = "Now",
            ),
        )
        assertEquals(
            "Now · Standup",
            CalendarRepository.formatEventSummary(
                event = timed,
                nowMs = startMs,
                is24Hour = true,
                allDayLabel = "All day",
                nowLabel = "Now",
            ),
        )
        assertEquals(
            "Now · Standup",
            CalendarRepository.formatEventSummary(
                event = timed,
                nowMs = duringEventMs,
                is24Hour = false,
                allDayLabel = "All day",
                nowLabel = "Now",
            ),
        )

        val allDayEvent = CalendarEvent(
            id = 2L,
            title = "Holiday",
            startMs = utcMillis(2026, Calendar.MAY, 15, 0, 0),
            endMs = utcMillis(2026, Calendar.MAY, 16, 0, 0),
            allDay = true,
        )
        assertEquals(
            "All day · Holiday",
            CalendarRepository.formatEventSummary(
                event = allDayEvent,
                nowMs = duringEventMs,
                is24Hour = true,
                allDayLabel = "All day",
                nowLabel = "Now",
            ),
        )
    }

    @Test
    fun refresh_withoutCalendarPermissionYieldsNullWithoutThrowing() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)

        val repo = CalendarRepository(
            context = app,
            prefs = prefs,
            clockMs = { utcMillis(2026, Calendar.MAY, 15, 10, 0) },
            ioDispatcher = dispatcher,
        )

        assertFalse(repo.hasCalendarPermission())
        repo.refresh()
        testScheduler.advanceUntilIdle()
        assertNull(repo.nextEvent.value)
    }

    @Test
    fun refresh_filtersDeclinedBlankAndEndedEventsAndClearsWhenAgendaDisabled() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val nowMs = utcMillis(2026, Calendar.MAY, 15, 10, 0)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

        val provider = FakeCalendarProvider {
            MatrixCursor(INSTANCE_COLUMNS).apply {
                // Declined event earlier than valid event -> must be skipped.
                addRow(
                    arrayOf<Any?>(
                        1L,
                        "Declined Meeting",
                        nowMs + 5 * 60_000L,
                        nowMs + 35 * 60_000L,
                        0,
                        CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                    ),
                )
                // Blank title -> must be skipped.
                addRow(
                    arrayOf<Any?>(
                        2L,
                        "   ",
                        nowMs + 10 * 60_000L,
                        nowMs + 40 * 60_000L,
                        0,
                        CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
                    ),
                )
                // Already ended event (endMs == nowMs) -> must be skipped.
                addRow(
                    arrayOf<Any?>(
                        3L,
                        "Past Sync",
                        nowMs - 60 * 60_000L,
                        nowMs,
                        0,
                        CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
                    ),
                )
                // Later valid upcoming event.
                addRow(
                    arrayOf<Any?>(
                        5L,
                        "Design Review",
                        nowMs + 120 * 60_000L,
                        nowMs + 180 * 60_000L,
                        0,
                        CalendarContract.Attendees.ATTENDEE_STATUS_NONE,
                    ),
                )
                // Earliest valid active/upcoming event -> must be picked.
                addRow(
                    arrayOf<Any?>(
                        4L,
                        "Standup",
                        nowMs + 30 * 60_000L,
                        nowMs + 60 * 60_000L,
                        0,
                        CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
                    ),
                )
            }
        }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)

        val repo = CalendarRepository(
            context = app,
            prefs = prefs,
            clockMs = { nowMs },
            ioDispatcher = dispatcher,
        )

        assertTrue(repo.hasCalendarPermission())
        repo.refresh()
        testScheduler.advanceUntilIdle()

        val loaded = repo.nextEvent.value
        assertNotNull(loaded)
        assertEquals(4L, loaded!!.id)
        assertEquals("Standup", loaded.title)
        assertEquals(nowMs + 30 * 60_000L, loaded.startMs)
        assertEquals(nowMs + 60 * 60_000L, loaded.endMs)
        assertFalse(loaded.allDay)

        // Turning off showCalendarAgenda clears the active event immediately on refresh.
        prefs.setShowCalendarAgenda(false)
        repo.refresh()
        testScheduler.advanceUntilIdle()
        assertNull(repo.nextEvent.value)

        // Re-enabling loads again, and clear() resets to null.
        prefs.setShowCalendarAgenda(true)
        repo.refresh()
        testScheduler.advanceUntilIdle()
        assertNotNull(repo.nextEvent.value)

        repo.clear()
        assertNull(repo.nextEvent.value)
    }

    @Test
    fun refresh_catchesProviderFailuresGracefully() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

        val failingProvider = FakeCalendarProvider {
            throw SecurityException("Calendar provider unavailable")
        }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, failingProvider)

        val repo = CalendarRepository(
            context = app,
            prefs = prefs,
            clockMs = { utcMillis(2026, Calendar.MAY, 15, 10, 0) },
            ioDispatcher = dispatcher,
        )

        repo.refresh()
        testScheduler.advanceUntilIdle()
        assertNull(repo.nextEvent.value)
    }

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply {
            clear()
            set(year, month, day, hour, minute, 0)
        }.timeInMillis

    private class FakeCalendarProvider(
        private val onQuery: () -> Cursor?,
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = onQuery()

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private companion object {
        const val PREFS_NAME = "niagara_core"
        val INSTANCE_COLUMNS = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
    }
}
