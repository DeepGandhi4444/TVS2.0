package com.tvs2.nav.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.rounded.ForkLeft
import androidx.compose.material.icons.rounded.ForkRight
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.RampLeft
import androidx.compose.material.icons.rounded.RampRight
import androidx.compose.material.icons.rounded.RoundaboutLeft
import androidx.compose.material.icons.rounded.RoundaboutRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material.icons.rounded.UTurnRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.ScannedBike
import com.tvs2.nav.features.ParkedBikeLocation
import com.tvs2.nav.features.RecordedRideEntry
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.navigation.LiveNavigationState
import com.tvs2.nav.navigation.NavManeuver
import com.tvs2.nav.navigation.NavigationSourceMode
import java.util.Locale

data class DeviceReadinessStatus(
    val hasBleAndLocationPerms: Boolean,
    val isNotificationListenerEnabled: Boolean,
    val isIgnoringBatteryOptimizations: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavigationScreen(
    state: LiveNavigationState,
    readiness: DeviceReadinessStatus,
    rides: List<RecordedRideEntry>,
    parkedLocation: ParkedBikeLocation?,
    mergeTripsUnderOneHour: Boolean,
    onSourceModeChange: (NavigationSourceMode) -> Unit,
    onSubmitShareText: (String) -> Unit,
    onLaunchGoogleMapsAgain: () -> Unit,
    onStopNavigation: () -> Unit,
    onSaveDestinationAsReminder: () -> Unit,
    onSaveDestinationAsFavorite: () -> Unit,
    onSaveParkedHere: () -> Unit,
    onNavigateToParked: (ParkedBikeLocation) -> Unit,
    onDeleteRide: (Long) -> Unit,
    onClearRides: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var linkInput by rememberSaveable { mutableStateOf("") }
    var inputError by rememberSaveable { mutableStateOf<String?>(null) }
    var showTripsSubView by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val clipboard = LocalClipboardManager.current
    val statusColors = Tvs2ThemeTokens.status

    val submitDestination: () -> Unit = {
        val trimmed = linkInput.trim()
        if (trimmed.isEmpty()) {
            val clip = clipboard.getText()?.text?.trim().orEmpty()
            if (clip.isNotEmpty()) {
                linkInput = clip
                inputError = null
                onSubmitShareText(clip)
            } else {
                inputError = "Paste a Google Maps link, WhatsApp location, or coordinates."
            }
        } else {
            inputError = null
            onSubmitShareText(trimmed)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
            // Unified Navigate & Trips Sub-View Switcher
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 46.dp),
            ) {
                SegmentedButton(
                    selected = !showTripsSubView,
                    onClick = { showTripsSubView = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    icon = { Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(18.dp)) },
                ) {
                    Text("Route & Maps", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = showTripsSubView,
                    onClick = { showTripsSubView = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    icon = { Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(18.dp)) },
                ) {
                    Text("Trips (${rides.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (showTripsSubView) {
                MergedTripsAndParkedContent(
                    rides = rides,
                    parkedLocation = parkedLocation,
                    mergeTripsUnderOneHour = mergeTripsUnderOneHour,
                    onSaveParkedHere = onSaveParkedHere,
                    onNavigateToParked = onNavigateToParked,
                    onDeleteRide = onDeleteRide,
                    onClearRides = onClearRides,
                )
            } else {
            // 1. Primary Hero: Live Raider Instrument Cluster Mirror
            ClusterMirrorHero(
                state = state,
                onStopNavigation = onStopNavigation,
            )

            // 2. Setup Checklist (shown only until required system access is enabled)
            val allReady = readiness.hasBleAndLocationPerms &&
                readiness.isIgnoringBatteryOptimizations &&
                (state.sourceMode == NavigationSourceMode.STANDALONE_OSRM || readiness.isNotificationListenerEnabled)

            if (!allReady) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = statusColors.warningContainer,
                    border = BorderStroke(1.dp, statusColors.warning.copy(alpha = 0.55f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = statusColors.warning,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Setup Needed Before Riding",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                        if (!readiness.hasBleAndLocationPerms) {
                            SetupRow(
                                label = "Allow Bluetooth and location access",
                                cta = "Allow",
                                onClick = onRequestPermissions,
                            )
                        }
                        if (!readiness.isNotificationListenerEnabled && state.sourceMode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE) {
                            SetupRow(
                                label = "Allow notification access to read Google Maps turns",
                                cta = "Enable",
                                onClick = onOpenNotificationListenerSettings,
                            )
                        }
                        if (!readiness.isIgnoringBatteryOptimizations) {
                            SetupRow(
                                label = "Allow background battery use so BLE stays connected",
                                cta = "Allow",
                                onClick = onRequestBatteryExemption,
                            )
                        }
                    }
                }
            }

            // 3. Navigation Mode Selector (Segmented Control >= 48dp target)
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                NavigationSourceMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = state.sourceMode == mode,
                        onClick = { onSourceModeChange(mode) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = NavigationSourceMode.entries.size,
                        ),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        icon = {
                            Icon(
                                imageVector = if (mode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE) {
                                    Icons.Default.Navigation
                                } else {
                                    Icons.Default.Map
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    ) {
                        Text(
                            text = if (mode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE) {
                                "Google Maps"
                            } else {
                                "In-App Map"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 4. Destination Share / Paste Section
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Send Destination to Bike",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    OutlinedTextField(
                        value = linkInput,
                        onValueChange = {
                            linkInput = it
                            if (inputError != null && it.isNotBlank()) inputError = null
                        },
                        label = { Text("Destination link or coordinates") },
                        placeholder = {
                            Text(
                                text = "https://maps.app.goo.gl/... or 19.0760, 72.8777",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingText = {
                            if (inputError != null) {
                                Text(
                                    text = inputError!!,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else {
                                Text(
                                    text = "Or use Share from WhatsApp or Google Maps to open directly.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        isError = inputError != null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submitDestination() }),
                        trailingIcon = {
                            if (linkInput.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        linkInput = ""
                                        inputError = null
                                    },
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = "Clear destination field",
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        val clip = clipboard.getText()?.text?.trim().orEmpty()
                                        if (clip.isNotEmpty()) {
                                            linkInput = clip
                                            inputError = null
                                        } else {
                                            inputError = "Clipboard is empty."
                                        }
                                    },
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentPaste,
                                        contentDescription = "Paste link from clipboard",
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = submitDestination,
                            enabled = !state.isResolvingLink,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            if (state.isResolvingLink) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Resolving link...")
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Navigation,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (linkInput.isBlank()) "Paste & Navigate" else "Navigate")
                            }
                        }
                        if (state.destination != null && state.sourceMode == NavigationSourceMode.GOOGLE_MAPS_BRIDGE) {
                            OutlinedButton(
                                onClick = onLaunchGoogleMapsAgain,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open Maps")
                            }
                        }
                    }
                    Text(
                        text = state.statusBanner,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.destination != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onSaveDestinationAsReminder,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp),
                            ) {
                                Text("Save 500m Reminder", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onSaveDestinationAsFavorite,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp),
                            ) {
                                Text("Save Favourite", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // 5. Contextual Route Map or Rider Quick Guide
            AnimatedContent(
                targetState = state.sourceMode == NavigationSourceMode.STANDALONE_OSRM || state.route != null,
                transitionSpec = {
                    fadeIn(tween(220)) togetherWith fadeOut(tween(150))
                },
                label = "map-or-guide",
            ) { showMap ->
                if (showMap) {
                    val destPoint = state.destination?.let { LatLngPoint(it.latitude, it.longitude) }
                    MapLibreRouteView(
                        route = state.route,
                        riderLocation = state.riderLocation,
                        destination = destPoint,
                    )
                } else {
                    QuickStartGuideCard()
                }
            }
            }

            Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun MergedTripsAndParkedContent(
    rides: List<RecordedRideEntry>,
    parkedLocation: ParkedBikeLocation?,
    mergeTripsUnderOneHour: Boolean,
    onSaveParkedHere: () -> Unit,
    onNavigateToParked: (ParkedBikeLocation) -> Unit,
    onDeleteRide: (Long) -> Unit,
    onClearRides: () -> Unit,
) {
    val statusColors = Tvs2ThemeTokens.status

    // Parked Pin Quick Card
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = statusColors.oemCardBg,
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Last Parked Bike", style = MaterialTheme.typography.titleMedium)
                }
                if (parkedLocation != null) {
                    Text(
                        text = parkedLocation.savedAtLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = if (parkedLocation != null) {
                    String.format(Locale.US, "%.5f, %.5f (auto-captured on ignition off)", parkedLocation.latitude, parkedLocation.longitude)
                } else {
                    "Auto-saved on ignition off or tap Save Pin Here."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSaveParkedHere, modifier = Modifier.defaultMinSize(minHeight = 42.dp)) {
                    Text("Save Pin Here")
                }
                if (parkedLocation != null) {
                    Button(onClick = { onNavigateToParked(parkedLocation) }, modifier = Modifier.defaultMinSize(minHeight = 42.dp)) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Navigate to Bike")
                    }
                }
            }
        }
    }

    // Recorded Rides List Header
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "Recorded Rides (${rides.size})",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (mergeTripsUnderOneHour) "Merging stops < 1 hour apart (Settings)" else "Each ignition cycle logged separately",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (rides.isNotEmpty()) {
            OutlinedButton(onClick = onClearRides, modifier = Modifier.defaultMinSize(minHeight = 36.dp)) {
                Text("Clear")
            }
        }
    }

    if (rides.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = androidx.compose.ui.graphics.Color.White,
            border = BorderStroke(1.dp, statusColors.hairline),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("No Rides Logged Yet", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Ride distance, duration, speeds & mileage from live cluster telemetry are recorded here automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        rides.forEach { ride ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = androidx.compose.ui.graphics.Color.White,
                border = BorderStroke(1.dp, statusColors.hairline),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = ride.startedAtLabel,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = String.format(Locale.US, "%.1f km", ride.distanceKm),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (ride.segmentCount > 1) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = "${ride.segmentCount} stops",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${ride.durationMinutes} min • Top ${ride.topSpeedKmh} km/h • Avg ${ride.avgSpeedKmh} km/h • ${ride.avgMileageKmpl} km/l",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDeleteRide(ride.id) }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete ride", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun BleStatusPill(
    bleState: BleConnectionState,
    connectedBike: ScannedBike?,
    onClick: () -> Unit,
) {
    val statusColors = Tvs2ThemeTokens.status
    val (indicatorColor, icon, labelText) = when (bleState) {
        BleConnectionState.READY -> Triple(
            statusColors.positive,
            Icons.Default.BluetoothConnected,
            connectedBike?.name?.take(12) ?: "Connected",
        )
        BleConnectionState.SCANNING -> Triple(
            statusColors.warning,
            Icons.AutoMirrored.Filled.BluetoothSearching,
            "Scanning",
        )
        BleConnectionState.CONNECTING, BleConnectionState.DISCOVERING -> Triple(
            statusColors.warning,
            Icons.AutoMirrored.Filled.BluetoothSearching,
            "Connecting",
        )
        BleConnectionState.DISCONNECTED -> Triple(
            MaterialTheme.colorScheme.error,
            Icons.Default.Bluetooth,
            "Connect Bike",
        )
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (bleState == BleConnectionState.READY) {
                statusColors.positive.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.outline
            },
        ),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics {
                role = Role.Button
                contentDescription = "Bike Bluetooth status: $labelText. Tap to manage connection."
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(indicatorColor, CircleShape),
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ClusterMirrorHero(
    state: LiveNavigationState,
    onStopNavigation: () -> Unit,
) {
    val statusColors = Tvs2ThemeTokens.status
    val borderColor = if (state.isNavigating) {
        statusColors.bezelBorderActive
    } else {
        statusColors.bezelBorderIdle
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = statusColors.bezelBg,
        border = BorderStroke(1.5.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = if (state.isNavigating) {
                                    statusColors.positive
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                shape = CircleShape,
                            ),
                    )
                    Text(
                        text = if (state.isNavigating) "Cluster Display Live • 2s Sync" else "Cluster Display Standby",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.isNavigating) {
                            statusColors.positive
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (state.isNavigating) {
                    OutlinedButton(
                        onClick = onStopNavigation,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 12.dp,
                            vertical = 8.dp,
                        ),
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Stop Nav",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            HorizontalDivider(color = statusColors.hairline)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Surface(
                    modifier = Modifier.size(72.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = maneuverIcon(state.maneuver),
                            contentDescription = maneuverLabel(state.maneuver),
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(44.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (state.isNavigating || state.distanceToNextTurnMeters > 0) {
                            formatDistance(state.distanceToNextTurnMeters)
                        } else {
                            "--"
                        },
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = state.instructionText.ifEmpty { "Ready for turn-by-turn direction" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Remaining ${formatDistance(state.totalDistanceMeters)}  •  ${state.etaMinutes} min",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickStartGuideCard() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "How It Works",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            GuideStepRow(
                icon = Icons.Default.Bluetooth,
                text = "Pair your TVS Raider once using Connect Bike above.",
            )
            GuideStepRow(
                icon = Icons.Default.Share,
                text = "Share any pin from WhatsApp or Google Maps to tvs2.0.",
            )
            GuideStepRow(
                icon = Icons.Default.TwoWheeler,
                text = "Turn arrows, road names, and ETA stream straight to your cluster.",
            )
        }
    }
}

@Composable
private fun GuideStepRow(
    icon: ImageVector,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SetupRow(
    label: String,
    cta: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        )
        Button(
            onClick = onClick,
            modifier = Modifier.defaultMinSize(minWidth = 84.dp, minHeight = 48.dp),
        ) {
            Text(cta)
        }
    }
}

private fun maneuverIcon(maneuver: NavManeuver): ImageVector = when (maneuver) {
    NavManeuver.TURN_LEFT -> Icons.Filled.TurnLeft
    NavManeuver.TURN_RIGHT -> Icons.Filled.TurnRight
    NavManeuver.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
    NavManeuver.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
    NavManeuver.SHARP_LEFT -> Icons.Filled.TurnSharpLeft
    NavManeuver.SHARP_RIGHT -> Icons.Filled.TurnSharpRight
    NavManeuver.KEEP_LEFT -> Icons.Rounded.ForkLeft
    NavManeuver.KEEP_RIGHT -> Icons.Rounded.ForkRight
    NavManeuver.RAMP_LEFT -> Icons.Rounded.RampLeft
    NavManeuver.RAMP_RIGHT -> Icons.Rounded.RampRight
    NavManeuver.MERGE_LEFT, NavManeuver.MERGE_RIGHT -> Icons.Rounded.Merge
    NavManeuver.U_TURN_LEFT -> Icons.Rounded.UTurnLeft
    NavManeuver.U_TURN_RIGHT -> Icons.Rounded.UTurnRight
    NavManeuver.ARRIVE -> Icons.Default.Flag
    NavManeuver.ROUNDABOUT_COUNTERCLOCKWISE -> Icons.Rounded.RoundaboutLeft
    NavManeuver.ROUNDABOUT_ENTER,
    NavManeuver.ROUNDABOUT_EXIT_1,
    NavManeuver.ROUNDABOUT_EXIT_2,
    NavManeuver.ROUNDABOUT_EXIT_3,
    NavManeuver.ROUNDABOUT_EXIT_4,
    NavManeuver.ROUNDABOUT_EXIT_5,
    NavManeuver.ROUNDABOUT_EXIT_6,
    NavManeuver.ROUNDABOUT_EXIT_7,
    NavManeuver.ROUNDABOUT_CLOCKWISE,
    -> Icons.Rounded.RoundaboutRight
    NavManeuver.REROUTING -> Icons.Default.Refresh
    NavManeuver.KEEP_MIDDLE,
    NavManeuver.DEPART,
    NavManeuver.STRAIGHT,
    -> Icons.Default.ArrowUpward
}

private fun maneuverLabel(maneuver: NavManeuver): String = when (maneuver) {
    NavManeuver.TURN_LEFT -> "Turn left"
    NavManeuver.TURN_RIGHT -> "Turn right"
    NavManeuver.SLIGHT_LEFT -> "Bear left"
    NavManeuver.SLIGHT_RIGHT -> "Bear right"
    NavManeuver.SHARP_LEFT -> "Sharp left"
    NavManeuver.SHARP_RIGHT -> "Sharp right"
    NavManeuver.KEEP_LEFT -> "Keep left"
    NavManeuver.KEEP_RIGHT -> "Keep right"
    NavManeuver.KEEP_MIDDLE -> "Keep middle"
    NavManeuver.RAMP_LEFT -> "Take ramp left"
    NavManeuver.RAMP_RIGHT -> "Take ramp right"
    NavManeuver.MERGE_LEFT -> "Merge left"
    NavManeuver.MERGE_RIGHT -> "Merge right"
    NavManeuver.U_TURN_LEFT -> "U-turn left"
    NavManeuver.U_TURN_RIGHT -> "U-turn right"
    NavManeuver.DEPART -> "Depart"
    NavManeuver.ARRIVE -> "Arrive at destination"
    NavManeuver.REROUTING -> "Rerouting"
    NavManeuver.STRAIGHT -> "Continue straight"
    NavManeuver.ROUNDABOUT_ENTER,
    NavManeuver.ROUNDABOUT_EXIT_1,
    NavManeuver.ROUNDABOUT_EXIT_2,
    NavManeuver.ROUNDABOUT_EXIT_3,
    NavManeuver.ROUNDABOUT_EXIT_4,
    NavManeuver.ROUNDABOUT_EXIT_5,
    NavManeuver.ROUNDABOUT_EXIT_6,
    NavManeuver.ROUNDABOUT_EXIT_7,
    NavManeuver.ROUNDABOUT_CLOCKWISE,
    NavManeuver.ROUNDABOUT_COUNTERCLOCKWISE,
    -> "Roundabout ahead"
}

private fun formatDistance(meters: Int): String =
    if (meters >= 1000) String.format(Locale.US, "%.1f km", meters / 1000.0) else "$meters m"
