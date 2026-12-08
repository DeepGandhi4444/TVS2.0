package com.tvs2.nav.features

import android.content.Context
import androidx.compose.runtime.Immutable
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderTelemetryState
import com.tvs2.nav.links.LatLngPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
data class RecordedRideEntry(
    val id: Long,
    val startedAtLabel: String,
    val durationMinutes: Int,
    val distanceKm: Double,
    val topSpeedKmh: Int,
    val avgSpeedKmh: Int,
    val avgMileageKmpl: Int,
    val endOdoKm: Double,
    val startedAtMs: Long = id,
    val endedAtMs: Long = id,
    val segmentCount: Int = 1,
)

@Immutable
data class ParkedBikeLocation(
    val latitude: Double,
    val longitude: Double,
    val savedAtLabel: String,
)

/**
 * Records TVS Raider ride summaries & Last Parked GPS pin from live `5A 10` telemetry and
 * connection lifecycle transitions, merging consecutive stops under 1 hour when enabled.
 */
class RideRecorder(
    context: Context,
    private val bleManager: RaiderBleManager,
    private val settingsRepo: TvsSettingsRepository? = null,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _rides = MutableStateFlow(loadRides())
    val rides: StateFlow<List<RecordedRideEntry>> = _rides.asStateFlow()

    private val _parkedLocation = MutableStateFlow(loadParkedLocation())
    val parkedLocation: StateFlow<ParkedBikeLocation?> = _parkedLocation.asStateFlow()

    private var activeStartMs: Long = 0L
    private var startOdoKm: Double = 0.0
    private var peakSpeedKmh: Int = 0
    private var speedSampleSum: Long = 0L
    private var speedSampleCount: Int = 0
    private var lastOdoKm: Double = 0.0
    private var lastMileageKmpl: Int = 0

    @Volatile
    private var latestKnownLocation: LatLngPoint? = null

    init {
        scope.launch {
            bleManager.telemetryState.collect { telem ->
                onTelemetryUpdate(telem)
            }
        }
        scope.launch {
            bleManager.connectionState.collect { state ->
                if (state == BleConnectionState.DISCONNECTED && activeStartMs > 0L) {
                    finalizeRideIfMeaningful()
                    captureParkedLocation()
                }
            }
        }
    }

    fun updateRiderLocation(point: LatLngPoint?) {
        if (point != null) {
            latestKnownLocation = point
        }
    }

    fun markParkedHere(): Boolean {
        val loc = latestKnownLocation ?: return false
        saveParkedLocation(loc)
        return true
    }

    private fun onTelemetryUpdate(telem: RaiderTelemetryState) {
        if (!telem.hasLiveTelemetry) return

        if (telem.isIgnitionOff) {
            if (activeStartMs > 0L) finalizeRideIfMeaningful()
            captureParkedLocation()
            return
        }

        if (activeStartMs == 0L && (telem.speedKmh > 0 || telem.odometerKm > 0.0)) {
            activeStartMs = System.currentTimeMillis()
            startOdoKm = telem.odometerKm
            peakSpeedKmh = telem.speedKmh
            speedSampleSum = 0L
            speedSampleCount = 0
        }

        if (activeStartMs > 0L) {
            if (telem.speedKmh > peakSpeedKmh) peakSpeedKmh = telem.speedKmh
            if (telem.speedKmh > 0) {
                speedSampleSum += telem.speedKmh
                speedSampleCount++
            }
            if (telem.odometerKm > 0.0) lastOdoKm = telem.odometerKm
            if (telem.averageMileageKmpl > 0) lastMileageKmpl = telem.averageMileageKmpl
        }
    }

    private fun finalizeRideIfMeaningful() {
        val startMs = activeStartMs
        activeStartMs = 0L
        if (startMs <= 0L) return

        val now = System.currentTimeMillis()
        val durationMin = ((now - startMs) / 60_000L).toInt().coerceAtLeast(1)
        val distanceKm = (lastOdoKm - startOdoKm).coerceAtLeast(0.0)
        if (distanceKm < 0.1 && peakSpeedKmh < 5) return

        val avgSpeed = if (speedSampleCount > 0) (speedSampleSum / speedSampleCount).toInt() else 0
        val entry = RecordedRideEntry(
            id = now,
            startedAtLabel = formatTimestamp(startMs),
            durationMinutes = durationMin,
            distanceKm = distanceKm,
            topSpeedKmh = peakSpeedKmh,
            avgSpeedKmh = avgSpeed,
            avgMileageKmpl = lastMileageKmpl,
            endOdoKm = lastOdoKm,
            startedAtMs = startMs,
            endedAtMs = now,
            segmentCount = 1,
        )
        val mergeEnabled = settingsRepo?.settings?.value?.mergeTripsUnderOneHour ?: true
        val updated = mergeOrPrependRide(_rides.value, entry, mergeEnabled)
        _rides.value = updated
        persistRides(updated)
    }

    fun deleteRide(rideId: Long) {
        val updated = _rides.value.filterNot { it.id == rideId }
        _rides.value = updated
        persistRides(updated)
    }

    fun clearRides() {
        _rides.value = emptyList()
        persistRides(emptyList())
    }

    private fun captureParkedLocation() {
        val point = latestKnownLocation ?: return
        saveParkedLocation(point)
    }

    private fun saveParkedLocation(point: LatLngPoint) {
        val entry = ParkedBikeLocation(
            latitude = point.latitude,
            longitude = point.longitude,
            savedAtLabel = formatTimestamp(System.currentTimeMillis()),
        )
        _parkedLocation.value = entry
        prefs.edit()
            .putString(
                KEY_PARKED_JSON,
                JSONObject().apply {
                    put("lat", entry.latitude)
                    put("lon", entry.longitude)
                    put("savedAt", entry.savedAtLabel)
                }.toString(),
            )
            .apply()
    }

    private fun loadParkedLocation(): ParkedBikeLocation? {
        val raw = prefs.getString(KEY_PARKED_JSON, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            ParkedBikeLocation(
                latitude = o.getDouble("lat"),
                longitude = o.getDouble("lon"),
                savedAtLabel = o.optString("savedAt", ""),
            )
        }.getOrNull()
    }

    private fun persistRides(entries: List<RecordedRideEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("startedAt", e.startedAtLabel)
                    put("durationMin", e.durationMinutes)
                    put("distanceKm", e.distanceKm)
                    put("topSpeed", e.topSpeedKmh)
                    put("avgSpeed", e.avgSpeedKmh)
                    put("avgMileage", e.avgMileageKmpl)
                    put("endOdo", e.endOdoKm)
                    put("startedAtMs", e.startedAtMs)
                    put("endedAtMs", e.endedAtMs)
                    put("segmentCount", e.segmentCount)
                },
            )
        }
        prefs.edit().putString(KEY_RIDES_JSON, arr.toString()).apply()
    }

    private fun loadRides(): List<RecordedRideEntry> {
        val raw = prefs.getString(KEY_RIDES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.getLong("id")
                    add(
                        RecordedRideEntry(
                            id = id,
                            startedAtLabel = o.getString("startedAt"),
                            durationMinutes = o.getInt("durationMin"),
                            distanceKm = o.getDouble("distanceKm"),
                            topSpeedKmh = o.getInt("topSpeed"),
                            avgSpeedKmh = o.getInt("avgSpeed"),
                            avgMileageKmpl = o.optInt("avgMileage", 0),
                            endOdoKm = o.optDouble("endOdo", 0.0),
                            startedAtMs = o.optLong("startedAtMs", id),
                            endedAtMs = o.optLong("endedAtMs", id),
                            segmentCount = o.optInt("segmentCount", 1).coerceAtLeast(1),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun formatTimestamp(ms: Long): String =
        SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(ms))

    companion object {
        private const val PREFS_NAME = "tvs2_rides"
        private const val KEY_RIDES_JSON = "rides_json"
        private const val KEY_PARKED_JSON = "parked_json"
        private const val MAX_RIDES = 40
        const val ONE_HOUR_MS = 3_600_000L

        /**
         * Merges [newRide] into the latest trip when [mergeUnderOneHour] is enabled and the break
         * since the previous trip ended is strictly under 1 hour (`0 <= gap < 3_600_000 ms`).
         */
        fun mergeOrPrependRide(
            existing: List<RecordedRideEntry>,
            newRide: RecordedRideEntry,
            mergeUnderOneHour: Boolean,
        ): List<RecordedRideEntry> {
            val latest = existing.firstOrNull()
            val gapMs = if (latest != null && latest.endedAtMs > 0L) {
                newRide.startedAtMs - latest.endedAtMs
            } else {
                Long.MAX_VALUE
            }
            if (!mergeUnderOneHour || latest == null || gapMs !in 0L until ONE_HOUR_MS) {
                return (listOf(newRide) + existing).take(MAX_RIDES)
            }

            val totalDurationMin = (latest.durationMinutes + newRide.durationMinutes).coerceAtLeast(1)
            val totalDistKm = latest.distanceKm + newRide.distanceKm
            val weightedAvgSpeed = (
                (latest.avgSpeedKmh * latest.durationMinutes) +
                    (newRide.avgSpeedKmh * newRide.durationMinutes)
                ) / totalDurationMin
            val weightedMileage = when {
                latest.avgMileageKmpl > 0 && newRide.avgMileageKmpl > 0 ->
                    ((latest.avgMileageKmpl * latest.durationMinutes) +
                        (newRide.avgMileageKmpl * newRide.durationMinutes)) / totalDurationMin
                else -> maxOf(latest.avgMileageKmpl, newRide.avgMileageKmpl)
            }

            val merged = latest.copy(
                endedAtMs = maxOf(latest.endedAtMs, newRide.endedAtMs),
                durationMinutes = totalDurationMin,
                distanceKm = totalDistKm,
                topSpeedKmh = maxOf(latest.topSpeedKmh, newRide.topSpeedKmh),
                avgSpeedKmh = weightedAvgSpeed,
                avgMileageKmpl = weightedMileage,
                endOdoKm = if (newRide.endOdoKm > 0.0) newRide.endOdoKm else latest.endOdoKm,
                segmentCount = latest.segmentCount + newRide.segmentCount,
            )
            return listOf(merged) + existing.drop(1)
        }
    }
}
