package com.afdalah.headunit.weather

import android.location.Location
import com.afdalah.headunit.BuildConfig
import com.afdalah.headunit.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Outside temperature, the next hours' forecast (for the map's weather pill) and air quality (US AQI) at the car's
 * GPS position, from Open-Meteo (free, no API key). Polled every 15 minutes, only while a head-unit mode runs.
 * [forecastAt] looks up another place (a trip's destination).
 */
class WeatherRepository(
    private val location: StateFlow<Location?>,
    private val scope: CoroutineScope,
) {
    private val _outsideC = MutableStateFlow<Float?>(null)
    val outsideC: StateFlow<Float?> = _outsideC.asStateFlow()

    /** US AQI (0-500) at the car's position. */
    private val _aqi = MutableStateFlow<Int?>(null)
    val aqi: StateFlow<Int?> = _aqi.asStateFlow()

    /** Current conditions and the next 12 hours here. */
    data class Forecast(val currentCode: Int, val tempC: Float, val hours: List<ForecastHour>)

    private val _forecast = MutableStateFlow<Forecast?>(null)
    val forecast: StateFlow<Forecast?> = _forecast.asStateFlow()

    private var job: Job? = null
    private val json = Json { ignoreUnknownKeys = true }

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                val loc = location.filterNotNull().first()
                val fc = withContext(Dispatchers.IO) { fetchForecast(loc.latitude, loc.longitude) }
                val temp = fc?.tempC
                val aqi = withContext(Dispatchers.IO) { fetchAqi(loc.latitude, loc.longitude) }
                if (fc != null) {
                    _forecast.value = fc
                    _outsideC.value = fc.tempC
                }
                if (aqi != null) _aqi.value = aqi
                delay(if (temp != null && aqi != null) REFRESH_MS else RETRY_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** The forecast at another place (a trip's destination), or null without network. */
    suspend fun forecastAt(lat: Double, lon: Double): Forecast? = withContext(Dispatchers.IO) { fetchForecast(lat, lon) }

    private fun fetchForecast(lat: Double, lon: Double): Forecast? = runCatching {
        val r = json.decodeFromString<WeatherResponse>(
            get(
                "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,weather_code" +
                    "&hourly=weather_code,precipitation_probability,is_day&forecast_hours=12&timezone=auto",
                lat, lon,
            ),
        )
        val h = r.hourly
        Forecast(
            r.current.weatherCode, r.current.temperature,
            h.time.indices.map { i ->
                ForecastHour(
                    java.time.LocalDateTime.parse(h.time[i]), h.weatherCode.getOrNull(i) ?: 0,
                    h.rainChance.getOrNull(i) ?: 0, (h.isDay.getOrNull(i) ?: 1) == 1,
                )
            },
        )
    }.onFailure { Log.w("Weather lookup failed: ${it.message}") }.getOrNull()

    private fun fetchAqi(lat: Double, lon: Double): Int? = runCatching {
        json.decodeFromString<AirResponse>(
            get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.3f&longitude=%.3f&current=us_aqi", lat, lon),
        ).current.usAqi?.roundToInt()
    }.onFailure { Log.w("Air quality lookup failed: ${it.message}") }.getOrNull()

    private fun get(format: String, lat: Double, lon: Double): String {
        val conn = URL(String.format(Locale.US, format, lat, lon)).openConnection() as HttpURLConnection
        conn.connectTimeout = 6_000
        conn.readTimeout = 8_000
        conn.setRequestProperty("User-Agent", "HeadUnit/${BuildConfig.VERSION_NAME} (personal car launcher)")
        return try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    @Serializable private data class WeatherResponse(val current: WeatherCurrent, val hourly: Hourly)
    @Serializable private data class WeatherCurrent(
        @SerialName("temperature_2m") val temperature: Float,
        @SerialName("weather_code") val weatherCode: Int = 0,
    )
    @Serializable private data class Hourly(
        val time: List<String> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        @SerialName("precipitation_probability") val rainChance: List<Int?> = emptyList(),
        @SerialName("is_day") val isDay: List<Int?> = emptyList(),
    )
    @Serializable private data class AirResponse(val current: AirCurrent)
    @Serializable private data class AirCurrent(@SerialName("us_aqi") val usAqi: Float? = null)

    private companion object {
        const val REFRESH_MS = 15 * 60_000L
        const val RETRY_MS = 60_000L
    }
}
