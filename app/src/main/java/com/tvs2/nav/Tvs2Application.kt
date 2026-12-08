package com.tvs2.nav

import android.app.Application
import android.content.Context
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import com.tvs2.nav.features.CallBridgeManager
import com.tvs2.nav.features.DeviceStatusProvider
import com.tvs2.nav.features.LocationReminderEngine
import com.tvs2.nav.features.MediaSessionBridge
import com.tvs2.nav.features.NotificationBridgeRouter
import com.tvs2.nav.features.RideRecorder
import com.tvs2.nav.features.SavedPlacesRepository
import com.tvs2.nav.features.TvsSettingsRepository
import com.tvs2.nav.features.WeatherSyncClient
import com.tvs2.nav.mapsbridge.ArrowBitmapClassifier
import com.tvs2.nav.navigation.NavigationBridgeCoordinator
import com.tvs2.nav.service.RaiderNavService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class AppContainer(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepo = TvsSettingsRepository(context)
    val placesRepo = SavedPlacesRepository(context)
    val bleManager = RaiderBleManager(context).apply {
        bindSettingsRepository(settingsRepo)
    }
    val deviceStatusProvider = DeviceStatusProvider(context)
    val weatherSyncClient = WeatherSyncClient()
    val rideRecorder = RideRecorder(context, bleManager, settingsRepo)
    val reminderEngine = LocationReminderEngine(context, placesRepo, bleManager, settingsRepo)
    val callBridge = CallBridgeManager(context, bleManager, settingsRepo, deviceStatusProvider)
    val notificationRouter = NotificationBridgeRouter(bleManager, settingsRepo, callBridge)
    val mediaBridge = MediaSessionBridge(context, bleManager, settingsRepo)
    val arrowClassifier = ArrowBitmapClassifier(context)
    val coordinator = NavigationBridgeCoordinator(
        context = context,
        bleManager = bleManager,
        arrowClassifier = arrowClassifier,
        settingsRepo = settingsRepo,
        weatherSyncClient = weatherSyncClient,
        rideRecorder = rideRecorder,
        reminderEngine = reminderEngine,
    )

    init {
        deviceStatusProvider.start()
        callBridge.syncRegistration()
        mediaBridge.syncRegistration()

        bleManager.keepaliveProvider = {
            val s = settingsRepo.settings.value
            val phone = deviceStatusProvider.status.value
            val call = callBridge.uiState.value
            val weather = weatherSyncClient.weather.value
            RaiderBleManager.KeepaliveDynamicFields(
                riderName = s.riderName,
                batteryPercent = phone.batteryPercent,
                signalBars = phone.signalBars,
                networkType = phone.networkTypeCode,
                temperatureC = if (s.weatherSyncEnabled && weather.available) weather.temperatureC else 0,
                overSpeedLimitKmh = s.effectiveOverSpeedByteValue(),
                missedCalls = phone.missedCallsCount,
                callerState = call.clusterCallerStateByte,
            )
        }

        // Send ambient weather frame when weather updates while connected
        scope.launch {
            weatherSyncClient.weather.collect { w ->
                if (w.available && settingsRepo.settings.value.weatherSyncEnabled &&
                    bleManager.connectionState.value == BleConnectionState.READY
                ) {
                    val pkt = RaiderHandshakeProtocol.buildClimatePacket(w.temperatureC, w.conditionLabel)
                    bleManager.sendFeaturePacket(pkt, "TX 5B5D Weather(${w.temperatureC}C)")
                }
            }
        }
    }

    fun refreshFeatureBridges() {
        deviceStatusProvider.refreshNow()
        callBridge.syncRegistration()
        mediaBridge.syncRegistration()
        bleManager.syncBackgroundAutoConnect()
        reminderEngine.reregisterAllGeofences()
        reminderEngine.sampleLocationOnce()
    }

    fun setBackgroundServicesEnabled(enabled: Boolean) {
        settingsRepo.setBackgroundServicesEnabled(enabled)
        if (enabled) {
            bleManager.syncBackgroundAutoConnect()
            reminderEngine.reregisterAllGeofences()
        } else {
            bleManager.stopAllBackgroundBleWork()
            reminderEngine.stopAllMonitoring()
            RaiderNavService.stop(appContext)
        }
    }

    private val appContext = context.applicationContext
}

class Tvs2Application : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        container = AppContainer(applicationContext)
    }
}
