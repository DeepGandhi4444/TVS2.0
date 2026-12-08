package com.tvs2.nav.features

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Immutable
data class WeatherSnapshot(
    val temperatureC: Int = 0,
    val conditionLabel: String = "Clear",
    val fetchedAtMs: Long = 0L,
    val available: Boolean = false,
)

/**
 * Fetches current ambient weather at the rider's location via Open-Meteo (no API key required),
 * feeding `0x5B 0x4A` byte `4` and `0x5B 0x5D` climate frames on the Raider cluster.
 */
class WeatherSyncClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build(),
) {
    private val _weather = MutableStateFlow(WeatherSnapshot())
    val weather: StateFlow<WeatherSnapshot> = _weather.asStateFlow()

    suspend fun refreshIfStale(lat: Double, lon: Double, force: Boolean = false): WeatherSnapshot {
        val current = _weather.value
        val now = System.currentTimeMillis()
        if (!force && current.available && now - current.fetchedAtMs < CACHE_TTL_MS) {
            return current
        }

        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                val url =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code"
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body?.string().orEmpty()
                    val curr = JSONObject(body).optJSONObject("current") ?: return@runCatching null
                    val temp = curr.optDouble("temperature_2m", Double.NaN)
                    val code = curr.optInt("weather_code", 0)
                    if (temp.isNaN()) return@runCatching null
                    WeatherSnapshot(
                        temperatureC = temp.roundToInt().coerceIn(-40, 80),
                        conditionLabel = wmoToLabel(code),
                        fetchedAtMs = System.currentTimeMillis(),
                        available = true,
                    )
                }
            }.getOrNull()
        }

        if (fetched != null) {
            _weather.value = fetched
        }
        return _weather.value
    }

    private fun wmoToLabel(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly Cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Showers"
        in 95..99 -> "Storm"
        else -> "Clear"
    }

    companion object {
        private const val CACHE_TTL_MS = 15 * 60 * 1000L
    }
}
