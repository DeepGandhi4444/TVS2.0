package com.tvs2.nav.features

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class TvsFeatureSettings(
    val riderName: String = RaiderHandshakeProtocol.DEFAULT_RIDER_NAME,
    val callAlertsEnabled: Boolean = false,
    val whatsappSocialAlertsEnabled: Boolean = false,
    val smsAlertsEnabled: Boolean = false,
    val mediaBridgeEnabled: Boolean = false,
    val weatherSyncEnabled: Boolean = false,
    val overSpeedAlertEnabled: Boolean = false,
    val overSpeedLimitKmh: Int = 80,
    val doNotDisturbEnabled: Boolean = false,
    val continuousQuickTestEnabled: Boolean = true,
    val defaultBikeMac: String? = null,
    val defaultBikeName: String? = null,
    val autoConnectDefaultBike: Boolean = true,
    val backgroundServicesEnabled: Boolean = true,
    val remindersOnlyWhenConnected: Boolean = true,
    val defaultReminderDistanceMeters: Int = DEFAULT_REMINDER_DISTANCE_METERS,
    val reminderVibrationDurationSeconds: Int = DEFAULT_VIBRATION_DURATION_SECONDS,
    val reminderAlertIntervalSeconds: Int = DEFAULT_REMINDER_INTERVAL_SECONDS,
    val mergeTripsUnderOneHour: Boolean = true,
) {
    fun effectiveOverSpeedByteValue(): Int =
        if (overSpeedAlertEnabled) overSpeedLimitKmh.coerceIn(30, 200)
        else RaiderHandshakeProtocol.DEFAULT_OVERSPEED_KMH

    val hasDefaultBike: Boolean
        get() = !defaultBikeMac.isNullOrBlank()

    companion object {
        const val DEFAULT_REMINDER_INTERVAL_SECONDS = 15
        const val MIN_REMINDER_INTERVAL_SECONDS = 5
        const val MAX_REMINDER_INTERVAL_SECONDS = 120

        const val DEFAULT_REMINDER_DISTANCE_METERS = 500
        const val MIN_REMINDER_DISTANCE_METERS = 100
        const val MAX_REMINDER_DISTANCE_METERS = 2000

        const val DEFAULT_VIBRATION_DURATION_SECONDS = 3
        const val MIN_VIBRATION_DURATION_SECONDS = 1
        const val MAX_VIBRATION_DURATION_SECONDS = 10
    }
}

/**
 * Persistent preferences store for TVS Connect feature toggles, rider profile,
 * overspeed alert threshold, DND mode, and parked bike GPS pin.
 */
class TvsSettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<TvsFeatureSettings> = _settings.asStateFlow()

    private fun loadSettings(): TvsFeatureSettings = TvsFeatureSettings(
        riderName = prefs.getString(KEY_RIDER_NAME, RaiderHandshakeProtocol.DEFAULT_RIDER_NAME)
            ?.ifBlank { RaiderHandshakeProtocol.DEFAULT_RIDER_NAME }
            ?: RaiderHandshakeProtocol.DEFAULT_RIDER_NAME,
        callAlertsEnabled = prefs.getBoolean(KEY_CALL_ALERTS, false),
        whatsappSocialAlertsEnabled = prefs.getBoolean(KEY_SOCIAL_ALERTS, false),
        smsAlertsEnabled = prefs.getBoolean(KEY_SMS_ALERTS, false),
        mediaBridgeEnabled = prefs.getBoolean(KEY_MEDIA_BRIDGE, false),
        weatherSyncEnabled = prefs.getBoolean(KEY_WEATHER_SYNC, false),
        overSpeedAlertEnabled = prefs.getBoolean(KEY_OVERSPEED_ENABLED, false),
        overSpeedLimitKmh = prefs.getInt(KEY_OVERSPEED_KMH, 80).coerceIn(30, 200),
        doNotDisturbEnabled = prefs.getBoolean(KEY_DND, false),
        continuousQuickTestEnabled = prefs.getBoolean(KEY_CONTINUOUS_QUICK_TEST, true),
        defaultBikeMac = prefs.getString(KEY_DEFAULT_BIKE_MAC, null)?.takeIf { it.isNotBlank() },
        defaultBikeName = prefs.getString(KEY_DEFAULT_BIKE_NAME, null)?.takeIf { it.isNotBlank() },
        autoConnectDefaultBike = prefs.getBoolean(KEY_AUTO_CONNECT_DEFAULT_BIKE, true),
        backgroundServicesEnabled = prefs.getBoolean(KEY_BG_SERVICES_ENABLED, true),
        remindersOnlyWhenConnected = prefs.getBoolean(KEY_REMINDERS_ONLY_CONNECTED, true),
        defaultReminderDistanceMeters = prefs.getInt(
            KEY_REMINDER_DEFAULT_DIST_M,
            TvsFeatureSettings.DEFAULT_REMINDER_DISTANCE_METERS,
        ).coerceIn(
            TvsFeatureSettings.MIN_REMINDER_DISTANCE_METERS,
            TvsFeatureSettings.MAX_REMINDER_DISTANCE_METERS,
        ),
        reminderVibrationDurationSeconds = prefs.getInt(
            KEY_REMINDER_VIBRATION_SEC,
            TvsFeatureSettings.DEFAULT_VIBRATION_DURATION_SECONDS,
        ).coerceIn(
            TvsFeatureSettings.MIN_VIBRATION_DURATION_SECONDS,
            TvsFeatureSettings.MAX_VIBRATION_DURATION_SECONDS,
        ),
        reminderAlertIntervalSeconds = prefs.getInt(
            KEY_REMINDER_INTERVAL_SEC,
            TvsFeatureSettings.DEFAULT_REMINDER_INTERVAL_SECONDS,
        ).coerceIn(
            TvsFeatureSettings.MIN_REMINDER_INTERVAL_SECONDS,
            TvsFeatureSettings.MAX_REMINDER_INTERVAL_SECONDS,
        ),
        mergeTripsUnderOneHour = prefs.getBoolean(KEY_MERGE_TRIPS_UNDER_1H, true),
    )

    fun setDefaultBike(mac: String?, name: String?) {
        update {
            it.copy(
                defaultBikeMac = mac?.takeIf { m -> m.isNotBlank() },
                defaultBikeName = name?.takeIf { n -> n.isNotBlank() },
            )
        }
    }

    fun setAutoConnectEnabled(enabled: Boolean) {
        update { it.copy(autoConnectDefaultBike = enabled) }
    }

    fun setBackgroundServicesEnabled(enabled: Boolean) {
        update { it.copy(backgroundServicesEnabled = enabled) }
    }

    fun setRemindersOnlyWhenConnected(onlyConnected: Boolean) {
        update { it.copy(remindersOnlyWhenConnected = onlyConnected) }
    }

    fun setDefaultReminderDistanceMeters(meters: Int) {
        val clamped = meters.coerceIn(
            TvsFeatureSettings.MIN_REMINDER_DISTANCE_METERS,
            TvsFeatureSettings.MAX_REMINDER_DISTANCE_METERS,
        )
        update { it.copy(defaultReminderDistanceMeters = clamped) }
    }

    fun setReminderVibrationDurationSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            TvsFeatureSettings.MIN_VIBRATION_DURATION_SECONDS,
            TvsFeatureSettings.MAX_VIBRATION_DURATION_SECONDS,
        )
        update { it.copy(reminderVibrationDurationSeconds = clamped) }
    }

    fun setReminderAlertIntervalSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            TvsFeatureSettings.MIN_REMINDER_INTERVAL_SECONDS,
            TvsFeatureSettings.MAX_REMINDER_INTERVAL_SECONDS,
        )
        update { it.copy(reminderAlertIntervalSeconds = clamped) }
    }

    fun setMergeTripsUnderOneHour(enabled: Boolean) {
        update { it.copy(mergeTripsUnderOneHour = enabled) }
    }

    fun update(transform: (TvsFeatureSettings) -> TvsFeatureSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        val editor = prefs.edit()
            .putString(KEY_RIDER_NAME, next.riderName)
            .putBoolean(KEY_CALL_ALERTS, next.callAlertsEnabled)
            .putBoolean(KEY_SOCIAL_ALERTS, next.whatsappSocialAlertsEnabled)
            .putBoolean(KEY_SMS_ALERTS, next.smsAlertsEnabled)
            .putBoolean(KEY_MEDIA_BRIDGE, next.mediaBridgeEnabled)
            .putBoolean(KEY_WEATHER_SYNC, next.weatherSyncEnabled)
            .putBoolean(KEY_OVERSPEED_ENABLED, next.overSpeedAlertEnabled)
            .putInt(KEY_OVERSPEED_KMH, next.overSpeedLimitKmh)
            .putBoolean(KEY_DND, next.doNotDisturbEnabled)
            .putBoolean(KEY_CONTINUOUS_QUICK_TEST, next.continuousQuickTestEnabled)
            .putBoolean(KEY_AUTO_CONNECT_DEFAULT_BIKE, next.autoConnectDefaultBike)
            .putBoolean(KEY_BG_SERVICES_ENABLED, next.backgroundServicesEnabled)
            .putBoolean(KEY_REMINDERS_ONLY_CONNECTED, next.remindersOnlyWhenConnected)
            .putInt(KEY_REMINDER_DEFAULT_DIST_M, next.defaultReminderDistanceMeters)
            .putInt(KEY_REMINDER_VIBRATION_SEC, next.reminderVibrationDurationSeconds)
            .putInt(KEY_REMINDER_INTERVAL_SEC, next.reminderAlertIntervalSeconds)
            .putBoolean(KEY_MERGE_TRIPS_UNDER_1H, next.mergeTripsUnderOneHour)
        if (next.defaultBikeMac.isNullOrBlank()) {
            editor.remove(KEY_DEFAULT_BIKE_MAC).remove(KEY_DEFAULT_BIKE_NAME)
        } else {
            editor.putString(KEY_DEFAULT_BIKE_MAC, next.defaultBikeMac)
                .putString(KEY_DEFAULT_BIKE_NAME, next.defaultBikeName ?: "TVS Raider")
        }
        editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "tvs2_feature_settings"
        private const val KEY_RIDER_NAME = "rider_name"
        private const val KEY_CALL_ALERTS = "call_alerts"
        private const val KEY_SOCIAL_ALERTS = "social_alerts"
        private const val KEY_SMS_ALERTS = "sms_alerts"
        private const val KEY_MEDIA_BRIDGE = "media_bridge"
        private const val KEY_WEATHER_SYNC = "weather_sync"
        private const val KEY_OVERSPEED_ENABLED = "overspeed_enabled"
        private const val KEY_OVERSPEED_KMH = "overspeed_kmh"
        private const val KEY_DND = "do_not_disturb"
        private const val KEY_CONTINUOUS_QUICK_TEST = "continuous_quick_test"
        private const val KEY_DEFAULT_BIKE_MAC = "default_bike_mac"
        private const val KEY_DEFAULT_BIKE_NAME = "default_bike_name"
        private const val KEY_AUTO_CONNECT_DEFAULT_BIKE = "auto_connect_default_bike"
        private const val KEY_BG_SERVICES_ENABLED = "background_services_enabled"
        private const val KEY_REMINDERS_ONLY_CONNECTED = "reminders_only_when_connected"
        private const val KEY_REMINDER_DEFAULT_DIST_M = "reminder_default_distance_m"
        private const val KEY_REMINDER_VIBRATION_SEC = "reminder_vibration_duration_sec"
        private const val KEY_REMINDER_INTERVAL_SEC = "reminder_alert_interval_sec"
        private const val KEY_MERGE_TRIPS_UNDER_1H = "merge_trips_under_1h"
    }
}
