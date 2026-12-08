package com.tvs2.nav.navigation

import com.tvs2.nav.links.LatLngPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RouteStep(
    val index: Int,
    val maneuver: NavManeuver,
    val instruction: String,
    val streetName: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val maneuverLocation: LatLngPoint,
)

data class NavRoute(
    val polyline: List<LatLngPoint>,
    val steps: List<RouteStep>,
    val totalDistanceMeters: Double,
    val totalDurationSeconds: Double,
)

interface RoutingProvider {
    suspend fun fetchRoute(origin: LatLngPoint, destination: LatLngPoint): Result<NavRoute>
}

/**
 * Standalone turn-by-turn routing client powered by OSRM (`router.project-osrm.org`),
 * requiring zero API keys. Plugs into [TurnByTurnTracker] for self-contained mode
 * or when used as fallback alongside Google Maps Bridge.
 */
class OsrmRoutingProvider(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: String = "https://router.project-osrm.org",
) : RoutingProvider {

    override suspend fun fetchRoute(origin: LatLngPoint, destination: LatLngPoint): Result<NavRoute> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url =
                    "$baseUrl/route/v1/driving/${origin.longitude},${origin.latitude};" +
                        "${destination.longitude},${destination.latitude}" +
                        "?overview=full&geometries=polyline6&steps=true"

                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "tvs2.0/2.0 (Android)")
                    .get()
                    .build()

                val bodyStr = client.newCall(request).execute().use { res ->
                    if (!res.isSuccessful) error("OSRM HTTP ${res.code}")
                    res.body?.string() ?: error("Empty OSRM response")
                }

                parseOsrmJson(bodyStr)
            }
        }

    internal fun parseOsrmJson(jsonStr: String): NavRoute {
        val root = JSONObject(jsonStr)
        val code = root.optString("code")
        if (code != "Ok") {
            error("OSRM routing error: ${root.optString("message", code)}")
        }
        val routes = root.getJSONArray("routes")
        if (routes.length() == 0) error("No route returned by OSRM")

        val route0 = routes.getJSONObject(0)
        val encoded = route0.getString("geometry")
        val polyline = decodePolyline(encoded, precision = 6)
        val totalDistance = route0.optDouble("distance", 0.0)
        val totalDuration = route0.optDouble("duration", 0.0)

        val legs = route0.getJSONArray("legs")
        val stepsList = mutableListOf<RouteStep>()
        var globalIdx = 0

        for (legIdx in 0 until legs.length()) {
            val leg = legs.getJSONObject(legIdx)
            val steps = leg.getJSONArray("steps")
            for (i in 0 until steps.length()) {
                val step = steps.getJSONObject(i)
                val maneuverObj = step.getJSONObject("maneuver")
                val mType = maneuverObj.optString("type", "")
                val mModifier = maneuverObj.optString("modifier", "")
                val exitNum = maneuverObj.optInt("exit", 0)
                val locArr = maneuverObj.getJSONArray("location")
                val loc = LatLngPoint(
                    latitude = locArr.getDouble(1),
                    longitude = locArr.getDouble(0),
                )
                val street = step.optString("name", "").trim()
                val ref = step.optString("ref", "").trim()
                val roadLabel = street.ifEmpty { ref }.ifEmpty { "Road" }
                val navManeuver = mapOsrmManeuver(mType, mModifier, exitNum)
                val text = buildInstructionLabel(navManeuver, roadLabel)

                stepsList.add(
                    RouteStep(
                        index = globalIdx++,
                        maneuver = navManeuver,
                        instruction = text,
                        streetName = roadLabel,
                        distanceMeters = step.optDouble("distance", 0.0),
                        durationSeconds = step.optDouble("duration", 0.0),
                        maneuverLocation = loc,
                    ),
                )
            }
        }

        return NavRoute(
            polyline = polyline,
            steps = stepsList,
            totalDistanceMeters = totalDistance,
            totalDurationSeconds = totalDuration,
        )
    }

    companion object {
        fun mapOsrmManeuver(type: String, modifier: String, exit: Int = 0): NavManeuver {
            val t = type.lowercase()
            val mod = modifier.lowercase()

            if (t == "arrive") return NavManeuver.ARRIVE
            if (t == "depart") return NavManeuver.DEPART

            if (t == "roundabout" || t == "rotary" || t == "roundabout turn" || t == "exit roundabout") {
                return when (exit) {
                    1 -> NavManeuver.ROUNDABOUT_EXIT_1
                    2 -> NavManeuver.ROUNDABOUT_EXIT_2
                    3 -> NavManeuver.ROUNDABOUT_EXIT_3
                    4 -> NavManeuver.ROUNDABOUT_EXIT_4
                    5 -> NavManeuver.ROUNDABOUT_EXIT_5
                    6 -> NavManeuver.ROUNDABOUT_EXIT_6
                    7 -> NavManeuver.ROUNDABOUT_EXIT_7
                    else -> NavManeuver.ROUNDABOUT_ENTER
                }
            }

            if (t == "fork") {
                return when {
                    mod.contains("left") -> NavManeuver.KEEP_LEFT
                    mod.contains("right") -> NavManeuver.KEEP_RIGHT
                    else -> NavManeuver.KEEP_MIDDLE
                }
            }

            if (t == "off ramp" || t == "on ramp") {
                return when {
                    mod.contains("left") -> NavManeuver.RAMP_LEFT
                    mod.contains("right") -> NavManeuver.RAMP_RIGHT
                    else -> NavManeuver.STRAIGHT
                }
            }

            if (t == "merge") {
                return when {
                    mod.contains("left") -> NavManeuver.MERGE_LEFT
                    mod.contains("right") -> NavManeuver.MERGE_RIGHT
                    else -> NavManeuver.STRAIGHT
                }
            }

            if (mod == "uturn") {
                return NavManeuver.U_TURN_RIGHT
            }

            return when (mod) {
                "left" -> NavManeuver.TURN_LEFT
                "slight left" -> NavManeuver.SLIGHT_LEFT
                "sharp left" -> NavManeuver.SHARP_LEFT
                "right" -> NavManeuver.TURN_RIGHT
                "slight right" -> NavManeuver.SLIGHT_RIGHT
                "sharp right" -> NavManeuver.SHARP_RIGHT
                else -> NavManeuver.STRAIGHT
            }
        }

        private fun buildInstructionLabel(maneuver: NavManeuver, roadLabel: String): String {
            val raw = when (maneuver) {
                NavManeuver.TURN_LEFT -> "Left: $roadLabel"
                NavManeuver.TURN_RIGHT -> "Right: $roadLabel"
                NavManeuver.SLIGHT_LEFT -> "Slight L: $roadLabel"
                NavManeuver.SLIGHT_RIGHT -> "Slight R: $roadLabel"
                NavManeuver.SHARP_LEFT -> "Sharp L: $roadLabel"
                NavManeuver.SHARP_RIGHT -> "Sharp R: $roadLabel"
                NavManeuver.KEEP_LEFT -> "Keep L: $roadLabel"
                NavManeuver.KEEP_RIGHT -> "Keep R: $roadLabel"
                NavManeuver.RAMP_LEFT -> "Ramp L: $roadLabel"
                NavManeuver.RAMP_RIGHT -> "Ramp R: $roadLabel"
                NavManeuver.U_TURN_LEFT, NavManeuver.U_TURN_RIGHT -> "U-Turn: $roadLabel"
                NavManeuver.ARRIVE -> "Arrive: $roadLabel"
                NavManeuver.DEPART -> "Start: $roadLabel"
                else -> roadLabel
            }
            return PictogramMapper.optimiseInstruction(raw)
        }

        fun decodePolyline(encoded: String, precision: Int = 5): List<LatLngPoint> {
            val factor = Math.pow(10.0, precision.toDouble())
            val path = mutableListOf<LatLngPoint>()
            var index = 0
            val len = encoded.length
            var lat = 0
            var lng = 0

            while (index < len) {
                var result = 0
                var shift = 0
                var b: Int
                do {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1F) shl shift)
                    shift += 5
                } while (b >= 0x20 && index < len)
                val dLat = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                lat += dLat

                if (index >= len) break
                result = 0
                shift = 0
                do {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1F) shl shift)
                    shift += 5
                } while (b >= 0x20 && index < len)
                val dLng = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                lng += dLng

                path.add(LatLngPoint(lat / factor, lng / factor))
            }
            return path
        }
    }
}
