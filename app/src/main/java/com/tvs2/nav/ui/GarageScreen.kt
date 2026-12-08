package com.tvs2.nav.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderTelemetryState
import com.tvs2.nav.ble.ScannedBike
import com.tvs2.nav.features.ParkedBikeLocation
import java.util.Locale

@Composable
fun GarageScreen(
    riderName: String,
    bleState: BleConnectionState,
    connectedBike: ScannedBike?,
    telemetry: RaiderTelemetryState,
    parkedLocation: ParkedBikeLocation?,
    onConnectClick: () -> Unit,
    onUpdateRiderName: (String) -> Unit,
    onSaveParkedHere: () -> Unit,
    onNavigateToParked: (ParkedBikeLocation) -> Unit,
) {
    val scroll = rememberScrollState()
    val statusColors = Tvs2ThemeTokens.status
    var editingName by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RaiderShowcaseCard(
            riderName = riderName,
            bleState = bleState,
            connectedBike = connectedBike,
            onConnectClick = onConnectClick,
        )

        // Live Vehicle Telemetry Bento Grid
        Text(
            text = "Live Cluster Vitals",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VitalBentoCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Speed,
                label = "Odometer & Speed",
                primaryValue = if (telemetry.hasLiveTelemetry) {
                    String.format(Locale.US, "%.1f km", telemetry.odometerKm)
                } else {
                    "-- km"
                },
                secondaryValue = if (telemetry.hasLiveTelemetry) {
                    "${telemetry.speedKmh} km/h • ${telemetry.engineRpm} rpm"
                } else {
                    "Connect bike to stream"
                },
            )
            VitalBentoCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.LocalGasStation,
                label = "Fuel & Range (DTE)",
                primaryValue = if (telemetry.hasLiveTelemetry) {
                    "${telemetry.fuelBars}/8 bars"
                } else {
                    "--"
                },
                secondaryValue = if (telemetry.hasLiveTelemetry && telemetry.distanceToEmptyKm > 0) {
                    "Est. ${telemetry.distanceToEmptyKm} km • ${telemetry.averageMileageKmpl} km/l"
                } else {
                    "Waiting for 5A 19 frame"
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VitalBentoCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.BatteryChargingFull,
                label = "Bike Battery & Temp",
                primaryValue = if (telemetry.hasLiveTelemetry && telemetry.batteryVoltage > 0f) {
                    String.format(Locale.US, "%.1f V", telemetry.batteryVoltage)
                } else {
                    "-- V"
                },
                secondaryValue = if (telemetry.hasLiveTelemetry && telemetry.engineTempC > 0) {
                    "Engine ${telemetry.engineTempC}°C"
                } else {
                    "12V electrical check"
                },
            )
            VitalBentoCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Verified,
                label = "Gear & Diagnostics",
                primaryValue = if (telemetry.hasLiveTelemetry) {
                    if (telemetry.gearPosition == 0) "Neutral" else "Gear ${telemetry.gearPosition}"
                } else {
                    "Standby"
                },
                secondaryValue = when {
                    !telemetry.hasLiveTelemetry -> "Health ready"
                    telemetry.milWarningActive || telemetry.fuelSensorFailure -> "Check cluster alert"
                    telemetry.serviceReminderActive -> "Service due soon"
                    else -> "All systems healthy"
                },
                accentTint = if (telemetry.milWarningActive) statusColors.raiderRed else MaterialTheme.colorScheme.primary,
            )
        }

        // Last Parked Location Card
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
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Last Parked Location",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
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
                        String.format(
                            Locale.US,
                            "Saved GPS: %.5f, %.5f (auto-captured on ignition off)",
                            parkedLocation.latitude,
                            parkedLocation.longitude,
                        )
                    } else {
                        "Auto-saved when you switch off your Raider or tap Save Pin Here."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSaveParkedHere,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Save Pin Here")
                    }
                    if (parkedLocation != null) {
                        Button(
                            onClick = { onNavigateToParked(parkedLocation) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Walk to Bike")
                        }
                    }
                }
            }
        }

        // Rider Cluster Greeting Name (0x5B 0x52)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            border = BorderStroke(1.dp, statusColors.hairline),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Cluster Welcome Name (0x5B 0x52)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = riderName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(
                    onClick = { editingName = true },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit rider welcome name",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }

    if (editingName) {
        var draft by remember(riderName) { mutableStateOf(riderName) }
        AlertDialog(
            onDismissRequest = { editingName = false },
            title = { Text("Cluster Welcome Name") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 17) draft = it },
                    label = { Text("Displayed on bike connect (max 17 chars)") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateRiderName(draft.trim().ifEmpty { "TVS Rider" })
                        editingName = false
                    },
                ) {
                    Text("Save & Sync")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingName = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun VitalBentoCard(
    icon: ImageVector,
    label: String,
    primaryValue: String,
    secondaryValue: String,
    modifier: Modifier = Modifier,
    accentTint: Color = MaterialTheme.colorScheme.primary,
) {
    val statusColors = Tvs2ThemeTokens.status
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        border = BorderStroke(1.dp, statusColors.hairline),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentTint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = primaryValue,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = secondaryValue,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
