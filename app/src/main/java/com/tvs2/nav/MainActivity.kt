package com.tvs2.nav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import com.tvs2.nav.features.LocationReminderEngine
import com.tvs2.nav.features.SavedPlace
import com.tvs2.nav.features.SavedPlaceType
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.links.ResolvedDestination
import com.tvs2.nav.links.SharedLocationParser
import com.tvs2.nav.mapsbridge.GoogleMapsLauncher
import com.tvs2.nav.mapsbridge.MapsNotificationListenerService
import com.tvs2.nav.navigation.TurnByTurnTracker
import com.tvs2.nav.service.RaiderNavService
import com.tvs2.nav.ui.BikeConnectSheet
import com.tvs2.nav.ui.BleDebugScreen
import com.tvs2.nav.ui.BleStatusPill
import com.tvs2.nav.ui.DeviceReadinessStatus
import com.tvs2.nav.ui.FeaturePermissionsStatus
import com.tvs2.nav.ui.GarageScreen
import com.tvs2.nav.ui.HubModulesSheet
import com.tvs2.nav.ui.NavigationScreen
import com.tvs2.nav.ui.PlaceEditorSeed
import com.tvs2.nav.ui.RemindersScreen
import com.tvs2.nav.ui.SettingsScreen
import com.tvs2.nav.ui.Tvs2Theme
import com.tvs2.nav.ui.Tvs2ThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TvsTab(val label: String, val icon: ImageVector) {
    GARAGE("Garage", Icons.Default.TwoWheeler),
    HUB("More", Icons.Default.Apps),
    NAVIGATE("Navigate", Icons.Default.Navigation),
}

enum class HubOverlay {
    NONE,
    REMINDERS,
    SETTINGS,
    ADVANCED_SETTINGS,
}

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer
    private val openNavigateTabSignal = mutableIntStateOf(0)
    private val openRemindersTabSignal = mutableIntStateOf(0)
    private val pendingPlaceEditorSeed = mutableStateOf<PlaceEditorSeed?>(null)
    @Volatile
    private var awaitingMapPickForPlace: Boolean = false

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        appContainer = (application as Tvs2Application).container

        val launchedFromShare = handleIncomingIntent(intent)

        setContent {
            Tvs2Theme {
                val scope = rememberCoroutineScope()
                val navState by appContainer.coordinator.liveState.collectAsStateWithLifecycle()
                val bleState by appContainer.bleManager.connectionState.collectAsStateWithLifecycle()
                val connectedBike by appContainer.bleManager.connectedDevice.collectAsStateWithLifecycle()
                val scannedDevices by appContainer.bleManager.scannedDevices.collectAsStateWithLifecycle()
                val clusterDetection by appContainer.bleManager.clusterDetection.collectAsStateWithLifecycle()
                val telemetry by appContainer.bleManager.telemetryState.collectAsStateWithLifecycle()
                val hexLogs by appContainer.bleManager.hexLogs.collectAsStateWithLifecycle()
                val bleError by appContainer.bleManager.lastError.collectAsStateWithLifecycle()

                val featureSettings by appContainer.settingsRepo.settings.collectAsStateWithLifecycle()
                val phoneStatus by appContainer.deviceStatusProvider.status.collectAsStateWithLifecycle()
                val callState by appContainer.callBridge.uiState.collectAsStateWithLifecycle()
                val socialState by appContainer.notificationRouter.snapshot.collectAsStateWithLifecycle()
                val nowPlaying by appContainer.mediaBridge.nowPlaying.collectAsStateWithLifecycle()
                val weather by appContainer.weatherSyncClient.weather.collectAsStateWithLifecycle()
                val rides by appContainer.rideRecorder.rides.collectAsStateWithLifecycle()
                val parkedBike by appContainer.rideRecorder.parkedLocation.collectAsStateWithLifecycle()
                val savedPlaces by appContainer.placesRepo.places.collectAsStateWithLifecycle()
                val placeDistances by appContainer.reminderEngine.distancesMeters.collectAsStateWithLifecycle()
                val activeReminderAlerts by appContainer.reminderEngine.activeAlerts.collectAsStateWithLifecycle()
                val reminderMonitoringActive by appContainer.reminderEngine.monitoringActive.collectAsStateWithLifecycle()
                val reminderLastLoc by appContainer.reminderEngine.lastLocation.collectAsStateWithLifecycle()
                val placeEditorSeed by pendingPlaceEditorSeed

                val openRemindersOnStart = intent?.getBooleanExtra(
                    LocationReminderEngine.EXTRA_OPEN_REMINDERS_TAB,
                    false,
                ) == true
                var activeTab by rememberSaveable {
                    mutableStateOf(if (launchedFromShare) TvsTab.NAVIGATE else TvsTab.GARAGE)
                }
                var overlay by rememberSaveable {
                    mutableStateOf(if (openRemindersOnStart) HubOverlay.REMINDERS else HubOverlay.NONE)
                }
                var showHubSheet by rememberSaveable { mutableStateOf(false) }
                var showBikeSheet by rememberSaveable { mutableStateOf(false) }
                var readinessRefreshTick by remember { mutableIntStateOf(0) }

                val shareSignal by openNavigateTabSignal
                LaunchedEffect(shareSignal) {
                    if (shareSignal > 0) {
                        activeTab = TvsTab.NAVIGATE
                        overlay = HubOverlay.NONE
                        showHubSheet = false
                    }
                }
                val remSignal by openRemindersTabSignal
                LaunchedEffect(remSignal) {
                    if (remSignal > 0) {
                        overlay = HubOverlay.REMINDERS
                        showHubSheet = false
                    }
                }

                BackHandler(enabled = overlay != HubOverlay.NONE) {
                    overlay = when (overlay) {
                        HubOverlay.ADVANCED_SETTINGS -> HubOverlay.SETTINGS
                        else -> HubOverlay.NONE
                    }
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            readinessRefreshTick++
                            appContainer.refreshFeatureBridges()
                            if (hasRequiredPermissions(this@MainActivity)) {
                                RaiderNavService.ensureStarted(this@MainActivity)
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val corePermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    readinessRefreshTick++
                    appContainer.refreshFeatureBridges()
                    if (hasRequiredPermissions(this@MainActivity)) {
                        RaiderNavService.ensureStarted(this@MainActivity)
                        appContainer.bleManager.connectDefaultBikeIfReady("perm_granted")
                    }
                }

                val bgLocLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) {
                    readinessRefreshTick++
                    appContainer.reminderEngine.reregisterAllGeofences()
                    appContainer.reminderEngine.sampleLocationOnce()
                }

                val callPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    readinessRefreshTick++
                    appContainer.refreshFeatureBridges()
                }

                val smsPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    readinessRefreshTick++
                }

                val companionAssocLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartIntentSenderForResult(),
                ) {
                    readinessRefreshTick++
                    appContainer.bleManager.syncBackgroundAutoConnect()
                }

                LaunchedEffect(Unit) {
                    val missing = requiredCorePermissions().filter {
                        ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED
                    }
                    if (missing.isNotEmpty()) {
                        corePermLauncher.launch(missing.toTypedArray())
                    } else {
                        appContainer.bleManager.connectDefaultBikeIfReady("app_launch")
                    }
                }

                val readiness = remember(readinessRefreshTick) {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    DeviceReadinessStatus(
                        hasBleAndLocationPerms = hasRequiredPermissions(this@MainActivity),
                        isNotificationListenerEnabled = MapsNotificationListenerService.isEnabled(this@MainActivity),
                        isIgnoringBatteryOptimizations = pm.isIgnoringBatteryOptimizations(packageName),
                    )
                }

                val featurePerms = remember(readinessRefreshTick) {
                    FeaturePermissionsStatus(
                        hasPhoneAndCallPerms = hasCallPermissions(this@MainActivity),
                        hasSmsPerms = hasSmsPermissions(this@MainActivity),
                        isNotificationListenerEnabled = MapsNotificationListenerService.isEnabled(this@MainActivity),
                    )
                }

                val openBikeConnect = {
                    if (hasRequiredPermissions(this@MainActivity)) {
                        RaiderNavService.ensureStarted(this@MainActivity)
                        appContainer.bleManager.startScan()
                        showBikeSheet = true
                    } else {
                        corePermLauncher.launch(requiredCorePermissions().toTypedArray())
                    }
                }

                AnimatedContent(
                    targetState = overlay,
                    transitionSpec = {
                        if (targetState != HubOverlay.NONE) {
                            (slideInHorizontally(tween(240)) { it / 4 } + fadeIn(tween(220)))
                                .togetherWith(slideOutHorizontally(tween(160)) { -it / 6 } + fadeOut(tween(150)))
                        } else {
                            (slideInHorizontally(tween(240)) { -it / 4 } + fadeIn(tween(220)))
                                .togetherWith(slideOutHorizontally(tween(160)) { it / 6 } + fadeOut(tween(150)))
                        }
                    },
                    label = "screen-transition",
                ) { currentOverlay ->
                    when (currentOverlay) {
                        HubOverlay.ADVANCED_SETTINGS -> BleDebugScreen(
                            state = navState,
                            clusterDetection = clusterDetection,
                            hexLogs = hexLogs,
                            continuousRepeatEnabled = featureSettings.continuousQuickTestEnabled,
                            remindersOnlyWhenConnected = featureSettings.remindersOnlyWhenConnected,
                            reminderMonitoringActive = reminderMonitoringActive,
                            onRemindersOnlyWhenConnectedChange = appContainer.settingsRepo::setRemindersOnlyWhenConnected,
                            onTestReminderAlertNow = appContainer.reminderEngine::triggerTestReminderAlert,
                            onContinuousRepeatChange = { enabled ->
                                appContainer.settingsRepo.update { it.copy(continuousQuickTestEnabled = enabled) }
                            },
                            onClusterProfileChange = appContainer.coordinator::setClusterProfile,
                            onSendTestTurn = { maneuver, text ->
                                appContainer.coordinator.sendTestTurn(maneuver, text)
                            },
                            onStopNav = appContainer.coordinator::stopNavigation,
                            onCalibrateArrow = appContainer.coordinator::calibrateLastCapturedArrow,
                            onClearCalibrations = { appContainer.arrowClassifier.clearCalibrations() },
                            onBack = { overlay = HubOverlay.SETTINGS },
                        )

                        HubOverlay.REMINDERS -> RemindersScreen(
                            places = savedPlaces,
                            distancesMeters = placeDistances,
                            activeAlerts = activeReminderAlerts,
                            currentLocation = navState.riderLocation ?: reminderLastLoc,
                            isBikeConnected = bleState == BleConnectionState.READY,
                            monitoringActive = reminderMonitoringActive,
                            remindersOnlyWhenConnected = featureSettings.remindersOnlyWhenConnected,
                            backgroundServicesEnabled = featureSettings.backgroundServicesEnabled,
                            defaultDistanceMeters = featureSettings.defaultReminderDistanceMeters,
                            vibrationDurationSeconds = featureSettings.reminderVibrationDurationSeconds,
                            alertIntervalSeconds = featureSettings.reminderAlertIntervalSeconds,
                            hasBackgroundLocationPermission = hasBackgroundLocationPermission(this@MainActivity),
                            editorSeed = placeEditorSeed,
                            onBack = { overlay = HubOverlay.NONE },
                            onConsumeEditorSeed = { pendingPlaceEditorSeed.value = null },
                            onRequestBackgroundLocation = {
                                if (!hasRequiredPermissions(this@MainActivity)) {
                                    corePermLauncher.launch(requiredCorePermissions().toTypedArray())
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    runCatching {
                                        bgLocLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                    }.onFailure {
                                        openAppLocationSettings()
                                    }
                                }
                            },
                            onAddOrUpdatePlace = { type, title, note, tag, radiusMeters, lat, lng ->
                                if (type == SavedPlaceType.REMINDER) {
                                    appContainer.placesRepo.addReminder(
                                        title = title,
                                        note = note,
                                        latitude = lat,
                                        longitude = lng,
                                        radiusMeters = radiusMeters,
                                    )
                                } else {
                                    appContainer.placesRepo.addOrReplaceTaggedFavorite(
                                        title = title,
                                        latitude = lat,
                                        longitude = lng,
                                        favoriteTag = tag,
                                        note = note,
                                    )
                                }
                                appContainer.reminderEngine.sampleLocationOnce()
                            },
                            onToggleReminderDone = { id, done ->
                                appContainer.placesRepo.setReminderDone(id, done)
                            },
                            onDeletePlace = { id ->
                                appContainer.placesRepo.deletePlace(id)
                            },
                            onNavigateToPlace = { place ->
                                overlay = HubOverlay.NONE
                                activeTab = TvsTab.NAVIGATE
                                appContainer.coordinator.startWithDestination(
                                    ResolvedDestination(
                                        latitude = place.latitude,
                                        longitude = place.longitude,
                                        label = place.title,
                                        resolvedUrl = "geo:${place.latitude},${place.longitude}",
                                    ),
                                )
                            },
                            onOpenMapsForPick = {
                                awaitingMapPickForPlace = true
                                val cur = navState.riderLocation ?: reminderLastLoc
                                GoogleMapsLauncher.openMapForBrowse(
                                    this@MainActivity,
                                    cur?.latitude,
                                    cur?.longitude,
                                )
                            },
                            onResolveInputToDestination = { raw ->
                                val parsed = SharedLocationParser.parseRawInput(raw) ?: return@RemindersScreen null
                                appContainer.coordinator.resolveShareInput(parsed)
                            },
                            onFetchCurrentGps = {
                                val gps = withContext(Dispatchers.IO) {
                                    TurnByTurnTracker(this@MainActivity).awaitCurrentLocation(6_000L)
                                }
                                if (gps != null) {
                                    appContainer.reminderEngine.onLocationSample(gps)
                                }
                                gps
                            },
                        )

                        HubOverlay.SETTINGS -> {
                            val defaultMac = featureSettings.defaultBikeMac
                            val companionLinked = defaultMac != null &&
                                appContainer.bleManager.isCompanionAssociated(defaultMac)
                            SettingsScreen(
                                settings = featureSettings,
                                phoneStatus = phoneStatus,
                                callState = callState,
                                socialState = socialState,
                                nowPlaying = nowPlaying,
                                weather = weather,
                                perms = featurePerms,
                                isCompanionAssociated = companionLinked,
                                onBack = { overlay = HubOverlay.NONE },
                                onOpenAdvancedSettings = { overlay = HubOverlay.ADVANCED_SETTINGS },
                                onToggleBackgroundServices = { enabled ->
                                    appContainer.setBackgroundServicesEnabled(enabled)
                                    if (enabled && hasRequiredPermissions(this@MainActivity)) {
                                        RaiderNavService.ensureStarted(this@MainActivity)
                                    }
                                },
                                onToggleAutoConnectBike = { enabled ->
                                    appContainer.bleManager.setAutoConnectEnabled(enabled)
                                },
                                onRequestCompanionSetup = {
                                    val mac = featureSettings.defaultBikeMac ?: return@SettingsScreen
                                    appContainer.bleManager.requestCompanionAssociation(
                                        mac = mac,
                                        onChooserIntent = { sender ->
                                            companionAssocLauncher.launch(
                                                IntentSenderRequest.Builder(sender).build(),
                                            )
                                        },
                                        onAlreadyAssociated = {
                                            readinessRefreshTick++
                                        },
                                    )
                                },
                                onClearDefaultBike = {
                                    appContainer.bleManager.clearDefaultBike()
                                },
                                onOpenBikeConnect = openBikeConnect,
                                onDefaultDistanceMetersChange = appContainer.settingsRepo::setDefaultReminderDistanceMeters,
                                onVibrationDurationSecondsChange = appContainer.settingsRepo::setReminderVibrationDurationSeconds,
                                onAlertIntervalSecondsChange = appContainer.settingsRepo::setReminderAlertIntervalSeconds,
                                onToggleMergeTripsUnderOneHour = appContainer.settingsRepo::setMergeTripsUnderOneHour,
                                onToggleCallAlerts = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(callAlertsEnabled = enabled) }
                                    if (enabled && !hasCallPermissions(this@MainActivity)) {
                                        callPermLauncher.launch(callPermissionsList().toTypedArray())
                                    } else {
                                        appContainer.callBridge.syncRegistration()
                                    }
                                },
                                onToggleDnd = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(doNotDisturbEnabled = enabled) }
                                },
                                onToggleSocialAlerts = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(whatsappSocialAlertsEnabled = enabled) }
                                },
                                onClearSocialCounts = appContainer.notificationRouter::clearAllCounts,
                                onToggleSmsAlerts = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(smsAlertsEnabled = enabled) }
                                    if (enabled && !hasSmsPermissions(this@MainActivity)) {
                                        smsPermLauncher.launch(arrayOf(Manifest.permission.RECEIVE_SMS))
                                    }
                                },
                                onToggleMediaBridge = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(mediaBridgeEnabled = enabled) }
                                    appContainer.mediaBridge.syncRegistration()
                                },
                                onToggleWeatherSync = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(weatherSyncEnabled = enabled) }
                                    if (enabled) {
                                        scope.launch {
                                            val loc = navState.riderLocation
                                            if (loc != null) {
                                                appContainer.weatherSyncClient.refreshIfStale(loc.latitude, loc.longitude)
                                            }
                                        }
                                    }
                                },
                                onRefreshWeatherNow = {
                                    scope.launch {
                                        val loc = navState.riderLocation ?: parkedBike?.let {
                                            LatLngPoint(it.latitude, it.longitude)
                                        }
                                        if (loc != null) {
                                            appContainer.weatherSyncClient.refreshIfStale(loc.latitude, loc.longitude, force = true)
                                        }
                                    }
                                },
                                onToggleOverSpeed = { enabled ->
                                    appContainer.settingsRepo.update { it.copy(overSpeedAlertEnabled = enabled) }
                                },
                                onOverSpeedLimitChange = { kmh ->
                                    appContainer.settingsRepo.update { it.copy(overSpeedLimitKmh = kmh) }
                                },
                                onOpenNotificationSettings = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                },
                            )
                        }

                        HubOverlay.NONE -> {
                        val statusColors = Tvs2ThemeTokens.status
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            contentWindowInsets = WindowInsets.safeDrawing,
                            topBar = {
                                TopAppBar(
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.background,
                                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                                    ),
                                    title = {
                                        Row(
                                            modifier = Modifier.padding(end = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .background(statusColors.raiderRed, CircleShape),
                                            )
                                            Column {
                                                Text(
                                                    text = "TVS 2.0",
                                                    style = MaterialTheme.typography.titleLarge.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "Raider 125 • SmartXonnect",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    },
                                    actions = {
                                        BleStatusPill(
                                            bleState = bleState,
                                            connectedBike = connectedBike,
                                            onClick = openBikeConnect,
                                        )
                                    },
                                )
                            },
                            bottomBar = {
                                Column {
                                    HorizontalDivider(color = statusColors.hairline)
                                    NavigationBar(
                                        containerColor = androidx.compose.ui.graphics.Color.White,
                                        tonalElevation = 0.dp,
                                    ) {
                                        TvsTab.entries.forEach { tab ->
                                            val isSelected = tab != TvsTab.HUB && activeTab == tab
                                            NavigationBarItem(
                                                selected = isSelected,
                                                onClick = {
                                                    if (tab == TvsTab.HUB) {
                                                        showHubSheet = true
                                                    } else {
                                                        activeTab = tab
                                                    }
                                                },
                                                icon = {
                                                    Icon(
                                                        imageVector = tab.icon,
                                                        contentDescription = tab.label,
                                                    )
                                                },
                                                label = {
                                                    Text(
                                                        text = tab.label,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                colors = NavigationBarItemDefaults.colors(
                                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                ),
                                            )
                                        }
                                    }
                                }
                            },
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding),
                            ) {
                                when (activeTab) {
                                    TvsTab.GARAGE -> GarageScreen(
                                        riderName = featureSettings.riderName,
                                        bleState = bleState,
                                        connectedBike = connectedBike,
                                        telemetry = telemetry,
                                        parkedLocation = parkedBike,
                                        onConnectClick = openBikeConnect,
                                        onUpdateRiderName = { newName ->
                                            appContainer.settingsRepo.update { it.copy(riderName = newName) }
                                            if (bleState == BleConnectionState.READY) {
                                                scope.launch {
                                                    val pkt = RaiderHandshakeProtocol.buildRiderNamePacket(newName)
                                                    appContainer.bleManager.sendFeaturePacket(pkt, "TX 5B52 RiderName")
                                                }
                                            }
                                        },
                                        onSaveParkedHere = {
                                            scope.launch {
                                                val loc = appContainer.coordinator.liveState.value.riderLocation
                                                if (loc != null) appContainer.rideRecorder.updateRiderLocation(loc)
                                                appContainer.rideRecorder.markParkedHere()
                                            }
                                        },
                                        onNavigateToParked = { pin ->
                                            activeTab = TvsTab.NAVIGATE
                                            appContainer.coordinator.startWithDestination(
                                                ResolvedDestination(
                                                    latitude = pin.latitude,
                                                    longitude = pin.longitude,
                                                    label = "Parked Raider",
                                                    resolvedUrl = "${pin.latitude},${pin.longitude}",
                                                ),
                                            )
                                        },
                                    )

                                    TvsTab.NAVIGATE, TvsTab.HUB -> NavigationScreen(
                                        state = navState,
                                        readiness = readiness,
                                        rides = rides,
                                        parkedLocation = parkedBike,
                                        mergeTripsUnderOneHour = featureSettings.mergeTripsUnderOneHour,
                                        onSourceModeChange = appContainer.coordinator::setSourceMode,
                                        onSubmitShareText = appContainer.coordinator::handleRawUserInput,
                                        onLaunchGoogleMapsAgain = {
                                            navState.destination?.let {
                                                GoogleMapsLauncher.launchNavigation(
                                                    this@MainActivity,
                                                    it.latitude,
                                                    it.longitude,
                                                )
                                            }
                                        },
                                        onStopNavigation = appContainer.coordinator::stopNavigation,
                                        onSaveDestinationAsReminder = {
                                            val dest = navState.destination ?: return@NavigationScreen
                                            pendingPlaceEditorSeed.value = PlaceEditorSeed(
                                                type = SavedPlaceType.REMINDER,
                                                title = dest.label ?: "Pinned Place",
                                                note = dest.label ?: "",
                                                radiusMeters = featureSettings.defaultReminderDistanceMeters,
                                                point = LatLngPoint(dest.latitude, dest.longitude),
                                                triggerNonce = System.currentTimeMillis(),
                                            )
                                            overlay = HubOverlay.REMINDERS
                                        },
                                        onSaveDestinationAsFavorite = {
                                            val dest = navState.destination ?: return@NavigationScreen
                                            pendingPlaceEditorSeed.value = PlaceEditorSeed(
                                                type = SavedPlaceType.FAVORITE,
                                                title = dest.label ?: "Favourite Place",
                                                radiusMeters = featureSettings.defaultReminderDistanceMeters,
                                                point = LatLngPoint(dest.latitude, dest.longitude),
                                                triggerNonce = System.currentTimeMillis(),
                                            )
                                            overlay = HubOverlay.REMINDERS
                                        },
                                        onSaveParkedHere = {
                                            scope.launch {
                                                val loc = appContainer.coordinator.liveState.value.riderLocation
                                                if (loc != null) appContainer.rideRecorder.updateRiderLocation(loc)
                                                appContainer.rideRecorder.markParkedHere()
                                            }
                                        },
                                        onNavigateToParked = { pin ->
                                            appContainer.coordinator.startWithDestination(
                                                ResolvedDestination(
                                                    latitude = pin.latitude,
                                                    longitude = pin.longitude,
                                                    label = "Parked Raider",
                                                    resolvedUrl = "${pin.latitude},${pin.longitude}",
                                                ),
                                            )
                                        },
                                        onDeleteRide = appContainer.rideRecorder::deleteRide,
                                        onClearRides = appContainer.rideRecorder::clearRides,
                                        onRequestPermissions = {
                                            corePermLauncher.launch(requiredCorePermissions().toTypedArray())
                                        },
                                        onOpenNotificationListenerSettings = {
                                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                        },
                                        onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
                                    )
                                }
                            }
                        }
                        }
                    }
                }

                if (showHubSheet) {
                    HubModulesSheet(
                        pendingReminderCount = savedPlaces.count { it.type == SavedPlaceType.REMINDER && !it.isDone },
                        activeAlertCount = activeReminderAlerts.size,
                        backgroundServicesEnabled = featureSettings.backgroundServicesEnabled,
                        onOpenSettings = { overlay = HubOverlay.SETTINGS },
                        onOpenReminders = { overlay = HubOverlay.REMINDERS },
                        onDismiss = { showHubSheet = false },
                    )
                }

                if (showBikeSheet) {
                    BikeConnectSheet(
                        connectionState = bleState,
                        connectedBike = connectedBike,
                        savedMac = featureSettings.defaultBikeMac,
                        savedName = featureSettings.defaultBikeName,
                        autoConnectEnabled = featureSettings.autoConnectDefaultBike,
                        scannedDevices = scannedDevices,
                        clusterDetection = clusterDetection,
                        lastError = bleError,
                        onScanClick = { appContainer.bleManager.startScan() },
                        onStopScanClick = { appContainer.bleManager.stopScan() },
                        onConnectClick = { bike ->
                            RaiderNavService.ensureStarted(this@MainActivity)
                            appContainer.bleManager.connect(bike.address, bike.name)
                            showBikeSheet = false
                        },
                        onReconnectSaved = {
                            RaiderNavService.ensureStarted(this@MainActivity)
                            appContainer.bleManager.connectSavedBike()
                            showBikeSheet = false
                        },
                        onSetDefaultBike = { bike ->
                            appContainer.bleManager.setDefaultBike(bike.address, bike.name)
                        },
                        onClearDefaultBike = {
                            appContainer.bleManager.clearDefaultBike()
                        },
                        onToggleAutoConnect = { enabled ->
                            appContainer.bleManager.setAutoConnectEnabled(enabled)
                        },
                        onDisconnect = { appContainer.bleManager.disconnect() },
                        onDismiss = {
                            appContainer.bleManager.stopScan()
                            showBikeSheet = false
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(LocationReminderEngine.EXTRA_OPEN_REMINDERS_TAB, false)) {
            openRemindersTabSignal.intValue++
        }
        val captureResult = handleIncomingIntentForReminderPick(intent)
        if (captureResult) {
            openRemindersTabSignal.intValue++
        } else if (handleIncomingIntent(intent)) {
            openNavigateTabSignal.intValue++
        }
    }

    private fun handleIncomingIntentForReminderPick(intent: Intent?): Boolean {
        if (!awaitingMapPickForPlace) return false
        val parsed = SharedLocationParser.parseIntent(intent) ?: return false
        awaitingMapPickForPlace = false
        val currentSeed = pendingPlaceEditorSeed.value
        Thread {
            val resolved = kotlinx.coroutines.runBlocking {
                appContainer.coordinator.resolveShareInput(parsed)
            }
            if (resolved != null) {
                runOnUiThread {
                    pendingPlaceEditorSeed.value = (currentSeed ?: PlaceEditorSeed()).copy(
                        title = currentSeed?.title?.takeIf { it.isNotBlank() } ?: (resolved.label ?: ""),
                        point = LatLngPoint(resolved.latitude, resolved.longitude),
                        triggerNonce = System.currentTimeMillis(),
                    )
                }
            }
        }.start()
        return true
    }

    private fun handleIncomingIntent(intent: Intent?): Boolean {
        val parsed = SharedLocationParser.parseIntent(intent) ?: return false
        if (hasRequiredPermissions(this)) {
            RaiderNavService.ensureStarted(this)
        }
        appContainer.coordinator.handleSharedInput(parsed)
        return true
    }

    private fun hasBackgroundLocationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun openAppLocationSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun requiredCorePermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun hasRequiredPermissions(context: Context): Boolean =
        requiredCorePermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun callPermissionsList(): List<String> = buildList {
        add(Manifest.permission.READ_PHONE_STATE)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
    }

    private fun hasCallPermissions(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasSmsPermissions(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED
}
