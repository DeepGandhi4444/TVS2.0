package com.tvs2.nav.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Row-wise module launcher triggered from the center 9-dots bottom bar button.
 * Currently exposes two dedicated modules: [Settings] and [Reminders].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubModulesSheet(
    pendingReminderCount: Int,
    activeAlertCount: Int,
    backgroundServicesEnabled: Boolean,
    onOpenSettings: () -> Unit,
    onOpenReminders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Modules",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "Quick access to bike configuration & location alerts",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HubModuleRowCard(
                icon = Icons.Default.Settings,
                title = "Settings",
                subtitle = if (backgroundServicesEnabled) {
                    "Auto-connect, battery saver, reminder defaults & advanced tools"
                } else {
                    "Background services paused • Basic & Advanced settings"
                },
                badgeText = if (!backgroundServicesEnabled) "Saver On" else null,
                badgeUrgent = false,
                onClick = {
                    onDismiss()
                    onOpenSettings()
                },
            )

            HubModuleRowCard(
                icon = Icons.Default.NotificationsActive,
                title = "Reminders",
                subtitle = "Drop map pins, manage favourites & configure work alerts",
                badgeText = when {
                    activeAlertCount > 0 -> "$activeAlertCount Active"
                    pendingReminderCount > 0 -> "$pendingReminderCount Pending"
                    else -> null
                },
                badgeUrgent = activeAlertCount > 0,
                onClick = {
                    onDismiss()
                    onOpenReminders()
                },
            )

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun HubModuleRowCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeText: String?,
    badgeUrgent: Boolean,
    onClick: () -> Unit,
) {
    val statusColors = Tvs2ThemeTokens.status
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = statusColors.oemCardBg,
        border = BorderStroke(
            width = 1.dp,
            color = if (badgeUrgent) statusColors.raiderRed else statusColors.hairline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 76.dp)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(
                        color = if (badgeUrgent) statusColors.raiderRedContainer else MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (badgeUrgent) statusColors.raiderRed else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (badgeText != null) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (badgeUrgent) statusColors.raiderRed else MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (badgeUrgent) Color.White else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
