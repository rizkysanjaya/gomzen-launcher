/*
 * Header Doc:
 * - Purpose: Fetches and caches lightweight weather forecasts via Open-Meteo using serialized requests, bounded HTTPS reads, locale-aware geocoding, localized condition/fallback labels, and device location or manual city search.
 * - Used by: LauncherApp (Koin), HomeActivity, HomeAdapter, WeatherDialog, LauncherPrefs, WeatherRepositoryTest.
 * - Dependencies: com.gomzen.launcher.R, LauncherPrefs, LocationManager, Geocoder, Open-Meteo HTTPS APIs, kotlinx.coroutines, kotlinx.coroutines.CoroutineDispatcher, kotlinx.coroutines.sync.Mutex.
 * - Public entries: WeatherLocation, WeatherSnapshot, WeatherRepository (optional clockMs/httpFetcher/ioDispatcher test seams; weather, isLoading, hasLocationPermission, refreshIfStale, setManualCity, useDeviceLocation, clearCache, toDisplayTemp, formatTemp, formatTempWithUnit, conditionLabel(weatherCode), conditionLabel(context, weatherCode)).
 * - Side effects: Performs bounded HTTPS network calls on ioDispatcher (default Dispatchers.IO, or injected httpFetcher), reads coarse location / Geocoder with timeouts, persists location and cached weather in LauncherPrefs.
 */
package com.gomzen.launcher.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.gomzen.launcher.R
import com.gomzen.launcher.data.LauncherPrefs
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class WeatherLocation(
    val lat: Double,
    val lon: Double,
    val cityName: String,
    val isManual: Boolean,
)

data class WeatherSnapshot(
    val tempC: Double,
    val apparentTempC: Double,
    val highC: Double,
    val lowC: Double,
    val weatherCode: Int,
    val isDay: Boolean,
    val cityName: String,
    val fetchedAtMs: Long,
)

class WeatherRepository(
    private val context: Context,
    private val prefs: LauncherPrefs,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val httpFetcher: ((String) -> String)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val fetchMutex = Mutex()
    private val jobLock = Any()
    private var refreshJob: Job? = null

    private val locationExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WeatherLocation").apply { isDaemon = true }
    }
    private val geocoderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WeatherGeocoder").apply { isDaemon = true }
    }

    private val _weather = MutableStateFlow(prefs.cachedWeather())
    val weather: StateFlow<WeatherSnapshot?> = _weather.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun refreshIfStale(force: Boolean = false) {
        if (!prefs.showWeather()) return
        if (!force && fetchMutex.isLocked) return

        synchronized(jobLock) {
            if (force) {
                refreshJob?.cancel()
            } else if (refreshJob?.isActive == true) {
                return
            }
            refreshJob = scope.launch {
                fetchMutex.withLock {
                    if (!prefs.showWeather()) return@withLock
                    val cached = _weather.value
                    val savedLoc = prefs.weatherLocation()
                    val ageMs = if (cached != null) clockMs() - cached.fetchedAtMs else Long.MAX_VALUE
                    val locationMatches = cached != null && (savedLoc == null || cached.cityName == savedLoc.cityName)
                    if (!force && locationMatches && ageMs in 0 until STALE_MS) return@withLock

                    _isLoading.value = true
                    try {
                        val (target, shouldPersistTarget) = resolveRefreshTarget(savedLoc)
                        if (target != null && isActive) {
                            runCatching { fetchForecast(target.lat, target.lon, target.cityName) }
                                .onSuccess { snapshot ->
                                    if (isActive) {
                                        if (shouldPersistTarget) {
                                            prefs.setWeatherLocation(target)
                                        }
                                        prefs.setCachedWeather(snapshot)
                                        _weather.value = snapshot
                                    }
                                }
                        }
                    } finally {
                        _isLoading.value = false
                    }
                }
            }
        }
    }

    suspend fun setManualCity(query: String): Result<WeatherSnapshot> = withContext(ioDispatcher) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("City query is empty"))
        }
        synchronized(jobLock) { refreshJob?.cancel() }
        fetchMutex.withLock {
            _isLoading.value = true
            try {
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                val language = Locale.getDefault().language.ifBlank { "en" }
                val geoJson = httpGet(
                    "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=$language&format=json",
                )
                val results = JSONObject(geoJson).optJSONArray("results")
                if (results == null || results.length() == 0) {
                    return@withLock Result.failure(CityNotFoundException())
                }
                val first = results.getJSONObject(0)
                val lat = first.getDouble("latitude")
                val lon = first.getDouble("longitude")
                if (!lat.isFinite() || !lon.isFinite()) {
                    return@withLock Result.failure(CityNotFoundException())
                }
                val cityName = first.optString("name", trimmed).ifBlank { trimmed }

                val location = WeatherLocation(lat = lat, lon = lon, cityName = cityName, isManual = true)
                val snapshot = fetchForecast(lat, lon, cityName)
                prefs.setWeatherLocation(location)
                prefs.setCachedWeather(snapshot)
                _weather.value = snapshot
                Result.success(snapshot)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                _isLoading.value = false
            }
        }
    }

    suspend fun useDeviceLocation(): Result<WeatherSnapshot> = withContext(ioDispatcher) {
        if (!hasLocationPermission()) {
            return@withContext Result.failure(SecurityException("Missing location permission"))
        }
        synchronized(jobLock) { refreshJob?.cancel() }
        fetchMutex.withLock {
            _isLoading.value = true
            try {
                val loc = resolveDeviceLocation()
                    ?: return@withLock Result.failure(LocationUnavailableException())
                val city = reverseGeocodeCity(loc.latitude, loc.longitude)
                val saved = WeatherLocation(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    cityName = city,
                    isManual = false,
                )
                val snapshot = fetchForecast(saved.lat, saved.lon, saved.cityName)
                prefs.setWeatherLocation(saved)
                prefs.setCachedWeather(snapshot)
                _weather.value = snapshot
                Result.success(snapshot)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun clearCache() {
        prefs.setCachedWeather(null)
        _weather.value = null
    }

    private suspend fun resolveRefreshTarget(saved: WeatherLocation?): Pair<WeatherLocation?, Boolean> {
        if (saved != null && saved.isManual) return saved to false
        if (hasLocationPermission()) {
            val deviceLoc = resolveDeviceLocation()
            if (deviceLoc != null) {
                val city = reverseGeocodeCity(deviceLoc.latitude, deviceLoc.longitude)
                return WeatherLocation(
                    lat = deviceLoc.latitude,
                    lon = deviceLoc.longitude,
                    cityName = city,
                    isManual = false,
                ) to true
            }
        }
        return saved to false
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveDeviceLocation(): Location? {
        if (!hasLocationPermission()) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }

        var bestLast: Location? = null
        for (provider in providers) {
            val candidate = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (bestLast == null || candidate.time > bestLast.time) {
                bestLast = candidate
            }
        }

        val now = clockMs()
        if (bestLast != null && now - bestLast.time in 0 until STALE_MS) {
            return bestLast
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for (provider in providers) {
                if (provider == LocationManager.PASSIVE_PROVIDER) continue
                val enabled = runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
                if (!enabled) continue
                val fresh = requestCurrentLocationApi30(lm, provider)
                if (fresh != null) return fresh
            }
        }
        return bestLast
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestCurrentLocationApi30(lm: LocationManager, provider: String): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    lm.getCurrentLocation(provider, signal, locationExecutor) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private suspend fun reverseGeocodeCity(lat: Double, lon: Double): String {
        val localFallback = context.getString(R.string.weather_local_fallback)
        if (!Geocoder.isPresent()) return localFallback
        val geocoder = Geocoder(context, Locale.getDefault())
        val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(GEOCODER_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        geocoder.getFromLocation(lat, lon, 1) { list ->
                            if (cont.isActive) cont.resume(list.firstOrNull())
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        } else {
            withTimeoutOrNull(GEOCODER_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val future = geocoderExecutor.submit {
                        @Suppress("DEPRECATION")
                        val result = runCatching {
                            geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
                        }.getOrNull()
                        if (cont.isActive) cont.resume(result)
                    }
                    cont.invokeOnCancellation { future.cancel(true) }
                }
            }
        }
        return address?.locality?.takeIf { it.isNotBlank() }
            ?: address?.subAdminArea?.takeIf { it.isNotBlank() }
            ?: address?.adminArea?.takeIf { it.isNotBlank() }
            ?: localFallback
    }

    private fun fetchForecast(lat: Double, lon: Double, cityName: String): WeatherSnapshot {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,apparent_temperature,weather_code,is_day" +
                "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto",
            lat,
            lon,
        )
        val json = JSONObject(httpGet(url))
        val current = json.getJSONObject("current")
        val daily = json.optJSONObject("daily")
        val tempC = current.getDouble("temperature_2m")
        val apparentC = current.optDouble("apparent_temperature", tempC)
        val weatherCode = current.optInt("weather_code", 0)
        val isDay = current.optInt("is_day", 1) == 1
        val highC = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, tempC) ?: tempC
        val lowC = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, tempC) ?: tempC

        return WeatherSnapshot(
            tempC = tempC,
            apparentTempC = apparentC,
            highC = highC,
            lowC = lowC,
            weatherCode = weatherCode,
            isDay = isDay,
            cityName = cityName,
            fetchedAtMs = clockMs(),
        )
    }

    private fun httpGet(urlString: String): String {
        httpFetcher?.let { return it(urlString) }
        val conn = (URL(urlString).openConnection() as HttpsURLConnection).apply {
            connectTimeout = HTTP_TIMEOUT_MS
            readTimeout = HTTP_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "GomzenLauncher/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                runCatching { conn.errorStream?.close() }
                throw IllegalStateException("HTTP $code from weather service")
            }
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_RESPONSE_BYTES) {
                throw IllegalStateException("Weather response too large: $contentLength bytes")
            }
            return conn.inputStream.use { input ->
                readBoundedUtf8(input, MAX_RESPONSE_BYTES)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Weather response exceeded $maxBytes bytes")
            }
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    class CityNotFoundException : Exception("City not found")

    class LocationUnavailableException : Exception("Location unavailable")

    companion object {
        private const val STALE_MS = 30 * 60 * 1000L
        private const val HTTP_TIMEOUT_MS = 8_000
        private const val LOCATION_TIMEOUT_MS = 6_000L
        private const val GEOCODER_TIMEOUT_MS = 3_000L
        private const val MAX_RESPONSE_BYTES = 512 * 1024

        fun toDisplayTemp(tempC: Double, useFahrenheit: Boolean): Int {
            if (!tempC.isFinite()) return 0
            val value = if (useFahrenheit) tempC * 9.0 / 5.0 + 32.0 else tempC
            return if (value.isFinite()) value.roundToInt() else 0
        }

        fun formatTemp(tempC: Double, useFahrenheit: Boolean): String =
            "${toDisplayTemp(tempC, useFahrenheit)}°"

        fun formatTempWithUnit(tempC: Double, useFahrenheit: Boolean): String =
            "${toDisplayTemp(tempC, useFahrenheit)}°${if (useFahrenheit) "F" else "C"}"

        fun conditionLabel(weatherCode: Int): String = when (weatherCode) {
            0 -> "Clear"
            1 -> "Mainly clear"
            2 -> "Partly cloudy"
            3 -> "Overcast"
            45, 48 -> "Foggy"
            in 51..57 -> "Drizzle"
            in 61..67 -> "Rain"
            in 71..77 -> "Snow"
            in 80..82 -> "Showers"
            85, 86 -> "Snow showers"
            in 95..99 -> "Thunderstorm"
            else -> "Cloudy"
        }

        fun conditionLabel(context: Context, weatherCode: Int): String {
            val resId = when (weatherCode) {
                0, 1 -> R.string.weather_cond_clear
                2 -> R.string.weather_cond_partly_cloudy
                45, 48 -> R.string.weather_cond_foggy
                in 51..57 -> R.string.weather_cond_drizzle
                in 61..67 -> R.string.weather_cond_rain
                in 71..77, 85, 86 -> R.string.weather_cond_snow
                in 80..82 -> R.string.weather_cond_showers
                in 95..99 -> R.string.weather_cond_thunderstorm
                else -> R.string.weather_cond_cloudy
            }
            return context.getString(resId)
        }
    }
}
