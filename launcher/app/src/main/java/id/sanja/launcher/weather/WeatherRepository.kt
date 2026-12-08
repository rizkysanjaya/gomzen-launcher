/*
 * Header Doc:
 * - Purpose: Fetches and caches lightweight weather forecasts via Open-Meteo using device location or manual city search.
 * - Used by: LauncherApp (Koin), HomeActivity, HomeAdapter, WeatherDialog, LauncherPrefs.
 * - Dependencies: LauncherPrefs, LocationManager, Geocoder, Open-Meteo HTTPS APIs, kotlinx.coroutines.
 * - Public entries: WeatherLocation, WeatherSnapshot, WeatherRepository (weather, isLoading, hasLocationPermission, refreshIfStale, setManualCity, useDeviceLocation, formatTemp, formatTempWithUnit, conditionLabel).
 * - Side effects: Performs HTTPS network calls, reads coarse location / Geocoder, persists location and cached weather in LauncherPrefs.
 */
package id.sanja.launcher.weather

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
import id.sanja.launcher.data.LauncherPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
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
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val locationExecutor = Executors.newSingleThreadExecutor()

    private val _weather = MutableStateFlow(prefs.cachedWeather())
    val weather: StateFlow<WeatherSnapshot?> = _weather.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun refreshIfStale(force: Boolean = false) {
        if (!prefs.showWeather() || _isLoading.value) return
        val cached = _weather.value
        val savedLoc = prefs.weatherLocation()
        val ageMs = if (cached != null) System.currentTimeMillis() - cached.fetchedAtMs else Long.MAX_VALUE
        val locationMatches = cached != null && (savedLoc == null || cached.cityName == savedLoc.cityName)
        if (!force && locationMatches && ageMs in 0 until STALE_MS) return

        scope.launch {
            _isLoading.value = true
            try {
                val target = resolveRefreshTarget(savedLoc)
                if (target != null) {
                    runCatching { fetchForecast(target.lat, target.lon, target.cityName) }
                        .onSuccess { snapshot ->
                            prefs.setCachedWeather(snapshot)
                            _weather.value = snapshot
                        }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    suspend fun setManualCity(query: String): Result<WeatherSnapshot> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("City query is empty"))
        }
        _isLoading.value = true
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val geoJson = httpGet(
                "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json",
            )
            val results = JSONObject(geoJson).optJSONArray("results")
            if (results == null || results.length() == 0) {
                return@withContext Result.failure(CityNotFoundException())
            }
            val first = results.getJSONObject(0)
            val lat = first.getDouble("latitude")
            val lon = first.getDouble("longitude")
            val cityName = first.optString("name", trimmed).ifBlank { trimmed }

            val location = WeatherLocation(lat = lat, lon = lon, cityName = cityName, isManual = true)
            prefs.setWeatherLocation(location)

            val snapshot = fetchForecast(lat, lon, cityName)
            prefs.setCachedWeather(snapshot)
            _weather.value = snapshot
            Result.success(snapshot)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            _isLoading.value = false
        }
    }

    suspend fun useDeviceLocation(): Result<WeatherSnapshot> = withContext(Dispatchers.IO) {
        if (!hasLocationPermission()) {
            return@withContext Result.failure(SecurityException("Missing location permission"))
        }
        _isLoading.value = true
        try {
            val loc = resolveDeviceLocation()
                ?: return@withContext Result.failure(LocationUnavailableException())
            val city = reverseGeocodeCity(loc.latitude, loc.longitude)
            val saved = WeatherLocation(
                lat = loc.latitude,
                lon = loc.longitude,
                cityName = city,
                isManual = false,
            )
            prefs.setWeatherLocation(saved)
            val snapshot = fetchForecast(saved.lat, saved.lon, saved.cityName)
            prefs.setCachedWeather(snapshot)
            _weather.value = snapshot
            Result.success(snapshot)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            _isLoading.value = false
        }
    }

    fun clearCache() {
        _weather.value = null
    }

    private suspend fun resolveRefreshTarget(saved: WeatherLocation?): WeatherLocation? {
        if (saved != null && saved.isManual) return saved
        if (hasLocationPermission()) {
            val deviceLoc = resolveDeviceLocation()
            if (deviceLoc != null) {
                val city = reverseGeocodeCity(deviceLoc.latitude, deviceLoc.longitude)
                return WeatherLocation(
                    lat = deviceLoc.latitude,
                    lon = deviceLoc.longitude,
                    cityName = city,
                    isManual = false,
                ).also { prefs.setWeatherLocation(it) }
            }
        }
        return saved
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

        val now = System.currentTimeMillis()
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
        if (!Geocoder.isPresent()) return DEFAULT_LOCAL_NAME
        val geocoder = Geocoder(context, Locale.getDefault())
        val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(3_000L) {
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
            @Suppress("DEPRECATION")
            runCatching { geocoder.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
        }
        return address?.locality?.takeIf { it.isNotBlank() }
            ?: address?.subAdminArea?.takeIf { it.isNotBlank() }
            ?: address?.adminArea?.takeIf { it.isNotBlank() }
            ?: DEFAULT_LOCAL_NAME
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
            fetchedAtMs = System.currentTimeMillis(),
        )
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpsURLConnection).apply {
            connectTimeout = HTTP_TIMEOUT_MS
            readTimeout = HTTP_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "GomzenLauncher/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code from weather service")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    class CityNotFoundException : Exception("City not found")

    class LocationUnavailableException : Exception("Location unavailable")

    companion object {
        private const val STALE_MS = 30 * 60 * 1000L
        private const val HTTP_TIMEOUT_MS = 8_000
        private const val LOCATION_TIMEOUT_MS = 6_000L
        private const val DEFAULT_LOCAL_NAME = "Local"

        fun toDisplayTemp(tempC: Double, useFahrenheit: Boolean): Int {
            val value = if (useFahrenheit) tempC * 9.0 / 5.0 + 32.0 else tempC
            return value.roundToInt()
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
    }
}
