package com.tvs2.nav.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.tvs2.nav.links.LatLngPoint
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class TrackerProgress(
    val currentLocation: LatLngPoint,
    val stepIndex: Int,
    val maneuver: NavManeuver,
    val instructionText: String,
    val distanceToNextTurnMeters: Int,
    val totalDistanceLeftMeters: Int,
    val etaSeconds: Long,
    val offRoute: Boolean,
    val arrived: Boolean,
)

/**
 * Tracks live GPS position against a [NavRoute] for standalone (no-Google-Maps-needed)
 * turn-by-turn navigation on [FusedLocationProviderClient].
 */
class TurnByTurnTracker(
    private val context: Context,
) {
    private val fusedClient = LocationServices.getFusedLocationProviderClient(context)
    private var locationCallback: LocationCallback? = null

    @SuppressLint("MissingPermission")
    suspend fun getLastKnownOrNull(): LatLngPoint? =
        runCatching {
            val task = fusedClient.lastLocation
            var waited = 0
            while (!task.isComplete && waited < 25) {
                kotlinx.coroutines.delay(50)
                waited++
            }
            val loc: Location? = if (task.isSuccessful) task.result else null
            loc?.let { LatLngPoint(it.latitude, it.longitude) }
        }.getOrNull()

    /**
     * Requests a fresh high-accuracy GPS fix when `lastLocation` is null (cold lock/indoor test).
     */
    @SuppressLint("MissingPermission")
    suspend fun awaitCurrentLocation(timeoutMs: Long = 8_000L): LatLngPoint? {
        val last = getLastKnownOrNull()
        if (last != null) return last
        return withTimeoutOrNull(timeoutMs) {
            runCatching {
                val cts = CancellationTokenSource()
                val loc = fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await()
                loc?.let { LatLngPoint(it.latitude, it.longitude) }
            }.getOrNull()
        }
    }

    @SuppressLint("MissingPermission")
    fun startTracking(
        route: NavRoute,
        onProgress: (TrackerProgress) -> Unit,
        onOffRoute: (LatLngPoint) -> Unit,
    ) {
        stopTracking()
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(700L)
            .build()

        val state = PureRouteProgressState(route)
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                val point = LatLngPoint(loc.latitude, loc.longitude)
                val progress = state.update(point, speedMps = loc.speed.coerceAtLeast(0f))
                onProgress(progress)
                if (progress.offRoute) {
                    onOffRoute(point)
                }
            }
        }
        locationCallback = callback
        runCatching {
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
        }
    }

    fun stopTracking() {
        val cb = locationCallback ?: return
        locationCallback = null
        runCatching { fusedClient.removeLocationUpdates(cb) }
    }

    /**
     * Pure-Kotlin route matching & step-advancement state machine (unit-testable without GMS).
     */
    class PureRouteProgressState(private val route: NavRoute) {
        private var currentStepIndex: Int = if (route.steps.size > 1) 1 else 0
        private var offRouteCount: Int = 0

        fun update(position: LatLngPoint, speedMps: Float = 0f): TrackerProgress {
            val steps = route.steps
            if (steps.isEmpty()) {
                return TrackerProgress(
                    currentLocation = position,
                    stepIndex = 0,
                    maneuver = NavManeuver.STRAIGHT,
                    instructionText = "Continue",
                    distanceToNextTurnMeters = 0,
                    totalDistanceLeftMeters = 0,
                    etaSeconds = 0L,
                    offRoute = false,
                    arrived = false,
                )
            }

            // Advance step when within 28 m of current target maneuver point (except final ARRIVE)
            while (currentStepIndex < steps.lastIndex) {
                val target = steps[currentStepIndex].maneuverLocation
                val d = haversineMeters(position, target)
                if (d < 28.0) {
                    currentStepIndex++
                } else {
                    break
                }
            }

            val dest = steps.last().maneuverLocation
            val distToDest = haversineMeters(position, dest)
            val arrived = distToDest < 22.0 && currentStepIndex >= steps.lastIndex - 1

            val activeStep = if (arrived) steps.last() else steps[currentStepIndex]
            val distToNext = haversineMeters(position, activeStep.maneuverLocation).toInt()

            var remainingMeters = distToNext.toDouble()
            for (i in currentStepIndex until steps.lastIndex) {
                remainingMeters += steps[i].distanceMeters
            }
            val totalRemaining = remainingMeters.toInt().coerceAtLeast(distToNext)

            val effectiveSpeed = if (speedMps > 2.0f) speedMps.toDouble() else 8.5 // ~30 km/h city fallback
            val etaSeconds = (totalRemaining / effectiveSpeed).toLong().coerceAtLeast(0L)

            val nearestPolyDist = minDistanceToPolylineMeters(position, route.polyline)
            val isOffRoute: Boolean
            if (nearestPolyDist > 55.0) {
                offRouteCount++
                isOffRoute = offRouteCount >= 3
                if (isOffRoute) offRouteCount = 0
            } else {
                offRouteCount = 0
                isOffRoute = false
            }

            return TrackerProgress(
                currentLocation = position,
                stepIndex = currentStepIndex,
                maneuver = if (arrived) NavManeuver.ARRIVE else activeStep.maneuver,
                instructionText = if (arrived) "Arrived" else activeStep.instruction,
                distanceToNextTurnMeters = if (arrived) 0 else distToNext,
                totalDistanceLeftMeters = if (arrived) 0 else totalRemaining,
                etaSeconds = if (arrived) 0L else etaSeconds,
                offRoute = isOffRoute,
                arrived = arrived,
            )
        }
    }

    companion object {
        fun haversineMeters(a: LatLngPoint, b: LatLngPoint): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(b.latitude - a.latitude)
            val dLon = Math.toRadians(b.longitude - a.longitude)
            val lat1 = Math.toRadians(a.latitude)
            val lat2 = Math.toRadians(b.latitude)
            val h = sin(dLat / 2) * sin(dLat / 2) +
                cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
            return 2.0 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }

        fun minDistanceToPolylineMeters(p: LatLngPoint, polyline: List<LatLngPoint>): Double {
            if (polyline.isEmpty()) return 0.0
            var minDist = Double.MAX_VALUE
            for (pt in polyline) {
                val d = haversineMeters(p, pt)
                if (d < minDist) minDist = d
            }
            return minDist
        }
    }
}
