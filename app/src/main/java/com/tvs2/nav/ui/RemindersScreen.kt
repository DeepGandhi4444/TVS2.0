package com.tvs2.nav.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tvs2.nav.features.SavedPlace
import com.tvs2.nav.features.SavedPlaceType
import com.tvs2.nav.features.TvsFeatureSettings
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.links.ResolvedDestination
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

data class PlaceEditorSeed(
    val type: SavedPlaceType = SavedPlaceType.REMINDER,
    val title: String = "",
    val note: String = "",
    val favoriteTag: String = SavedPlace.TAG_CUSTOM,
    val radiusMeters: Int = TvsFeatureSettings.DEFAULT_REMINDER_DISTANCE_METERS,
    val point: LatLngPoint? = null,
    val triggerNonce: Long = System.currentTimeMillis(),
)

private enum class PlacesFilter(val label: String) {
    ALL("All"),
    PENDING("Pending"),
    DONE("Done"),
    FAVORITES("Favourites"),
}

/**
 * Focused Reminders & Favourites screen opened from the center 9-dots module hub.
 * Global reminder settings (min distance, vibration duration, interval) live inside Basic Settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersScreen(
    places: List<SavedPlace>,
    distancesMeters: Map<String, Int>,
    activeAlerts: List<SavedPlace>,
    currentLocation: LatLngPoint?,
    isBikeConnected: Boolean,
    monitoringActive: Boolean,
    remindersOnlyWhenConnected: Boolean,
    backgroundServicesEnabled: Boolean,
    defaultDistanceMeters: Int,
    vibrationDurationSeconds: Int,
    alertIntervalSeconds: Int,
    hasBackgroundLocationPermission: Boolean,
    editorSeed: PlaceEditorSeed?,
    onBack: () -> Unit,
    onConsumeEditorSeed: () -> Unit,
    onRequestBackgroundLocation: () -> Unit,
    onAddOrUpdatePlace: (
        type: SavedPlaceType,
        title: String,
        note: String,
        favoriteTag: String,
        radiusMeters: Int,
        lat: Double,
        lng: Double,
    ) -> Unit,
    onToggleReminderDone: (id: String, done: Boolean) -> Unit,
    onDeletePlace: (id: String) -> Unit,
    onNavigateToPlace: (SavedPlace) -> Unit,
    onOpenMapsForPick: () -> Unit,
    onResolveInputToDestination: suspend (String) -> ResolvedDestination?,
    onFetchCurrentGps: suspend () -> LatLngPoint?,
) {
    val scroll = rememberScrollState()
    val statusColors = Tvs2ThemeTokens.status
    var filter by rememberSaveable { mutableStateOf(PlacesFilter.ALL) }
    var activeEditor by remember { mutableStateOf<PlaceEditorSeed?>(null) }

    LaunchedEffect(editorSeed?.triggerNonce) {
        if (editorSeed != null) {
            activeEditor = editorSeed
            onConsumeEditorSeed()
        }
    }

    val favorites = remember(places) { places.filter { it.type == SavedPlaceType.FAVORITE } }
    val homeFav = remember(favorites) {
        favorites.firstOrNull { it.favoriteTag.equals(SavedPlace.TAG_HOME, ignoreCase = true) }
    }
    val workFav = remember(favorites) {
        favorites.firstOrNull { it.favoriteTag.equals(SavedPlace.TAG_WORK, ignoreCase = true) }
    }

    val visiblePlaces = remember(places, filter) {
        when (filter) {
            PlacesFilter.ALL -> places
            PlacesFilter.PENDING -> places.filter { it.type == SavedPlaceType.REMINDER && !it.isDone }
            PlacesFilter.DONE -> places.filter { it.type == SavedPlaceType.REMINDER && it.isDone }
            PlacesFilter.FAVORITES -> places.filter { it.type == SavedPlaceType.FAVORITE }
        }
    }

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
                            text = "Reminders & Favourites",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = "${defaultDistanceMeters}m default • ${vibrationDurationSeconds}s vibrate • every ${alertIntervalSeconds}s",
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
            // Compact Engine Readiness Strip
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (monitoringActive) statusColors.positiveContainer else statusColors.oemCardBg,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (monitoringActive) statusColors.positive.copy(alpha = 0.45f) else statusColors.hairline,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val statusMsg = when {
                        !backgroundServicesEnabled -> "Background services stopped in Settings"
                        remindersOnlyWhenConnected && !isBikeConnected ->
                            "Standby • Arms automatically when bike connects"
                        monitoringActive -> "Active • Monitoring nearby reminder pins"
                        else -> "Add a pending reminder to begin monitoring"
                    }
                    Text(
                        text = statusMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (monitoringActive) statusColors.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (!remindersOnlyWhenConnected && !hasBackgroundLocationPermission) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = statusColors.warningContainer,
                    border = BorderStroke(1.dp, statusColors.warning.copy(alpha = 0.55f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = statusColors.warning)
                            Text(
                                text = "Allow 'All the time' location for offline background geofences.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Button(
                            onClick = onRequestBackgroundLocation,
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                        ) {
                            Text("Allow")
                        }
                    }
                }
            }

            // Active Triggered Alert Card
            if (activeAlerts.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = statusColors.raiderRedContainer,
                    border = BorderStroke(1.5.dp, statusColors.raiderRed),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = statusColors.raiderRed)
                            Text(
                                text = "Reminder Triggered • ${vibrationDurationSeconds}s Vibrate / ${alertIntervalSeconds}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = statusColors.raiderRed,
                            )
                        }
                        activeAlerts.forEach { alert ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                ) {
                                    Text(
                                        text = alert.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = alert.effectiveReminderMessage,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Button(
                                    onClick = { onToggleReminderDone(alert.id, true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = statusColors.raiderRed),
                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                                ) {
                                    Text("Done")
                                }
                            }
                        }
                    }
                }
            }

            // Compact Favourites Bar + Primary Pin Drop Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickFavoriteChip(
                    icon = Icons.Default.Home,
                    label = if (homeFav != null) "Go Home" else "Set Home",
                    configured = homeFav != null,
                    onClick = {
                        if (homeFav != null) {
                            onNavigateToPlace(homeFav)
                        } else {
                            activeEditor = PlaceEditorSeed(
                                type = SavedPlaceType.FAVORITE,
                                title = "Home",
                                favoriteTag = SavedPlace.TAG_HOME,
                                radiusMeters = defaultDistanceMeters,
                                point = currentLocation,
                            )
                        }
                    },
                )
                QuickFavoriteChip(
                    icon = Icons.Default.Work,
                    label = if (workFav != null) "Go Work" else "Set Work",
                    configured = workFav != null,
                    onClick = {
                        if (workFav != null) {
                            onNavigateToPlace(workFav)
                        } else {
                            activeEditor = PlaceEditorSeed(
                                type = SavedPlaceType.FAVORITE,
                                title = "Work",
                                favoriteTag = SavedPlace.TAG_WORK,
                                radiusMeters = defaultDistanceMeters,
                                point = currentLocation,
                            )
                        }
                    },
                )
                QuickFavoriteChip(
                    icon = Icons.Default.Star,
                    label = "+ Favourite",
                    configured = false,
                    onClick = {
                        activeEditor = PlaceEditorSeed(
                            type = SavedPlaceType.FAVORITE,
                            favoriteTag = SavedPlace.TAG_CUSTOM,
                            radiusMeters = defaultDistanceMeters,
                            point = currentLocation,
                        )
                    },
                )
            }

            Button(
                onClick = {
                    activeEditor = PlaceEditorSeed(
                        type = SavedPlaceType.REMINDER,
                        radiusMeters = defaultDistanceMeters,
                        point = currentLocation,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 50.dp),
            ) {
                Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Drop Pin / Add Location Reminder")
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlacesFilter.entries.forEach { tab ->
                    FilterChip(
                        selected = filter == tab,
                        onClick = { filter = tab },
                        label = { Text(tab.label) },
                    )
                }
            }

            if (visiblePlaces.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, statusColors.hairline),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(text = "No saved locations here yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Tap Drop Pin above to place a map pin or pick from Google Maps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                visiblePlaces.forEach { place ->
                    SavedPlaceRowCard(
                        place = place,
                        distanceMeters = distancesMeters[place.id],
                        onToggleDone = { onToggleReminderDone(place.id, !place.isDone) },
                        onNavigate = { onNavigateToPlace(place) },
                        onCreateReminderHere = {
                            activeEditor = PlaceEditorSeed(
                                type = SavedPlaceType.REMINDER,
                                title = place.title,
                                radiusMeters = defaultDistanceMeters,
                                point = LatLngPoint(place.latitude, place.longitude),
                            )
                        },
                        onDelete = { onDeletePlace(place.id) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    val currentSeed = activeEditor
    if (currentSeed != null) {
        AddSavedPlaceSheet(
            seed = currentSeed,
            currentGps = currentLocation,
            defaultDistanceMeters = defaultDistanceMeters,
            onDismiss = { activeEditor = null },
            onOpenMapsForPick = onOpenMapsForPick,
            onResolveInputToDestination = onResolveInputToDestination,
            onFetchCurrentGps = onFetchCurrentGps,
            onSave = { type, title, note, tag, radiusMeters, lat, lng ->
                onAddOrUpdatePlace(type, title, note, tag, radiusMeters, lat, lng)
                activeEditor = null
            },
        )
    }
}

@Composable
private fun QuickFavoriteChip(
    icon: ImageVector,
    label: String,
    configured: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (configured) MaterialTheme.colorScheme.primaryContainer else Color.White,
        border = BorderStroke(
            1.dp,
            if (configured) MaterialTheme.colorScheme.primary else Tvs2ThemeTokens.status.hairline,
        ),
        modifier = Modifier.defaultMinSize(minHeight = 42.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SavedPlaceRowCard(
    place: SavedPlace,
    distanceMeters: Int?,
    onToggleDone: () -> Unit,
    onNavigate: () -> Unit,
    onCreateReminderHere: () -> Unit,
    onDelete: () -> Unit,
) {
    val statusColors = Tvs2ThemeTokens.status
    val isReminder = place.type == SavedPlaceType.REMINDER
    val isInside = isReminder && !place.isDone && distanceMeters != null && distanceMeters <= place.radiusMeters
    val strike = if (isReminder && place.isDone) TextDecoration.LineThrough else TextDecoration.None
    val titleColor = if (isReminder && place.isDone) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isInside) statusColors.raiderRedContainer else Color.White,
        border = BorderStroke(
            width = if (isInside) 1.5.dp else 1.dp,
            color = if (isInside) statusColors.raiderRed else statusColors.hairline,
        ),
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
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .then(if (isReminder) Modifier.clickable { onToggleDone() } else Modifier)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isReminder) {
                        Icon(
                            imageVector = if (place.isDone) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            contentDescription = if (place.isDone) "Mark reminder pending" else "Mark reminder done",
                            tint = if (place.isDone) statusColors.positive else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    } else {
                        val favIcon = when (place.favoriteTag.uppercase()) {
                            SavedPlace.TAG_HOME -> Icons.Default.Home
                            SavedPlace.TAG_WORK -> Icons.Default.Work
                            else -> Icons.Default.Star
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(favIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = place.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                textDecoration = strike,
                            ),
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sub = when {
                            isReminder && place.note.isNotBlank() && place.note != place.title -> place.note
                            else -> String.format(Locale.US, "%.5f, %.5f", place.latitude, place.longitude)
                        }
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodyMedium.copy(textDecoration = strike),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete ${place.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val badgeText = when {
                        isReminder && place.isDone -> "Done"
                        isInside -> "Within ${place.radiusMeters}m"
                        isReminder -> "${place.radiusMeters}m Zone"
                        else -> "Favourite"
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = when {
                            isInside -> statusColors.raiderRed
                            isReminder && place.isDone -> statusColors.positiveContainer
                            else -> MaterialTheme.colorScheme.primaryContainer
                        },
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                isInside -> Color.White
                                isReminder && place.isDone -> statusColors.positive
                                else -> MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }

                    if (distanceMeters != null) {
                        Text(
                            text = if (distanceMeters >= 1000) {
                                String.format(Locale.US, "%.1f km", distanceMeters / 1000.0)
                            } else {
                                "$distanceMeters m"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isReminder) {
                        OutlinedButton(onClick = onToggleDone, modifier = Modifier.defaultMinSize(minHeight = 38.dp)) {
                            if (place.isDone) {
                                Icon(Icons.Default.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Pending")
                            } else {
                                Text("Done")
                            }
                        }
                    } else {
                        OutlinedButton(onClick = onCreateReminderHere, modifier = Modifier.defaultMinSize(minHeight = 38.dp)) {
                            Text("+ Remind")
                        }
                    }
                    Button(onClick = onNavigate, modifier = Modifier.defaultMinSize(minHeight = 38.dp)) {
                        Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Go")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSavedPlaceSheet(
    seed: PlaceEditorSeed,
    currentGps: LatLngPoint?,
    defaultDistanceMeters: Int,
    onDismiss: () -> Unit,
    onOpenMapsForPick: () -> Unit,
    onResolveInputToDestination: suspend (String) -> ResolvedDestination?,
    onFetchCurrentGps: suspend () -> LatLngPoint?,
    onSave: (
        type: SavedPlaceType,
        title: String,
        note: String,
        favoriteTag: String,
        radiusMeters: Int,
        lat: Double,
        lng: Double,
    ) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(seed.type) }
    var favoriteTag by remember { mutableStateOf(seed.favoriteTag) }
    var title by remember { mutableStateOf(seed.title) }
    var note by remember { mutableStateOf(seed.note) }
    var radiusMeters by remember { mutableIntStateOf(seed.radiusMeters.takeIf { it > 0 } ?: defaultDistanceMeters) }
    var selectedPin by remember { mutableStateOf(seed.point ?: currentGps) }
    var pasteInput by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(seed.triggerNonce) {
        type = seed.type
        favoriteTag = seed.favoriteTag
        if (seed.title.isNotBlank()) title = seed.title
        if (seed.note.isNotBlank()) note = seed.note
        if (seed.point != null) selectedPin = seed.point
    }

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
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (type == SavedPlaceType.REMINDER) "New Location Reminder" else "Save Favourite Location",
                style = MaterialTheme.typography.titleLarge,
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SavedPlaceType.entries.forEachIndexed { idx, entry ->
                    SegmentedButton(
                        selected = type == entry,
                        onClick = { type = entry },
                        shape = SegmentedButtonDefaults.itemShape(idx, SavedPlaceType.entries.size),
                    ) {
                        Text(if (entry == SavedPlaceType.REMINDER) "Reminder Pin" else "Favourite")
                    }
                }
            }

            if (type == SavedPlaceType.FAVORITE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        SavedPlace.TAG_HOME to "Home",
                        SavedPlace.TAG_WORK to "Work",
                        SavedPlace.TAG_CUSTOM to "Gym",
                        SavedPlace.TAG_CUSTOM to "TVS Service",
                    ).forEach { (tag, presetTitle) ->
                        FilterChip(
                            selected = favoriteTag == tag && title.equals(presetTitle, ignoreCase = true),
                            onClick = {
                                favoriteTag = tag
                                title = presetTitle
                            },
                            label = { Text(presetTitle) },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(if (type == SavedPlaceType.REMINDER) "Place Label" else "Favourite Name") },
                placeholder = { Text(if (type == SavedPlaceType.REMINDER) "e.g., Medical Store" else "e.g., Home") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (type == SavedPlaceType.REMINDER) {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Work Reminder Note (shown on bike display)") },
                    placeholder = { Text("e.g., Collect parcel / Fuel tank") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Trigger Distance", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = "${radiusMeters} m",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(250, 500, 1000, 1500).forEach { m ->
                            FilterChip(
                                selected = radiusMeters == m,
                                onClick = { radiusMeters = m },
                                label = { Text("${m}m") },
                            )
                        }
                    }
                    Slider(
                        value = radiusMeters.toFloat(),
                        onValueChange = { radiusMeters = ((it / 50f).roundToInt() * 50) },
                        valueRange = TvsFeatureSettings.MIN_REMINDER_DISTANCE_METERS.toFloat()..
                            TvsFeatureSettings.MAX_REMINDER_DISTANCE_METERS.toFloat(),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            statusMessage = "Fetching current GPS..."
                            val gps = onFetchCurrentGps()
                            if (gps != null) {
                                selectedPin = gps
                                statusMessage = "Pinned current GPS"
                            } else {
                                statusMessage = "GPS unavailable — tap directly on the map below"
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp),
                ) {
                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Use My GPS")
                }

                OutlinedButton(
                    onClick = onOpenMapsForPick,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp),
                ) {
                    Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Maps")
                }
            }

            Text(
                text = selectedPin?.let {
                    String.format(Locale.US, "Pin: %.5f, %.5f (tap map to move)", it.latitude, it.longitude)
                } ?: "Tap anywhere on the map below to drop a pin",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )

            MapPinPickerView(
                selectedPin = selectedPin,
                riderLocation = currentGps,
                onPinSelected = { pt ->
                    selectedPin = pt
                    statusMessage = null
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = pasteInput,
                    onValueChange = { pasteInput = it },
                    label = { Text("Or paste Maps link / lat,lng") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val trimmed = pasteInput.trim()
                        if (trimmed.isNotEmpty()) {
                            scope.launch {
                                statusMessage = "Resolving link..."
                                val resolved = onResolveInputToDestination(trimmed)
                                if (resolved != null) {
                                    selectedPin = LatLngPoint(resolved.latitude, resolved.longitude)
                                    if (title.isBlank() && !resolved.label.isNullOrBlank()) {
                                        title = resolved.label
                                    }
                                    statusMessage = "Location resolved"
                                } else {
                                    statusMessage = "Could not extract coordinates from link"
                                }
                            }
                        }
                    },
                ) {
                    Text("Apply")
                }
            }

            if (statusMessage != null) {
                Text(
                    text = statusMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Cancel")
                }
                Button(
                    enabled = selectedPin != null,
                    onClick = {
                        val pin = selectedPin ?: return@Button
                        val cleanTitle = title.trim().ifEmpty {
                            if (type == SavedPlaceType.REMINDER) {
                                note.trim().ifEmpty { "Pinned Reminder" }
                            } else {
                                "Favourite Place"
                            }
                        }
                        onSave(type, cleanTitle, note.trim(), favoriteTag, radiusMeters, pin.latitude, pin.longitude)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(if (type == SavedPlaceType.REMINDER) "Save Reminder" else "Save Favourite")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
