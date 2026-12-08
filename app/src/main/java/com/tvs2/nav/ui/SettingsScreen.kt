package com.tvs2.nav.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tvs2.nav.features.CallBridgeUiState
import com.tvs2.nav.features.NowPlayingUiState
import com.tvs2.nav.features.PhoneStatusSnapshot
import com.tvs2.nav.features.SocialNotificationSnapshot
import com.tvs2.nav.features.TvsFeatureSettings
import com.tvs2.nav.features.WeatherSnapshot
import kotlin.math.roundToInt

data class FeaturePermissionsStatus(
    val hasPhoneAndCallPerms: Boolean,
    val hasSmsPerms: Boolean,
    val isNotificationListenerEnabled: Boolean,
)

/**
 * Main Settings screen (Basic Settings) opened exclusively via the center 9-dots launcher,
 * with a clean entry point into [Advanced Settings (Developer)].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: TvsFeatureSettings,
    phoneStatus: PhoneStatusSnapshot,
    callState: CallBridgeUiState,
    socialState: SocialNotificationSnapshot,
    nowPlaying: NowPlayingUiState,
    weather: WeatherSnapshot,
    perms: FeaturePermissionsStatus,
    isCompanionAssociated: Boolean,
    onBack: () -> Unit,
    onOpenAdvancedSettings: () -> Unit,
    onToggleBackgroundServices: (Boolean) -> Unit,
    onToggleAutoConnectBike: (Boolean) -> Unit,
    onRequestCompanionSetup: () -> Unit,
    onClearDefaultBike: () -> Unit,
    onOpenBikeConnect: () -> Unit,
    onDefaultDistanceMetersChange: (Int) -> Unit,
    onVibrationDurationSecondsChange: (Int) -> Unit,
    onAlertIntervalSecondsChange: (Int) -> Unit,
    onToggleMergeTripsUnderOneHour: (Boolean) -> Unit,
    onToggleCallAlerts: (Boolean) -> Unit,
    onToggleDnd: (Boolean) -> Unit,
    onToggleSocialAlerts: (Boolean) -> Unit,
    onClearSocialCounts: () -> Unit,
    onToggleSmsAlerts: (Boolean) -> Unit,
    onToggleMediaBridge: (Boolean) -> Unit,
    onToggleWeatherSync: (Boolean) -> Unit,
    onRefreshWeatherNow: () -> Unit,
    onToggleOverSpeed: (Boolean) -> Unit,
    onOverSpeedLimitChange: (Int) -> Unit,
    onOpenNotificationSettings: () -> Unit,
) {
    val scroll = rememberScrollState()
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
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = "Basic Settings • Bike, Battery & Alerts",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Battery & Background Services Master Stop
            FeatureToggleCard(
                icon = Icons.Default.BatterySaver,
                title = "Background Services",
                subtitle = if (settings.backgroundServicesEnabled) {
                    "Running with low-power OS hardware hooks (auto-connect & connected-ride reminders)"
                } else {
                    "Stopped manually — 0% background BLE/GPS battery drain"
                },
                checked = settings.backgroundServicesEnabled,
                onCheckedChange = onToggleBackgroundServices,
                alwaysShowExtra = true,
            ) {
                Text(
                    text = if (settings.backgroundServicesEnabled) {
                        "Turn OFF anytime when off the bike for days to stop all background services."
                    } else {
                        "Turn ON before riding to re-enable seamless auto-connect and reminders."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 2. Seamless Bluetooth Headphone-Style Auto-Connect
            FeatureToggleCard(
                icon = Icons.Default.BluetoothConnected,
                title = "Auto-Connect Default Bike",
                subtitle = if (settings.hasDefaultBike) {
                    "Default: ${settings.defaultBikeName ?: settings.defaultBikeMac}" +
                        if (isCompanionAssociated) " • OS Companion Linked" else ""
                } else {
                    "Star a Raider cluster inside Connect Bike to remember it automatically"
                },
                checked = settings.autoConnectDefaultBike,
                onCheckedChange = onToggleAutoConnectBike,
                alwaysShowExtra = true,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenBikeConnect,
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                    ) {
                        Text(if (settings.hasDefaultBike) "Change Bike" else "Pick Default Bike")
                    }
                    if (settings.hasDefaultBike && !isCompanionAssociated) {
                        Button(
                            onClick = onRequestCompanionSetup,
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                        ) {
                            Text("Enable Instant Wake")
                        }
                    }
                    if (settings.hasDefaultBike) {
                        OutlinedButton(
                            onClick = onClearDefaultBike,
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                        ) {
                            Text("Forget")
                        }
                    }
                }
            }

            // 3. Location Reminder Defaults (Distance, Vibration Duration, Repeat Interval)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color.White,
                border = BorderStroke(1.dp, statusColors.hairline),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Reminder Defaults",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.semantics { heading() },
                    )

                    // Trigger Radius
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.Radar, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text("Min Trigger Distance", style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                text = "${settings.defaultReminderDistanceMeters} m",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(250, 500, 1000, 1500).forEach { meters ->
                                FilterChip(
                                    selected = settings.defaultReminderDistanceMeters == meters,
                                    onClick = { onDefaultDistanceMetersChange(meters) },
                                    label = { Text(if (meters >= 1000) "${meters / 1000.0} km" else "${meters}m") },
                                )
                            }
                        }
                        Slider(
                            value = settings.defaultReminderDistanceMeters.toFloat(),
                            onValueChange = { raw ->
                                onDefaultDistanceMetersChange(((raw / 50f).roundToInt() * 50))
                            },
                            valueRange = TvsFeatureSettings.MIN_REMINDER_DISTANCE_METERS.toFloat()..
                                TvsFeatureSettings.MAX_REMINDER_DISTANCE_METERS.toFloat(),
                        )
                    }

                    HorizontalDivider(color = statusColors.hairline)

                    // Vibration Duration
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.Vibration, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text("Vibration Duration", style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                text = "${settings.reminderVibrationDurationSeconds} s constant",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(1, 3, 5, 8).forEach { sec ->
                                FilterChip(
                                    selected = settings.reminderVibrationDurationSeconds == sec,
                                    onClick = { onVibrationDurationSecondsChange(sec) },
                                    label = { Text("${sec}s") },
                                )
                            }
                        }
                        Slider(
                            value = settings.reminderVibrationDurationSeconds.toFloat(),
                            onValueChange = { onVibrationDurationSecondsChange(it.roundToInt()) },
                            valueRange = TvsFeatureSettings.MIN_VIBRATION_DURATION_SECONDS.toFloat()..
                                TvsFeatureSettings.MAX_VIBRATION_DURATION_SECONDS.toFloat(),
                        )
                    }

                    HorizontalDivider(color = statusColors.hairline)

                    // Repeat Alert Interval
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text("Repeat Alert Interval", style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                text = "Every ${settings.reminderAlertIntervalSeconds} s",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(10, 15, 30, 60).forEach { sec ->
                                FilterChip(
                                    selected = settings.reminderAlertIntervalSeconds == sec,
                                    onClick = { onAlertIntervalSecondsChange(sec) },
                                    label = { Text(if (sec >= 60) "${sec / 60}m" else "${sec}s") },
                                )
                            }
                        }
                        Slider(
                            value = settings.reminderAlertIntervalSeconds.toFloat(),
                            onValueChange = { raw ->
                                onAlertIntervalSecondsChange(((raw / 5f).roundToInt() * 5))
                            },
                            valueRange = TvsFeatureSettings.MIN_REMINDER_INTERVAL_SECONDS.toFloat()..
                                TvsFeatureSettings.MAX_REMINDER_INTERVAL_SECONDS.toFloat(),
                        )
                    }
                }
            }

            // 4. Ride Merging Option
            FeatureToggleCard(
                icon = Icons.Default.Merge,
                title = "Merge Trips Under 1 Hour",
                subtitle = "Combines consecutive rides separated by less than 1 hour break into one trip",
                checked = settings.mergeTripsUnderOneHour,
                onCheckedChange = onToggleMergeTripsUnderOneHour,
            )

            // 5. SmartXonnect Phone Sync & Alert Features
            Text(
                text = "SmartXonnect Cluster Alerts",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = statusColors.oemCardBg,
                border = BorderStroke(1.dp, statusColors.bezelBorderActive.copy(alpha = 0.35f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.BatteryStd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Phone Battery, Network & Clock", style = MaterialTheme.typography.titleMedium)
                        }
                        StatusPill(text = "Auto Sync", positive = true)
                    }
                    Text(
                        text = "Battery: ${phoneStatus.batteryPercent}% • Signal: ${phoneStatus.signalBars}/4 (${phoneStatus.networkLabel}) • Missed Calls: ${phoneStatus.missedCallsCount}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FeatureToggleCard(
                icon = Icons.Default.Call,
                title = "Incoming Call Alert & Handlebar Control",
                subtitle = if (settings.callAlertsEnabled && !perms.hasPhoneAndCallPerms) {
                    "Tap switch to grant Phone & Contacts permission"
                } else if (callState.callerLabel.isNotEmpty()) {
                    "Active Caller: ${callState.callerLabel}"
                } else {
                    "Shows caller name (0x5B 0x43) + accepts/rejects from switchgear"
                },
                checked = settings.callAlertsEnabled,
                onCheckedChange = onToggleCallAlerts,
            )

            FeatureToggleCard(
                icon = Icons.Default.DoNotDisturbOn,
                title = "Do Not Disturb (Silence Cluster Banners)",
                subtitle = "Suppresses call, SMS & social banners on the speedometer while riding",
                checked = settings.doNotDisturbEnabled,
                onCheckedChange = onToggleDnd,
            )

            FeatureToggleCard(
                icon = Icons.Default.NotificationsActive,
                title = "WhatsApp, Instagram & Facebook Alerts",
                subtitle = if (!perms.isNotificationListenerEnabled) {
                    "Requires Notification Access permission"
                } else {
                    "WA ${socialState.whatsappMessages} msgs • IG ${socialState.instagramCount} • FB ${socialState.facebookCount}"
                },
                checked = settings.whatsappSocialAlertsEnabled,
                onCheckedChange = onToggleSocialAlerts,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!perms.isNotificationListenerEnabled) {
                        Button(onClick = onOpenNotificationSettings, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                            Text("Enable Access")
                        }
                    }
                    OutlinedButton(onClick = onClearSocialCounts, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                        Text("Clear Counts")
                    }
                }
            }

            FeatureToggleCard(
                icon = Icons.Default.Sms,
                title = "SMS Alert Banner",
                subtitle = if (settings.smsAlertsEnabled && !perms.hasSmsPerms) {
                    "Tap switch to grant SMS permission"
                } else {
                    "Displays incoming SMS sender preview on cluster"
                },
                checked = settings.smsAlertsEnabled,
                onCheckedChange = onToggleSmsAlerts,
            )

            FeatureToggleCard(
                icon = Icons.Default.MusicNote,
                title = "Media Playback & Handlebar Control",
                subtitle = if (!perms.isNotificationListenerEnabled) {
                    "Requires Notification Access"
                } else if (nowPlaying.trackTitle.isNotEmpty()) {
                    "${nowPlaying.trackTitle} — ${nowPlaying.artistName}"
                } else {
                    "Shows Spotify / YT Music track on cluster + Play/Next/Vol control"
                },
                checked = settings.mediaBridgeEnabled,
                onCheckedChange = onToggleMediaBridge,
            ) {
                if (!perms.isNotificationListenerEnabled) {
                    Button(onClick = onOpenNotificationSettings, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                        Text("Enable Notification Access")
                    }
                }
            }

            FeatureToggleCard(
                icon = Icons.Default.WbSunny,
                title = "Ambient Weather Sync",
                subtitle = if (weather.available) {
                    "${weather.temperatureC}°C • ${weather.conditionLabel} (Open-Meteo)"
                } else {
                    "Syncs ambient °C temperature to cluster on GPS updates"
                },
                checked = settings.weatherSyncEnabled,
                onCheckedChange = onToggleWeatherSync,
            ) {
                OutlinedButton(onClick = onRefreshWeatherNow, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                    Text("Refresh Weather Now")
                }
            }

            FeatureToggleCard(
                icon = Icons.Default.Speed,
                title = "Overspeed Warning Threshold",
                subtitle = if (settings.overSpeedAlertEnabled) {
                    "Cluster alerts at ${settings.overSpeedLimitKmh} km/h"
                } else {
                    "Default Raider threshold (120 km/h)"
                },
                checked = settings.overSpeedAlertEnabled,
                onCheckedChange = onToggleOverSpeed,
            ) {
                Slider(
                    value = settings.overSpeedLimitKmh.toFloat(),
                    onValueChange = { onOverSpeedLimitChange((it / 5f).roundToInt() * 5) },
                    valueRange = 40f..140f,
                )
            }

            // 6. Advanced Settings (Developer) Entry Row
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = statusColors.oemCardBg,
                border = BorderStroke(1.dp, statusColors.bezelBorderActive.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenAdvancedSettings),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Build,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text(
                                text = "Advanced Settings (Developer)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            )
                            Text(
                                text = "Reminder connection override, arrow calibration, bench tests & BLE packet logs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.size(10.dp))
        }
    }
}

@Composable
private fun FeatureToggleCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    alwaysShowExtra: Boolean = false,
    extraContent: (@Composable () -> Unit)? = null,
) {
    val statusColors = Tvs2ThemeTokens.status
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, statusColors.hairline),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(checked = checked, onCheckedChange = onCheckedChange)
            }

            if (extraContent != null && (alwaysShowExtra || checked)) {
                HorizontalDivider(color = statusColors.hairline)
                extraContent()
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, positive: Boolean) {
    val statusColors = Tvs2ThemeTokens.status
    Surface(
        shape = RoundedCornerShape(50),
        color = if (positive) statusColors.positiveContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (positive) statusColors.positive else MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
