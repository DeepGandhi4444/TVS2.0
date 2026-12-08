package com.tvs2.nav.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tvs2.nav.ble.BleHexLogEntry
import com.tvs2.nav.ble.ClusterDetectionState
import com.tvs2.nav.navigation.ClusterProfile
import com.tvs2.nav.navigation.LiveNavigationState
import com.tvs2.nav.navigation.NavManeuver

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BleDebugScreen(
    state: LiveNavigationState,
    clusterDetection: ClusterDetectionState,
    hexLogs: List<BleHexLogEntry>,
    continuousRepeatEnabled: Boolean,
    remindersOnlyWhenConnected: Boolean,
    reminderMonitoringActive: Boolean,
    onRemindersOnlyWhenConnectedChange: (Boolean) -> Unit,
    onTestReminderAlertNow: () -> Unit,
    onContinuousRepeatChange: (Boolean) -> Unit,
    onClusterProfileChange: (ClusterProfile) -> Unit,
    onSendTestTurn: (NavManeuver, String) -> Unit,
    onStopNav: () -> Unit,
    onCalibrateArrow: (NavManeuver) -> Unit,
    onClearCalibrations: () -> Unit,
    onBack: () -> Unit,
) {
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
                            contentDescription = "Back to settings",
                        )
                    }
                },
                title = {
                    Text(
                        text = "Advanced Settings (Developer)",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Developer Reminder Connection Override & Calibration Test
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = statusColors.oemCardBg,
                border = BorderStroke(1.dp, statusColors.bezelBorderActive.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                        ) {
                            Text(
                                text = "Reminders Only When Bike Connected",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (remindersOnlyWhenConnected) {
                                    "ON (Recommended) • Engine: ${if (reminderMonitoringActive) "Active (Bike Connected)" else "Idle until Bike Connects"}"
                                } else {
                                    "OFF (Developer Test) • Engine: ${if (reminderMonitoringActive) "Active Offline/On-Foot" else "No Pending Reminders"}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = remindersOnlyWhenConnected,
                            onCheckedChange = onRemindersOnlyWhenConnectedChange,
                        )
                    }
                    OutlinedButton(
                        onClick = onTestReminderAlertNow,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text("Test Configured Vibrate & Cluster Reminder")
                    }
                }
            }

            // Cluster Profile Selector
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Cluster Pictogram Profile",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "Detected: ${clusterDetection.lastFrameType} • LCD=${clusterDetection.detectedLcd} • NewFW=${clusterDetection.detectedNewCluster}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ClusterProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = state.clusterProfile == profile,
                                onClick = { onClusterProfileChange(profile) },
                                label = {
                                    Text(
                                        text = profile.label,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }
            }

            // Parked Bench Test Buttons
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Parked Bike Test Packets",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TestTurnButton("Right", NavManeuver.TURN_RIGHT, "Right: MG Road", onSendTestTurn)
                        TestTurnButton("Left", NavManeuver.TURN_LEFT, "Left: Ring Road", onSendTestTurn)
                        TestTurnButton("Flyover R", NavManeuver.KEEP_RIGHT, "Keep R: Flyover", onSendTestTurn)
                        TestTurnButton("Service L", NavManeuver.KEEP_LEFT, "Keep L: Service", onSendTestTurn)
                        TestTurnButton("Straight", NavManeuver.STRAIGHT, "Straight: NH48", onSendTestTurn)
                        FilterChip(
                            selected = continuousRepeatEnabled,
                            onClick = { onContinuousRepeatChange(!continuousRepeatEnabled) },
                            label = { Text("2s Repeat") },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        )
                        OutlinedButton(
                            onClick = onStopNav,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("End Nav")
                        }
                    }
                }
            }

            // Captured Google Maps Arrow Inspector + 1-Tap Calibration
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Arrow Icon Calibration",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                        OutlinedButton(
                            onClick = onClearCalibrations,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Reset Learned")
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val bmp = state.lastArrowBitmap
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .background(statusColors.bezelBg, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Captured Google Maps maneuver arrow",
                                    modifier = Modifier.size(44.dp),
                                )
                            } else {
                                Text(
                                    text = "None",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            val confStr = state.lastArrowConfidence?.let { "${(it * 100).toInt()}%" } ?: "N/A"
                            Text(
                                text = "Match: ${state.maneuver.name} ($confStr)" +
                                    if (state.lastArrowCalibrated) " [Calibrated]" else "",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = state.instructionText.ifEmpty { "Waiting for active Google Maps turn" },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (state.lastArrowFingerprint != null) {
                        Text(
                            text = "Re-map captured icon to:",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                NavManeuver.STRAIGHT to "Straight",
                                NavManeuver.TURN_LEFT to "Left",
                                NavManeuver.TURN_RIGHT to "Right",
                                NavManeuver.KEEP_LEFT to "Keep L",
                                NavManeuver.KEEP_RIGHT to "Keep R",
                                NavManeuver.RAMP_RIGHT to "Ramp R",
                                NavManeuver.U_TURN_RIGHT to "U-Turn",
                            ).forEach { (man, label) ->
                                FilterChip(
                                    selected = state.maneuver == man,
                                    onClick = { onCalibrateArrow(man) },
                                    label = { Text(label) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                )
                            }
                        }
                    }
                }
            }

            // BLE Hex Log
            Text(
                text = "BLE Packet Log (${hexLogs.size})",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                shape = RoundedCornerShape(14.dp),
                color = statusColors.bezelBg,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                if (hexLogs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No BLE packets logged yet. Connect your bike or tap a test turn above.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(hexLogs, key = { it.id }) { entry ->
                            val color = when (entry.direction) {
                                "TX" -> MaterialTheme.colorScheme.primary
                                "RX" -> statusColors.positive
                                "ERR" -> MaterialTheme.colorScheme.error
                                else -> statusColors.warning
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${entry.timestamp} [${entry.direction}] ${entry.note}\n${entry.hex}".trim(),
                                    color = color,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                HorizontalDivider(color = statusColors.hairline)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun TestTurnButton(
    label: String,
    maneuver: NavManeuver,
    instruction: String,
    onSendTestTurn: (NavManeuver, String) -> Unit,
) {
    Button(
        onClick = { onSendTestTurn(maneuver, instruction) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
    ) {
        Text(label)
    }
}
