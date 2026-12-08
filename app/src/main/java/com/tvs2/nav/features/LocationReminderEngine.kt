package com.tvs2.nav.features

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.tvs2.nav.MainActivity
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.service.RaiderNavService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Battery-aware Location Reminder proximity engine.
 *
 * Key guarantees:
 * 1. When `remindersOnlyWhenConnected == true` (default) OR `backgroundServicesEnabled == false`,
 *    all GPS callbacks and geofences stay OFF while disconnected from the bike (~0% battery drain).
 * 2. When monitoring IS enabled (connected to bike OR developer override disabled), uses displacement-gated
 *    Fused Location updates (`PRIORITY_BALANCED_POWER_ACCURACY`, upgrading to `PRIORITY_HIGH_ACCURACY`
 *    only within 1.5 km of a pending reminder) plus immediate single GPS fix so reminders never rely on stale cache.
 * 3. Vibrates for user-configured duration (default 3s) and cycles the banner onto the Raider cluster at the
 *    configured repeat interval (default 15s) until marked Done or exiting the radius.
 */
class LocationReminderEngine(
    private val context: Context,
    private val placesRepo: SavedPlacesRepository,
    private val bleManager: RaiderBleManager,
    private val settingsRepo: TvsSettingsRepository? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val geofencingClient = LocationServices.getGeofencingClient(context)
    private val fusedClient = LocationServices.getFusedLocationProviderClient(context)

    private val _lastLocation = MutableStateFlow<LatLngPoint?>(null)
    val lastLocation: StateFlow<LatLngPoint?> = _lastLocation.asStateFlow()

    private val _distancesMeters = MutableStateFlow<Map<String, Int>>(emptyMap())
    val distancesMeters: StateFlow<Map<String, Int>> = _distancesMeters.asStateFlow()

    private val _activeAlerts = MutableStateFlow<List<SavedPlace>>(emptyList())
    val activeAlerts: StateFlow<List<SavedPlace>> = _activeAlerts.asStateFlow()

    private val _monitoringActive = MutableStateFlow(false)
    val monitoringActive: StateFlow<Boolean> = _monitoringActive.asStateFlow()

    private val insideZoneIds = mutableSetOf<String>()
    private val entryNotifiedIds = mutableSetOf<String>()
    private var alertLoopJob: Job? = null

    @Volatile
    private var activeLocationCallback: LocationCallback? = null

    @Volatile
    private var activeHighAccuracyMode: Boolean = false

    @Volatile
    private var activeGeofenceSignature: String = ""

    init {
        ensureNotificationChannel()
        scope.launch {
            val settingsFlow = settingsRepo?.settings ?: MutableStateFlow(TvsFeatureSettings())
            combine(
                placesRepo.places,
                bleManager.connectionState,
                settingsFlow,
            ) { places, bleState, settings ->
                Triple(places, bleState, settings)
            }.collect { (places, bleState, settings) ->
                syncMonitoringLifecycle(places, bleState, settings)
            }
        }
    }

    fun onLocationSample(point: LatLngPoint) {
        _lastLocation.value = point
        reconcileWithCurrentState()
    }

    fun onGeofenceEvent(intent: Intent) {
        val settings = settingsRepo?.settings?.value ?: TvsFeatureSettings()
        if (!shouldMonitor(
                isBikeConnected = bleManager.connectionState.value == BleConnectionState.READY,
                remindersOnlyWhenConnected = settings.remindersOnlyWhenConnected,
                backgroundServicesEnabled = settings.backgroundServicesEnabled,
                pendingReminderCount = placesRepo.pendingReminders().size,
            )
        ) {
            return
        }

        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.w(TAG, "Geofencing error code=${event.errorCode}")
            return
        }
        val transition = event.geofenceTransition
        val ids = event.triggeringGeofences?.mapNotNull { it.requestId }.orEmpty()
        synchronized(this) {
            when (transition) {
                Geofence.GEOFENCE_TRANSITION_ENTER,
                Geofence.GEOFENCE_TRANSITION_DWELL,
                -> insideZoneIds.addAll(ids)

                Geofence.GEOFENCE_TRANSITION_EXIT -> {
                    insideZoneIds.removeAll(ids.toSet())
                    entryNotifiedIds.removeAll(ids.toSet())
                }
            }
        }
        event.triggeringLocation?.let { loc ->
            _lastLocation.value = LatLngPoint(loc.latitude, loc.longitude)
        }
        if (transition == Geofence.GEOFENCE_TRANSITION_ENTER ||
            transition == Geofence.GEOFENCE_TRANSITION_DWELL
        ) {
            RaiderNavService.ensureStarted(context)
        }
        reconcileWithCurrentState()
    }

    @SuppressLint("MissingPermission")
    fun sampleLocationOnce() {
        val settings = settingsRepo?.settings?.value ?: TvsFeatureSettings()
        val isBikeConnected = bleManager.connectionState.value == BleConnectionState.READY
        if (!shouldMonitor(
                isBikeConnected = isBikeConnected,
                remindersOnlyWhenConnected = settings.remindersOnlyWhenConnected,
                backgroundServicesEnabled = settings.backgroundServicesEnabled,
                pendingReminderCount = placesRepo.pendingReminders().size,
            )
        ) {
            return
        }
        if (!hasLocationPermission()) return

        val cts = CancellationTokenSource()
        fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    onLocationSample(LatLngPoint(loc.latitude, loc.longitude))
                } else {
                    fusedClient.lastLocation.addOnSuccessListener { cached ->
                        if (cached != null) onLocationSample(LatLngPoint(cached.latitude, cached.longitude))
                    }
                }
            }
    }

    fun reregisterAllGeofences() {
        val places = placesRepo.places.value
        val bleState = bleManager.connectionState.value
        val settings = settingsRepo?.settings?.value ?: TvsFeatureSettings()
        syncMonitoringLifecycle(places, bleState, settings)
    }

    fun stopAllMonitoring() {
        stopActiveLocationUpdates()
        removeAllGeofences()
        synchronized(this) {
            insideZoneIds.clear()
            entryNotifiedIds.clear()
        }
        _activeAlerts.value = emptyList()
        _monitoringActive.value = false
        stopAlertLoopAndClearNotification()
    }

    /** Developer / calibration test trigger to verify configured vibration duration & cluster banner. */
    fun triggerTestReminderAlert() {
        vibratePhone()
        scope.launch {
            val firstPending = placesRepo.pendingReminders().firstOrNull()
                ?: SavedPlace(
                    title = "Test Reminder",
                    note = "Cluster Test Alert",
                    latitude = 0.0,
                    longitude = 0.0,
                    radiusMeters = settingsRepo?.settings?.value?.defaultReminderDistanceMeters
                        ?: TvsFeatureSettings.DEFAULT_REMINDER_DISTANCE_METERS,
                )
            sendReminderToBikeCluster(firstPending)
        }
    }

    private fun syncMonitoringLifecycle(
        allPlaces: List<SavedPlace>,
        bleState: BleConnectionState,
        settings: TvsFeatureSettings,
    ) {
        val pending = allPlaces.filter { it.type == SavedPlaceType.REMINDER && !it.isDone }
        val pendingIds = pending.map { it.id }.toSet()
        synchronized(this) {
            insideZoneIds.retainAll(pendingIds)
            entryNotifiedIds.retainAll(pendingIds)
        }

        val active = shouldMonitor(
            isBikeConnected = bleState == BleConnectionState.READY,
            remindersOnlyWhenConnected = settings.remindersOnlyWhenConnected,
            backgroundServicesEnabled = settings.backgroundServicesEnabled,
            pendingReminderCount = pending.size,
        )
        _monitoringActive.value = active

        if (!active) {
            stopActiveLocationUpdates()
            removeAllGeofences()
            synchronized(this) {
                insideZoneIds.clear()
                entryNotifiedIds.clear()
            }
            _activeAlerts.value = emptyList()
            stopAlertLoopAndClearNotification()
            return
        }

        // Only register OS GeofencingClient when disconnected monitoring is explicitly allowed
        // (while connected, displacement-gated Fused Location handles proximity with better reliability).
        if (!settings.remindersOnlyWhenConnected) {
            ensureGeofencesRegistered(pending)
        } else {
            removeAllGeofences()
        }

        val nearAny = _lastLocation.value?.let { pt ->
            pending.any { p ->
                SavedPlacesRepository.distanceMeters(pt.latitude, pt.longitude, p.latitude, p.longitude) <=
                    maxOf(1_500.0, p.radiusMeters * 2.0)
            }
        } ?: false

        ensureActiveLocationUpdates(highAccuracy = nearAny)
        if (_lastLocation.value == null) {
            sampleLocationOnce()
        }
        reconcileWithCurrentState()
    }

    @SuppressLint("MissingPermission")
    private fun ensureActiveLocationUpdates(highAccuracy: Boolean) {
        if (!hasLocationPermission()) return
        if (activeLocationCallback != null && activeHighAccuracyMode == highAccuracy) return

        stopActiveLocationUpdates()
        activeHighAccuracyMode = highAccuracy

        val request = if (highAccuracy) {
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 6_000L)
                .setMinUpdateIntervalMillis(4_000L)
                .setMinUpdateDistanceMeters(20f)
                .build()
        } else {
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 20_000L)
                .setMinUpdateIntervalMillis(12_000L)
                .setMinUpdateDistanceMeters(60f)
                .build()
        }

        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                onLocationSample(LatLngPoint(loc.latitude, loc.longitude))
            }
        }
        activeLocationCallback = cb
        runCatching {
            fusedClient.requestLocationUpdates(request, cb, Looper.getMainLooper())
        }
    }

    private fun stopActiveLocationUpdates() {
        val cb = activeLocationCallback ?: return
        activeLocationCallback = null
        runCatching { fusedClient.removeLocationUpdates(cb) }
    }

    @SuppressLint("MissingPermission")
    private fun ensureGeofencesRegistered(pending: List<SavedPlace>) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val clipped = pending.take(95)
        val sig = clipped.joinToString("|") { "${it.id}:${it.latitude}:${it.longitude}:${it.radiusMeters}" }
        if (sig == activeGeofenceSignature) return
        activeGeofenceSignature = sig

        val pendingIntent = buildGeofencePendingIntent()
        geofencingClient.removeGeofences(pendingIntent).addOnCompleteListener {
            if (clipped.isEmpty()) return@addOnCompleteListener
            val geofences = clipped.map { place ->
                Geofence.Builder()
                    .setRequestId(place.id)
                    .setCircularRegion(place.latitude, place.longitude, place.radiusMeters.toFloat())
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(
                        Geofence.GEOFENCE_TRANSITION_ENTER or
                            Geofence.GEOFENCE_TRANSITION_DWELL or
                            Geofence.GEOFENCE_TRANSITION_EXIT,
                    )
                    .setLoiteringDelay(1000)
                    .setNotificationResponsiveness(5000)
                    .build()
            }
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_DWELL)
                .addGeofences(geofences)
                .build()

            geofencingClient.addGeofences(request, pendingIntent)
                .addOnSuccessListener { Log.i(TAG, "Registered ${geofences.size} reminder geofences") }
                .addOnFailureListener { err -> Log.w(TAG, "Geofence add skipped: ${err.message}") }
        }
    }

    private fun removeAllGeofences() {
        if (activeGeofenceSignature.isEmpty()) return
        activeGeofenceSignature = ""
        runCatching { geofencingClient.removeGeofences(buildGeofencePendingIntent()) }
    }

    private fun reconcileWithCurrentState() {
        val settings = settingsRepo?.settings?.value ?: TvsFeatureSettings()
        val isBikeConnected = bleManager.connectionState.value == BleConnectionState.READY
        val allPlaces = placesRepo.places.value
        val pending = allPlaces.filter { it.type == SavedPlaceType.REMINDER && !it.isDone }

        if (!shouldMonitor(
                isBikeConnected = isBikeConnected,
                remindersOnlyWhenConnected = settings.remindersOnlyWhenConnected,
                backgroundServicesEnabled = settings.backgroundServicesEnabled,
                pendingReminderCount = pending.size,
            )
        ) {
            _activeAlerts.value = emptyList()
            stopAlertLoopAndClearNotification()
            return
        }

        val point = _lastLocation.value
        if (point != null) {
            val map = LinkedHashMap<String, Int>(allPlaces.size)
            var nearAny = false
            for (place in allPlaces) {
                val dist = SavedPlacesRepository.distanceMeters(
                    point.latitude,
                    point.longitude,
                    place.latitude,
                    place.longitude,
                ).toInt()
                map[place.id] = dist
                if (place.type == SavedPlaceType.REMINDER && !place.isDone) {
                    if (dist <= maxOf(1_500, place.radiusMeters * 2)) {
                        nearAny = true
                    }
                    synchronized(this) {
                        if (dist <= place.radiusMeters) {
                            insideZoneIds.add(place.id)
                        } else if (dist > place.radiusMeters + EXIT_HYSTERESIS_METERS) {
                            insideZoneIds.remove(place.id)
                            entryNotifiedIds.remove(place.id)
                        }
                    }
                }
            }
            _distancesMeters.value = map
            if (nearAny != activeHighAccuracyMode && _monitoringActive.value) {
                ensureActiveLocationUpdates(highAccuracy = nearAny)
            }
        }

        val triggered: List<SavedPlace>
        val newlyEntered: List<SavedPlace>
        synchronized(this) {
            triggered = pending.filter { it.id in insideZoneIds }
            newlyEntered = triggered.filter { it.id !in entryNotifiedIds }
            newlyEntered.forEach { entryNotifiedIds.add(it.id) }
        }

        _activeAlerts.value = triggered

        if (triggered.isEmpty()) {
            stopAlertLoopAndClearNotification()
        } else {
            if (newlyEntered.isNotEmpty()) {
                vibratePhone()
                postReminderNotification(triggered, vibrateBeepNow = true)
            } else {
                postReminderNotification(triggered, vibrateBeepNow = false)
            }
            ensureAlertCycleLoopRunning()
        }
    }

    private fun ensureAlertCycleLoopRunning() {
        if (alertLoopJob?.isActive == true) return
        alertLoopJob = scope.launch {
            var tick = 0
            while (isActive) {
                val active = _activeAlerts.value
                if (active.isEmpty()) break

                val item = active[tick % active.size]
                if (tick > 0) {
                    vibratePhone()
                }
                sendReminderToBikeCluster(item)

                tick++
                var sleptMs = 0L
                while (isActive && _activeAlerts.value.isNotEmpty() && sleptMs < currentAlertIntervalMs()) {
                    val stepMs = minOf(1_000L, currentAlertIntervalMs() - sleptMs).coerceAtLeast(250L)
                    delay(stepMs)
                    sleptMs += stepMs
                }
            }
        }
    }

    private fun currentAlertIntervalMs(): Long {
        val sec = settingsRepo?.settings?.value?.reminderAlertIntervalSeconds
            ?: DEFAULT_ALERT_INTERVAL_SECONDS
        return sec.coerceIn(
            TvsFeatureSettings.MIN_REMINDER_INTERVAL_SECONDS,
            TvsFeatureSettings.MAX_REMINDER_INTERVAL_SECONDS,
        ) * 1000L
    }

    private fun currentVibrationDurationMs(): Long {
        val sec = settingsRepo?.settings?.value?.reminderVibrationDurationSeconds
            ?: TvsFeatureSettings.DEFAULT_VIBRATION_DURATION_SECONDS
        return sec.coerceIn(
            TvsFeatureSettings.MIN_VIBRATION_DURATION_SECONDS,
            TvsFeatureSettings.MAX_VIBRATION_DURATION_SECONDS,
        ) * 1000L
    }

    private suspend fun sendReminderToBikeCluster(place: SavedPlace) {
        if (bleManager.connectionState.value != BleConnectionState.READY) return
        val titleLine = "REM:${place.title}"
        val line1 = RaiderHandshakeProtocol.buildCustomTextBannerPacket(titleLine, lineTwo = false)
        bleManager.sendFeaturePacket(line1, "TX 5B4C Reminder(${place.title})")

        val noteText = place.note.trim()
        if (noteText.isNotEmpty() && !noteText.equals(place.title.trim(), ignoreCase = true)) {
            delay(180L)
            val line2 = RaiderHandshakeProtocol.buildCustomTextBannerPacket(noteText, lineTwo = true)
            bleManager.sendFeaturePacket(line2, "TX 5B63 ReminderNote")
        }
    }

    private fun stopAlertLoopAndClearNotification() {
        alertLoopJob?.cancel()
        alertLoopJob = null
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(NOTIFICATION_ID)
    }

    private fun vibratePhone() {
        runCatching {
            val durationMs = currentVibrationDurationMs()
            val effect = VibrationEffect.createOneShot(
                durationMs,
                VibrationEffect.DEFAULT_AMPLITUDE,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                v?.vibrate(effect)
            }
        }
    }

    private fun postReminderNotification(triggered: List<SavedPlace>, vibrateBeepNow: Boolean) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val primary = triggered.first()
        val extraCount = triggered.size - 1
        val title = if (extraCount > 0) {
            "Reminder within ${primary.radiusMeters}m: ${primary.title} (+$extraCount)"
        } else {
            "Reminder within ${primary.radiusMeters}m: ${primary.title}"
        }
        val body = primary.effectiveReminderMessage

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_REMINDERS_TAB, true)
        }
        val openPending = PendingIntent.getActivity(
            context,
            REQ_OPEN_REMINDERS,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val doneIntent = Intent(context, ReminderGeofenceReceiver::class.java).apply {
            action = ReminderGeofenceReceiver.ACTION_MARK_REMINDER_DONE
            putExtra(ReminderGeofenceReceiver.EXTRA_PLACE_ID, primary.id)
        }
        val donePending = PendingIntent.getBroadcast(
            context,
            primary.id.hashCode(),
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setOnlyAlertOnce(!vibrateBeepNow)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openPending)
            .addAction(0, "Mark Done", donePending)
            .build()

        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun ensureNotificationChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Location Reminders",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts & vibrates when arriving within configured distance of a reminder"
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun buildGeofencePendingIntent(): PendingIntent {
        val intent = Intent(context, ReminderGeofenceReceiver::class.java).apply {
            action = ReminderGeofenceReceiver.ACTION_GEOFENCE_EVENT
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, REQ_GEOFENCE, intent, flags)
    }

    companion object {
        private const val TAG = "LocationReminderEngine"
        private const val CHANNEL_ID = "tvs2_location_reminders"
        private const val NOTIFICATION_ID = 3050
        private const val REQ_GEOFENCE = 5501
        private const val REQ_OPEN_REMINDERS = 5502
        private const val EXIT_HYSTERESIS_METERS = 45
        const val DEFAULT_ALERT_INTERVAL_SECONDS = TvsFeatureSettings.DEFAULT_REMINDER_INTERVAL_SECONDS
        const val VIBRATION_DURATION_MS = TvsFeatureSettings.DEFAULT_VIBRATION_DURATION_SECONDS * 1000L
        const val EXTRA_OPEN_REMINDERS_TAB = "extra_open_reminders_tab"

        fun shouldMonitor(
            isBikeConnected: Boolean,
            remindersOnlyWhenConnected: Boolean,
            backgroundServicesEnabled: Boolean,
            pendingReminderCount: Int,
        ): Boolean {
            if (!backgroundServicesEnabled || pendingReminderCount <= 0) return false
            return !remindersOnlyWhenConnected || isBikeConnected
        }
    }
}
