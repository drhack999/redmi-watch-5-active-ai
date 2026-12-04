package dev.slava.watchai.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class OpenMeteoCurrent(
    val temperatureC: Int,
    val humidityPct: Int,
    val windBeaufort: Int,
    val pressureHpa: Float,
    val xiaomiCondition: Int,
    val wmoCode: Int
)

data class CityCoords(
    val name: String,
    val lat: Double,
    val lon: Double
)

object WeatherSyncClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun fetchCurrentWeather(lat: Double, lon: Double): OpenMeteoCurrent = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,surface_pressure" +
            "&wind_speed_unit=ms&timezone=auto"
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.bytes()?.toString(Charsets.UTF_8).orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Open-Meteo HTTP ${resp.code}")
            }
            val current = JSONObject(raw).getJSONObject("current")
            val temp = current.getDouble("temperature_2m").roundToInt()
            val humidity = current.optDouble("relative_humidity_2m", 50.0).roundToInt().coerceIn(0, 100)
            val wmo = current.optInt("weather_code", 0)
            val windMs = current.optDouble("wind_speed_10m", 0.0)
            val pressure = current.optDouble("surface_pressure", 1013.0).toFloat()

            OpenMeteoCurrent(
                temperatureC = temp,
                humidityPct = humidity,
                windBeaufort = windMsToBeaufort(windMs),
                pressureHpa = pressure,
                xiaomiCondition = wmoToXiaomiCondition(wmo),
                wmoCode = wmo
            )
        }
    }

    suspend fun geocodeCity(query: String): CityCoords? = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext null
        val encoded = URLEncoder.encode(clean, Charsets.UTF_8.name())
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=ru&format=json"
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.bytes()?.toString(Charsets.UTF_8).orEmpty()
            if (!resp.isSuccessful) return@withContext null
            val results = JSONObject(raw).optJSONArray("results") ?: return@withContext null
            if (results.length() == 0) return@withContext null
            val first = results.getJSONObject(0)
            val name = first.optString("name", clean)
            val lat = first.optDouble("latitude", Double.NaN)
            val lon = first.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return@withContext null
            CityCoords(name = name, lat = lat, lon = lon)
        }
    }

    fun wmoToXiaomiCondition(wmo: Int): Int = when (wmo) {
        0 -> 0 // Clear
        1, 2 -> 1 // Partly cloudy
        3 -> 2 // Overcast
        45, 48 -> 18 // Fog
        51, 53, 55, 61, 80 -> 6 // Light / shower rain
        63, 81 -> 7 // Moderate rain
        65, 82 -> 8 // Heavy rain
        56, 57, 66, 67, 77 -> 5 // Sleet / hail
        71, 73, 75, 85, 86 -> 13 // Snow
        95, 96, 99 -> 4 // Thunderstorm
        else -> 1
    }

    private fun windMsToBeaufort(ms: Double): Int = when {
        ms < 0.3 -> 0
        ms < 1.6 -> 1
        ms < 3.4 -> 2
        ms < 5.5 -> 3
        ms < 8.0 -> 4
        ms < 10.8 -> 5
        ms < 13.9 -> 6
        ms < 17.2 -> 7
        ms < 20.8 -> 8
        ms < 24.5 -> 9
        ms < 28.5 -> 10
        ms < 32.7 -> 11
        else -> 12
    }
}
