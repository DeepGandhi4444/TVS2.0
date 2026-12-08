package com.tvs2.nav.navigation

import android.content.Context
import android.graphics.Bitmap
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderBleProtocol
import com.tvs2.nav.features.LocationReminderEngine
import com.tvs2.nav.features.RideRecorder
import com.tvs2.nav.features.TvsSettingsRepository
import com.tvs2.nav.features.WeatherSyncClient
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.links.ParsedShareInput
import com.tvs2.nav.links.ResolutionResult
import com.tvs2.nav.links.ResolvedDestination
import com.tvs2.nav.links.SharedLocationParser
import com.tvs2.nav.links.UrlUnshortener
import com.tvs2.nav.mapsbridge.ArrowBitmapClassifier
import com.tvs2.nav.mapsbridge.ExtractedMapsNotification
import com.tvs2.nav.mapsbridge.GoogleMapsLauncher
import com.tvs2.nav.service.RaiderNavService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class NavigationSourceMode(val label: String) {
    GOOGLE_MAPS_BRIDGE("Google Maps Bridge"),
    STANDALONE_OSRM("In-App Map + OSRM"),
}

data class LiveNavigationState(
    val sourceMode: NavigationSourceMode = NavigationSourceMode.GOOGLE_MAPS_BRIDGE,
    val clusterProfile: ClusterProfile = ClusterProfile.AUTO,
    val isNavigating: Boolean = false,
    val isResolvingLink: Boolean = false,
    val destination: ResolvedDestination? = null,
    val route: NavRoute? = null,
    val riderLocation: LatLngPoint? = null,
    val maneuver: NavManeuver = NavManeuver.STRAIGHT,
    val instructionText: String = "",
    val distanceToNextTurnMeters: Int = 0,
    val totalDistanceMeters: Int = 0,
    val etaMinutes: Int = 0,
    val lastArrowConfidence: Float? = null,
    val lastArrowCalibrated: Boolean = false,
    val lastArrowFingerprint: String? = null,
    val lastArrowGrid: FloatArray? = null,
    val lastArrowBitmap: Bitmap? = null,
    val statusBanner: String = "Share a location from WhatsApp or Google Maps to begin",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LiveNavigationState) return false
        return sourceMode == other.sourceMode &&
            clusterProfile == other.clusterProfile &&
            isNavigating == other.isNavigating &&
            isResolvingLink == other.isResolvingLink &&
            destination == other.destination &&
            route == other.route &&
            riderLocation == other.riderLocation &&
            maneuver == other.maneuver &&
            instructionText == other.instructionText &&
            distanceToNextTurnMeters == other.distanceToNextTurnMeters &&
            totalDistanceMeters == other.totalDistanceMeters &&
            etaMinutes == other.etaMinutes &&
            lastArrowConfidence == other.lastArrowConfidence &&
            lastArrowCalibrated == other.lastArrowCalibrated &&
            lastArrowFingerprint == other.lastArrowFingerprint &&
            lastArrowBitmap == other.lastArrowBitmap &&
            statusBanner == other.statusBanner
    }

    override fun hashCode(): Int = javaClass.hashCode()
}

/**
 * Coordinates share-intent link resolution, Google Maps notification interception,
 * standalone OSRM turn-by-turn routing, and TVS Raider BLE packet streaming.
 */
class NavigationBridgeCoordinator(
    private val context: Context,
    val bleManager: RaiderBleManager,
    val arrowClassifier: ArrowBitmapClassifier,
    private val unshortener: UrlUnshortener = UrlUnshortener(),
    private val routingProvider: RoutingProvider = OsrmRoutingProvider(),
    private val tracker: TurnByTurnTracker = TurnByTurnTracker(context),
    private val settingsRepo: TvsSettingsRepository? = null,
    private val weatherSyncClient: WeatherSyncClient? = null,
    private val rideRecorder: RideRecorder? = null,
    private val reminderEngine: LocationReminderEngine? = null,
    private val heartbeatIntervalMs: Long = NAV_HEARTBEAT_INTERVAL_MS,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _liveState = MutableStateFlow(
        LiveNavigationState(
            sourceMode = loadSourceMode(),
            clusterProfile = loadClusterProfile(),
        ),
    )
    val liveState: StateFlow<LiveNavigationState> = _liveState.asStateFlow()

    private data class ActiveNavSnapshot(
        val maneuver: NavManeuver,
        val instructionText: String,
        val distanceToNextMeters: Int,
        val etaSeconds: Long,
        val totalDistanceLeftMeters: Int,
    )

    private var lastBleDispatchMs: Long = 0L
    private var lastSentSignature: String = ""
    private var activeRouteJob: Job? = null
    private var navHeartbeatJob: Job? = null
    @Volatile
    private var latestNavSnapshot: ActiveNavSnapshot? = null
    private var lastRerouteTimeMs: Long = 0L

    init {
        scope.launch {
            var prevState = bleManager.connectionState.value
            bleManager.connectionState.collect { state ->
                val snap = latestNavSnapshot
                if (state == BleConnectionState.READY && prevState != BleConnectionState.READY &&
                    _liveState.value.isNavigating && snap != null
                ) {
                    sendNavSnapshotImmediate(snap)
                    ensureNavHeartbeatRunning()
                }
                prevState = state
            }
        }
    }

    fun setSourceMode(mode: NavigationSourceMode) {
        prefs.edit().putString(KEY_SOURCE_MODE, mode.name).apply()
        val prev = _liveState.value
        _liveState.value = prev.copy(sourceMode = mode)
        if (mode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE) {
            tracker.stopTracking()
        }
    }

    fun setClusterProfile(profile: ClusterProfile) {
        prefs.edit().putString(KEY_CLUSTER_PROFILE, profile.name).apply()
        _liveState.value = _liveState.value.copy(clusterProfile = profile)
    }

    /**
     * Resolves any shared link or raw coordinates into a [ResolvedDestination] without changing active navigation.
     */
    suspend fun resolveShareInput(parsed: ParsedShareInput): ResolvedDestination? = when (parsed) {
        is ParsedShareInput.Coordinates -> ResolvedDestination(
            latitude = parsed.latitude,
            longitude = parsed.longitude,
            label = parsed.label ?: "Pinned Place",
            resolvedUrl = parsed.rawInput,
        )
        is ParsedShareInput.NeedsResolution -> when (val res = unshortener.resolve(parsed.url, parsed.label)) {
            is ResolutionResult.Success -> res.destination
            is ResolutionResult.Error -> null
        }
        is ParsedShareInput.Query -> null
    }

    /**
     * Entry point for shared WhatsApp / Google Maps links or manually pasted URLs/coordinates.
     */
    fun handleSharedInput(parsed: ParsedShareInput) {
        scope.launch {
            when (parsed) {
                is ParsedShareInput.Coordinates -> {
                    val dest = ResolvedDestination(
                        latitude = parsed.latitude,
                        longitude = parsed.longitude,
                        label = parsed.label ?: "Shared Pin",
                        resolvedUrl = parsed.rawInput,
                    )
                    startWithDestination(dest)
                }
                is ParsedShareInput.NeedsResolution -> {
                    _liveState.value = _liveState.value.copy(
                        isResolvingLink = true,
                        statusBanner = "Resolving shared link...",
                    )
                    when (val result = unshortener.resolve(parsed.url, parsed.label)) {
                        is ResolutionResult.Success -> startWithDestination(result.destination)
                        is ResolutionResult.Error -> {
                            _liveState.value = _liveState.value.copy(
                                isResolvingLink = false,
                                statusBanner = "Could not extract coordinates: ${result.message}",
                            )
                        }
                    }
                }
                is ParsedShareInput.Query -> {
                    _liveState.value = _liveState.value.copy(
                        isResolvingLink = false,
                        statusBanner = "Need lat/lng link (received text query: ${parsed.query.take(36)})",
                    )
                }
            }
        }
    }

    fun handleRawUserInput(text: String) {
        val parsed = SharedLocationParser.parseRawInput(text)
        if (parsed == null) {
            _liveState.value = _liveState.value.copy(statusBanner = "Paste a Google Maps link or coordinates")
            return
        }
        handleSharedInput(parsed)
    }

    fun startWithDestination(dest: ResolvedDestination) {
        RaiderNavService.ensureStarted(context)
        val currentMode = _liveState.value.sourceMode
        if (currentMode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE) {
            val labelText = PictogramMapper.optimiseInstruction(dest.label ?: "Destination")
            _liveState.value = _liveState.value.copy(
                isResolvingLink = false,
                destination = dest,
                isNavigating = true,
                maneuver = NavManeuver.STRAIGHT,
                instructionText = labelText,
                statusBanner = "Opening Google Maps -> ${dest.label ?: "%.4f, %.4f".format(dest.latitude, dest.longitude)}",
            )
            // Begin continuous cluster nav state immediately while Google Maps starts up
            dispatchBleNavigationUpdate(
                maneuver = NavManeuver.STRAIGHT,
                instructionText = labelText,
                distanceToNextMeters = 0,
                etaSeconds = 0L,
                totalDistanceLeftMeters = 0,
                navActive = true,
                force = true,
            )
            val launched = GoogleMapsLauncher.launchNavigation(context, dest.latitude, dest.longitude)
            if (!launched) {
                _liveState.value = _liveState.value.copy(
                    statusBanner = "Google Maps not found; switching to In-App OSRM routing",
                )
                startStandaloneOsrm(dest)
            }
        } else {
            startStandaloneOsrm(dest)
        }
    }

    fun startStandaloneOsrm(dest: ResolvedDestination) {
        activeRouteJob?.cancel()
        tracker.stopTracking()
        RaiderNavService.ensureStarted(context)

        activeRouteJob = scope.launch {
            _liveState.value = _liveState.value.copy(
                sourceMode = NavigationSourceMode.STANDALONE_OSRM,
                isResolvingLink = false,
                destination = dest,
                isNavigating = true,
                statusBanner = "Waiting for GPS lock...",
            )
            val origin = tracker.awaitCurrentLocation(timeoutMs = 8_000L)
            if (origin == null) {
                _liveState.value = _liveState.value.copy(
                    statusBanner = "No GPS fix yet — check location permission or step outside",
                )
                return@launch
            }
            rideRecorder?.updateRiderLocation(origin)
            reminderEngine?.onLocationSample(origin)
            if (settingsRepo?.settings?.value?.weatherSyncEnabled == true) {
                launch { weatherSyncClient?.refreshIfStale(origin.latitude, origin.longitude) }
            }
            fetchAndTrackRoute(origin, LatLngPoint(dest.latitude, dest.longitude), dest)
        }
    }

    private suspend fun fetchAndTrackRoute(
        origin: LatLngPoint,
        destinationPt: LatLngPoint,
        dest: ResolvedDestination,
    ) {
        val routeRes = routingProvider.fetchRoute(origin, destinationPt)
        routeRes.onFailure { ex ->
            _liveState.value = _liveState.value.copy(
                riderLocation = origin,
                statusBanner = "OSRM routing error: ${ex.message}",
            )
        }.onSuccess { route ->
            val firstStep = route.steps.getOrNull(1) ?: route.steps.firstOrNull()
            val initManeuver = firstStep?.maneuver ?: NavManeuver.STRAIGHT
            val initInstruction = firstStep?.instruction ?: (dest.label ?: "Navigate")
            val initDistNext = firstStep?.distanceMeters?.toInt() ?: route.totalDistanceMeters.toInt()
            val totalDistInt = route.totalDistanceMeters.toInt()
            val totalSecs = route.totalDurationSeconds.toLong()

            _liveState.value = _liveState.value.copy(
                riderLocation = origin,
                route = route,
                isNavigating = true,
                maneuver = initManeuver,
                instructionText = initInstruction,
                distanceToNextTurnMeters = initDistNext,
                totalDistanceMeters = totalDistInt,
                etaMinutes = (totalSecs / 60L).toInt(),
                statusBanner = "Routing to ${dest.label ?: "Destination"} (${route.steps.size} steps)",
            )
            dispatchBleNavigationUpdate(
                maneuver = initManeuver,
                instructionText = initInstruction,
                distanceToNextMeters = initDistNext,
                etaSeconds = totalSecs,
                totalDistanceLeftMeters = totalDistInt,
                navActive = true,
                force = true,
            )
            tracker.startTracking(
                route = route,
                onProgress = { prog ->
                    rideRecorder?.updateRiderLocation(prog.currentLocation)
                    reminderEngine?.onLocationSample(prog.currentLocation)
                    _liveState.value = _liveState.value.copy(
                        riderLocation = prog.currentLocation,
                        maneuver = prog.maneuver,
                        instructionText = prog.instructionText,
                        distanceToNextTurnMeters = prog.distanceToNextTurnMeters,
                        totalDistanceMeters = prog.totalDistanceLeftMeters,
                        etaMinutes = (prog.etaSeconds / 60L).toInt(),
                        isNavigating = !prog.arrived,
                        statusBanner = if (prog.arrived) "Arrived at destination" else prog.instructionText,
                    )
                    dispatchBleNavigationUpdate(
                        maneuver = prog.maneuver,
                        instructionText = prog.instructionText,
                        distanceToNextMeters = prog.distanceToNextTurnMeters,
                        etaSeconds = prog.etaSeconds,
                        totalDistanceLeftMeters = prog.totalDistanceLeftMeters,
                        navActive = !prog.arrived,
                    )
                },
                onOffRoute = { currentPt ->
                    val now = System.currentTimeMillis()
                    if (now - lastRerouteTimeMs > 8_000L) {
                        lastRerouteTimeMs = now
                        scope.launch {
                            fetchAndTrackRoute(currentPt, destinationPt, dest)
                        }
                    }
                },
            )
        }
    }

    /**
     * Called directly by [MapsNotificationListenerService] on every Google Maps turn update.
     */
    fun onGoogleMapsNotification(extracted: ExtractedMapsNotification) {
        if (_liveState.value.sourceMode != NavigationSourceMode.GOOGLE_MAPS_BRIDGE) return

        val classification = extracted.arrowBitmap?.let { arrowClassifier.classify(it) }
        val maneuver = classification?.maneuver ?: inferManeuverFromText(extracted.roadOrInstruction)
        val totalSeconds = extracted.etaMinutes.toLong() * 60L

        _liveState.value = _liveState.value.copy(
            isNavigating = true,
            maneuver = maneuver,
            instructionText = extracted.roadOrInstruction,
            distanceToNextTurnMeters = extracted.distanceToTurnMeters,
            totalDistanceMeters = extracted.totalDistanceLeftMeters,
            etaMinutes = extracted.etaMinutes,
            lastArrowConfidence = classification?.confidence,
            lastArrowCalibrated = classification?.matchedByCalibration ?: false,
            lastArrowFingerprint = classification?.fingerprintHex,
            lastArrowGrid = classification?.grid16x16,
            lastArrowBitmap = extracted.arrowBitmap,
            statusBanner = "Google Maps Bridge Live",
        )

        dispatchBleNavigationUpdate(
            maneuver = maneuver,
            instructionText = extracted.roadOrInstruction,
            distanceToNextMeters = extracted.distanceToTurnMeters,
            etaSeconds = totalSeconds,
            totalDistanceLeftMeters = extracted.totalDistanceLeftMeters,
            navActive = true,
        )
    }

    fun onGoogleMapsNotificationEnded() {
        if (_liveState.value.sourceMode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE &&
            _liveState.value.isNavigating
        ) {
            stopNavigation()
        }
    }

    fun calibrateLastCapturedArrow(maneuver: NavManeuver) {
        val st = _liveState.value
        val fp = st.lastArrowFingerprint ?: return
        val grid = st.lastArrowGrid ?: return
        arrowClassifier.saveCalibration(fp, grid, maneuver)
        _liveState.value = st.copy(
            maneuver = maneuver,
            lastArrowConfidence = 1.0f,
            lastArrowCalibrated = true,
            statusBanner = "Calibrated arrow -> ${maneuver.name}",
        )
    }

    fun sendTestTurn(
        maneuver: NavManeuver,
        instructionText: String,
        distanceMeters: Int = 250,
    ) {
        RaiderNavService.ensureStarted(context)
        val clean = PictogramMapper.optimiseInstruction(instructionText)
        val repeatContinuous = settingsRepo?.settings?.value?.continuousQuickTestEnabled ?: true
        _liveState.value = _liveState.value.copy(
            maneuver = maneuver,
            instructionText = clean,
            distanceToNextTurnMeters = distanceMeters,
            totalDistanceMeters = 1400,
            etaMinutes = 5,
            isNavigating = true,
            statusBanner = if (repeatContinuous) {
                "Streaming test turn (${maneuver.name})"
            } else {
                "Sent test packet (${maneuver.name})"
            },
        )
        dispatchBleNavigationUpdate(
            maneuver = maneuver,
            instructionText = clean,
            distanceToNextMeters = distanceMeters,
            etaSeconds = 300L,
            totalDistanceLeftMeters = 1400,
            navActive = true,
            force = true,
            startHeartbeat = repeatContinuous,
        )
    }

    fun stopNavigation() {
        activeRouteJob?.cancel()
        navHeartbeatJob?.cancel()
        navHeartbeatJob = null
        latestNavSnapshot = null
        tracker.stopTracking()
        val pictoByte = resolvePictoByte(NavManeuver.ARRIVE)
        val (pkt2, pkt1) = RaiderBleProtocol.buildStopPair(pictoByte)
        scope.launch {
            bleManager.sendNavigationPair(pkt2, pkt1, "STOP")
        }
        _liveState.value = _liveState.value.copy(
            isNavigating = false,
            statusBanner = "Navigation stopped",
        )
    }

    private fun dispatchBleNavigationUpdate(
        maneuver: NavManeuver,
        instructionText: String,
        distanceToNextMeters: Int,
        etaSeconds: Long,
        totalDistanceLeftMeters: Int,
        navActive: Boolean,
        force: Boolean = false,
        startHeartbeat: Boolean = navActive,
    ) {
        val snap = ActiveNavSnapshot(
            maneuver = maneuver,
            instructionText = instructionText,
            distanceToNextMeters = distanceToNextMeters,
            etaSeconds = etaSeconds,
            totalDistanceLeftMeters = totalDistanceLeftMeters,
        )
        if (navActive && startHeartbeat) {
            latestNavSnapshot = snap
            ensureNavHeartbeatRunning()
        } else if (!navActive) {
            latestNavSnapshot = null
            navHeartbeatJob?.cancel()
            navHeartbeatJob = null
        }

        val now = System.currentTimeMillis()
        val sig = "$maneuver|$instructionText|$distanceToNextMeters|$navActive"
        if (!force && sig == lastSentSignature && now - lastBleDispatchMs < 2_500L) {
            return
        }
        // Respect 400ms packet pair hardware cadence unless a new maneuver transition arrived.
        val maneuverChanged = sig.substringBefore('|') != lastSentSignature.substringBefore('|')
        if (!force && !maneuverChanged && now - lastBleDispatchMs < 650L) {
            return
        }
        lastBleDispatchMs = now
        lastSentSignature = sig

        sendNavSnapshotImmediate(snap, navActive = navActive)
    }

    private fun sendNavSnapshotImmediate(
        snap: ActiveNavSnapshot,
        navActive: Boolean = true,
    ) {
        val pictoByte = resolvePictoByte(snap.maneuver)
        val (pkt2, pkt1) = RaiderBleProtocol.buildNavigationPair(
            instructionText = snap.instructionText,
            distanceToNextMeters = snap.distanceToNextMeters,
            etaSeconds = snap.etaSeconds,
            totalDistanceLeftMeters = snap.totalDistanceLeftMeters,
            pictogramByte = pictoByte,
            navActive = navActive,
        )
        scope.launch {
            bleManager.sendNavigationPair(pkt2, pkt1, "${snap.maneuver.name}(0x%02X)".format(pictoByte))
        }
    }

    private fun ensureNavHeartbeatRunning() {
        if (navHeartbeatJob?.isActive == true) return
        navHeartbeatJob = scope.launch {
            while (isActive && _liveState.value.isNavigating) {
                delay(heartbeatIntervalMs)
                val snap = latestNavSnapshot ?: break
                val elapsed = System.currentTimeMillis() - lastBleDispatchMs
                if (elapsed >= heartbeatIntervalMs && bleManager.connectionState.value == BleConnectionState.READY) {
                    lastBleDispatchMs = System.currentTimeMillis()
                    sendNavSnapshotImmediate(snap, navActive = true)
                }
            }
        }
    }

    private fun resolvePictoByte(maneuver: NavManeuver): Byte {
        val detected = bleManager.clusterDetection.value
        val useNewOrLcd = detected.shouldUseU725Mapping(_liveState.value.clusterProfile)
        return PictogramMapper.toClusterByte(maneuver, useNewOrLcdMapping = useNewOrLcd)
    }

    private fun inferManeuverFromText(text: String): NavManeuver {
        val lower = text.lowercase()
        return when {
            "keep right" in lower || "flyover" in lower -> NavManeuver.KEEP_RIGHT
            "keep left" in lower || "service" in lower -> NavManeuver.KEEP_LEFT
            "u-turn" in lower || "uturn" in lower -> NavManeuver.U_TURN_RIGHT
            "slight left" in lower -> NavManeuver.SLIGHT_LEFT
            "slight right" in lower -> NavManeuver.SLIGHT_RIGHT
            "sharp left" in lower -> NavManeuver.SHARP_LEFT
            "sharp right" in lower -> NavManeuver.SHARP_RIGHT
            "left" in lower -> NavManeuver.TURN_LEFT
            "right" in lower -> NavManeuver.TURN_RIGHT
            "roundabout" in lower -> NavManeuver.ROUNDABOUT_ENTER
            else -> NavManeuver.STRAIGHT
        }
    }

    private fun loadSourceMode(): NavigationSourceMode {
        val name = prefs.getString(KEY_SOURCE_MODE, NavigationSourceMode.GOOGLE_MAPS_BRIDGE.name)
        return runCatching { NavigationSourceMode.valueOf(name!!) }
            .getOrDefault(NavigationSourceMode.GOOGLE_MAPS_BRIDGE)
    }

    private fun loadClusterProfile(): ClusterProfile {
        val name = prefs.getString(KEY_CLUSTER_PROFILE, ClusterProfile.AUTO.name)
        return runCatching { ClusterProfile.valueOf(name!!) }.getOrDefault(ClusterProfile.AUTO)
    }

    companion object {
        private const val PREFS_NAME = "tvs2_bridge_prefs"
        private const val KEY_SOURCE_MODE = "source_mode"
        private const val KEY_CLUSTER_PROFILE = "cluster_profile"
        private const val NAV_HEARTBEAT_INTERVAL_MS = 2_000L
    }
}
