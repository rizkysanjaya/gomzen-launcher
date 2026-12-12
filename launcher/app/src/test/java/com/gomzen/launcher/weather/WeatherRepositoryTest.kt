/*
 * Header Doc:
 * - Purpose: Deterministic offline Robolectric and coroutine tests for WeatherRepository temperature/WMO helpers, manual city search, stale-cache refresh gating, and cache clearing.
 * - Used by: Gradle unit test suite (testDebugUnitTest).
 * - Dependencies: WeatherRepository, WeatherLocation, WeatherSnapshot, LauncherPrefs, JUnit 4, Robolectric, AndroidX Test Core, kotlinx-coroutines-test.
 * - Public entries: WeatherRepositoryTest.
 * - Side effects: Uses in-memory SharedPreferences ("niagara_core") and injected offline httpFetcher/clockMs/ioDispatcher seams (zero real network calls).
 */
package com.gomzen.launcher.weather

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gomzen.launcher.data.LauncherPrefs
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
class WeatherRepositoryTest {

    private lateinit var context: Context
    private lateinit var prefs: LauncherPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("niagara_core", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = LauncherPrefs(context)
    }

    // --- Pure helper tests ---

    @Test
    fun toDisplayTemp_handlesCelsiusFahrenheitRoundingAndNonFiniteGuards() {
        // Celsius rounding.
        assertEquals(0, WeatherRepository.toDisplayTemp(0.0, useFahrenheit = false))
        assertEquals(22, WeatherRepository.toDisplayTemp(22.4, useFahrenheit = false))
        assertEquals(23, WeatherRepository.toDisplayTemp(22.5, useFahrenheit = false))
        assertEquals(-4, WeatherRepository.toDisplayTemp(-3.6, useFahrenheit = false))

        // Fahrenheit conversion & rounding.
        assertEquals(32, WeatherRepository.toDisplayTemp(0.0, useFahrenheit = true))
        assertEquals(212, WeatherRepository.toDisplayTemp(100.0, useFahrenheit = true))
        assertEquals(68, WeatherRepository.toDisplayTemp(20.0, useFahrenheit = true))
        assertEquals(-40, WeatherRepository.toDisplayTemp(-40.0, useFahrenheit = true))
        assertEquals(73, WeatherRepository.toDisplayTemp(22.5, useFahrenheit = true))

        // Finite guard returns 0 for NaN, infinities, and overflow-to-infinity.
        assertEquals(0, WeatherRepository.toDisplayTemp(Double.NaN, useFahrenheit = false))
        assertEquals(0, WeatherRepository.toDisplayTemp(Double.NaN, useFahrenheit = true))
        assertEquals(0, WeatherRepository.toDisplayTemp(Double.POSITIVE_INFINITY, useFahrenheit = false))
        assertEquals(0, WeatherRepository.toDisplayTemp(Double.NEGATIVE_INFINITY, useFahrenheit = true))
        assertEquals(0, WeatherRepository.toDisplayTemp(Double.MAX_VALUE, useFahrenheit = true))
    }

    @Test
    fun formatTemp_andFormatTempWithUnit_formatDegreesConsistently() {
        assertEquals("21°", WeatherRepository.formatTemp(21.4, useFahrenheit = false))
        assertEquals("32°", WeatherRepository.formatTemp(0.0, useFahrenheit = true))
        assertEquals("0°", WeatherRepository.formatTemp(Double.NaN, useFahrenheit = false))

        assertEquals("21°C", WeatherRepository.formatTempWithUnit(21.4, useFahrenheit = false))
        assertEquals("32°F", WeatherRepository.formatTempWithUnit(0.0, useFahrenheit = true))
        assertEquals("0°F", WeatherRepository.formatTempWithUnit(Double.POSITIVE_INFINITY, useFahrenheit = true))
    }

    @Test
    fun conditionLabel_mapsAllWmoCodeBucketsAndUnknownFallback() {
        assertEquals("Clear", WeatherRepository.conditionLabel(0))
        assertEquals("Mainly clear", WeatherRepository.conditionLabel(1))
        assertEquals("Partly cloudy", WeatherRepository.conditionLabel(2))
        assertEquals("Overcast", WeatherRepository.conditionLabel(3))
        assertEquals("Foggy", WeatherRepository.conditionLabel(45))
        assertEquals("Foggy", WeatherRepository.conditionLabel(48))
        assertEquals("Drizzle", WeatherRepository.conditionLabel(51))
        assertEquals("Drizzle", WeatherRepository.conditionLabel(55))
        assertEquals("Drizzle", WeatherRepository.conditionLabel(57))
        assertEquals("Rain", WeatherRepository.conditionLabel(61))
        assertEquals("Rain", WeatherRepository.conditionLabel(65))
        assertEquals("Rain", WeatherRepository.conditionLabel(67))
        assertEquals("Snow", WeatherRepository.conditionLabel(71))
        assertEquals("Snow", WeatherRepository.conditionLabel(75))
        assertEquals("Snow", WeatherRepository.conditionLabel(77))
        assertEquals("Showers", WeatherRepository.conditionLabel(80))
        assertEquals("Showers", WeatherRepository.conditionLabel(82))
        assertEquals("Snow showers", WeatherRepository.conditionLabel(85))
        assertEquals("Snow showers", WeatherRepository.conditionLabel(86))
        assertEquals("Thunderstorm", WeatherRepository.conditionLabel(95))
        assertEquals("Thunderstorm", WeatherRepository.conditionLabel(96))
        assertEquals("Thunderstorm", WeatherRepository.conditionLabel(99))

        // Unmapped WMO codes fall back safely to "Cloudy".
        assertEquals("Cloudy", WeatherRepository.conditionLabel(-1))
        assertEquals("Cloudy", WeatherRepository.conditionLabel(10))
        assertEquals("Cloudy", WeatherRepository.conditionLabel(50))
        assertEquals("Cloudy", WeatherRepository.conditionLabel(100))
    }

    // --- Offline integration tests ---

    @Test
    fun setManualCity_parsesGeocodingAndForecastAndPersistsLocationAndCache() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val nowMs = 1_700_000_000_000L
        val requestedUrls = mutableListOf<String>()

        val repo = WeatherRepository(
            context = context,
            prefs = prefs,
            clockMs = { nowMs },
            httpFetcher = { url ->
                requestedUrls += url
                when {
                    url.contains("geocoding-api.open-meteo.com") -> GEOCODING_TOKYO_JSON
                    url.contains("api.open-meteo.com/v1/forecast") -> forecastJson(
                        tempC = 23.4,
                        apparentC = 22.1,
                        weatherCode = 2,
                        isDay = 1,
                        highC = 26.0,
                        lowC = 18.5,
                    )
                    else -> error("Unexpected URL: $url")
                }
            },
            ioDispatcher = dispatcher,
        )

        val result = repo.setManualCity("  Tokyo  ")
        assertTrue(result.isSuccess)
        val snapshot = result.getOrThrow()

        assertEquals(23.4, snapshot.tempC, 0.0001)
        assertEquals(22.1, snapshot.apparentTempC, 0.0001)
        assertEquals(26.0, snapshot.highC, 0.0001)
        assertEquals(18.5, snapshot.lowC, 0.0001)
        assertEquals(2, snapshot.weatherCode)
        assertTrue(snapshot.isDay)
        assertEquals("Tokyo", snapshot.cityName)
        assertEquals(nowMs, snapshot.fetchedAtMs)

        assertEquals(snapshot, repo.weather.value)
        assertFalse(repo.isLoading.value)
        assertEquals(
            WeatherLocation(lat = 35.6762, lon = 139.6503, cityName = "Tokyo", isManual = true),
            prefs.weatherLocation(),
        )
        assertEquals(snapshot, prefs.cachedWeather())
        assertEquals(2, requestedUrls.size)
        assertTrue(requestedUrls[0].contains("name=Tokyo"))
        assertTrue(requestedUrls[1].contains("latitude=35.6762"))
    }

    @Test
    fun setManualCity_emptyGeocodingReturnsCityNotFoundAndPreservesSavedLocation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val existingLoc = WeatherLocation(48.8566, 2.3522, "Paris", isManual = true)
        val existingSnap = WeatherSnapshot(19.0, 18.0, 22.0, 14.0, 1, true, "Paris", 1_000_000L)
        prefs.setWeatherLocation(existingLoc)
        prefs.setCachedWeather(existingSnap)

        val repo = WeatherRepository(
            context = context,
            prefs = prefs,
            clockMs = { 2_000_000L },
            httpFetcher = { """{"results":[]}""" },
            ioDispatcher = dispatcher,
        )

        val result = repo.setManualCity("Atlantis")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is WeatherRepository.CityNotFoundException)
        assertFalse(repo.isLoading.value)
        assertEquals(existingLoc, prefs.weatherLocation())
        assertEquals(existingSnap, prefs.cachedWeather())
        assertEquals(existingSnap, repo.weather.value)
    }

    @Test
    fun setManualCity_httpErrorDuringForecastDoesNotOverwriteSavedLocation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val existingLoc = WeatherLocation(51.5072, -0.1276, "London", isManual = true)
        val existingSnap = WeatherSnapshot(15.0, 14.0, 17.0, 11.0, 61, true, "London", 1_000_000L)
        prefs.setWeatherLocation(existingLoc)
        prefs.setCachedWeather(existingSnap)

        val repo = WeatherRepository(
            context = context,
            prefs = prefs,
            clockMs = { 2_000_000L },
            httpFetcher = { url ->
                if (url.contains("geocoding-api.open-meteo.com")) {
                    GEOCODING_TOKYO_JSON
                } else {
                    throw IllegalStateException("HTTP 503 from weather service")
                }
            },
            ioDispatcher = dispatcher,
        )

        val result = repo.setManualCity("Tokyo")
        assertTrue(result.isFailure)
        assertFalse(repo.isLoading.value)
        assertEquals(existingLoc, prefs.weatherLocation())
        assertEquals(existingSnap, prefs.cachedWeather())
        assertEquals(existingSnap, repo.weather.value)
    }

    @Test
    fun setManualCity_blankQueryFailsWithoutNetworkCall() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var networkCalls = 0
        val repo = WeatherRepository(
            context = context,
            prefs = prefs,
            httpFetcher = {
                networkCalls++
                GEOCODING_TOKYO_JSON
            },
            ioDispatcher = dispatcher,
        )

        val result = repo.setManualCity("   ")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, networkCalls)
    }

    @Test
    fun refreshIfStale_skipsFreshCacheAndFetchesWhenStaleOrForced() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val baseTime = 10_000_000L
        var nowMs = baseTime + 29 * 60_000L // 29 minutes (< 30 min stale threshold)
        var fetchCount = 0

        val manualLoc = WeatherLocation(35.6762, 139.6503, "Tokyo", isManual = true)
        val initialSnap = WeatherSnapshot(20.0, 19.5, 24.0, 16.0, 0, true, "Tokyo", baseTime)
        prefs.setWeatherLocation(manualLoc)
        prefs.setCachedWeather(initialSnap)

        val repo = WeatherRepository(
            context = context,
            prefs = prefs,
            clockMs = { nowMs },
            httpFetcher = {
                fetchCount++
                forecastJson(
                    tempC = 20.0 + fetchCount,
                    apparentC = 19.0 + fetchCount,
                    weatherCode = 1,
                    isDay = 1,
                    highC = 25.0,
                    lowC = 17.0,
                )
            },
            ioDispatcher = dispatcher,
        )

        // 1. Fresh cache (< 30 min) -> must skip network.
        repo.refreshIfStale(force = false)
        testScheduler.advanceUntilIdle()
        assertEquals(0, fetchCount)
        assertEquals(initialSnap, repo.weather.value)

        // 2. Cache age == 30 min -> stale, must fetch.
        nowMs = baseTime + 30 * 60_000L
        repo.refreshIfStale(force = false)
        testScheduler.advanceUntilIdle()
        assertEquals(1, fetchCount)
        assertEquals(21.0, repo.weather.value!!.tempC, 0.0001)
        assertEquals(nowMs, repo.weather.value!!.fetchedAtMs)
        assertEquals(repo.weather.value, prefs.cachedWeather())

        // 3. Fresh again (only 5 min old), but force = true -> must fetch.
        nowMs += 5 * 60_000L
        repo.refreshIfStale(force = true)
        testScheduler.advanceUntilIdle()
        assertEquals(2, fetchCount)
        assertEquals(22.0, repo.weather.value!!.tempC, 0.0001)
        assertEquals(nowMs, repo.weather.value!!.fetchedAtMs)

        // 4. Weather disabled in prefs -> even force = true skips network.
        prefs.setShowWeather(false)
        repo.refreshIfStale(force = true)
        testScheduler.advanceUntilIdle()
        assertEquals(2, fetchCount)
    }

    @Test
    fun clearCache_clearsFlowAndPersistedCacheWhileKeepingSavedLocation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val savedLoc = WeatherLocation(35.6762, 139.6503, "Tokyo", isManual = true)
        val savedSnap = WeatherSnapshot(25.0, 26.0, 28.0, 20.0, 0, true, "Tokyo", 5_000_000L)
        prefs.setWeatherLocation(savedLoc)
        prefs.setCachedWeather(savedSnap)

        val repo = WeatherRepository(
            context = context,
            prefs = prefs,
            httpFetcher = { error("Should not call network") },
            ioDispatcher = dispatcher,
        )

        assertNotNull(repo.weather.value)
        assertNotNull(prefs.cachedWeather())

        repo.clearCache()

        assertNull(repo.weather.value)
        assertNull(prefs.cachedWeather())
        assertEquals(savedLoc, prefs.weatherLocation())
    }

    private companion object {
        const val GEOCODING_TOKYO_JSON =
            """{"results":[{"name":"Tokyo","latitude":35.6762,"longitude":139.6503}]}"""

        fun forecastJson(
            tempC: Double,
            apparentC: Double,
            weatherCode: Int,
            isDay: Int,
            highC: Double,
            lowC: Double,
        ): String =
            """{"current":{"temperature_2m":$tempC,"apparent_temperature":$apparentC,"weather_code":$weatherCode,"is_day":$isDay},"daily":{"temperature_2m_max":[$highC],"temperature_2m_min":[$lowC]}}"""
    }
}
