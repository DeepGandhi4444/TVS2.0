package com.tvs2.nav.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.ScannedBike
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private const val TOTAL_360_FRAMES = 72
private const val INITIAL_360_FRAME = 8

private object Raider360FrameCache {
    private val cache = LruCache<Int, ImageBitmap>(40)

    fun getOrNull(index: Int): ImageBitmap? = synchronized(cache) { cache.get(index) }

    fun loadSync(context: Context, index: Int): ImageBitmap? {
        val safeIdx = ((index % TOTAL_360_FRAMES) + TOTAL_360_FRAMES) % TOTAL_360_FRAMES
        getOrNull(safeIdx)?.let { return it }
        val assetPath = String.format(Locale.US, "raider360/frame_%02d.webp", safeIdx)
        val bmp = runCatching {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = 2 // 1920x1080 -> 960x540 crisp retina card render
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
            }
        }.getOrNull() ?: return null
        synchronized(cache) { cache.put(safeIdx, bmp) }
        return bmp
    }
}

/**
 * Interactive 72-frame high-resolution 360° turntable showcase of the TVS Raider 125.
 * Drag horizontally anywhere on the bike stage to spin smoothly 360°.
 */
@Composable
fun RaiderShowcaseCard(
    riderName: String,
    bleState: BleConnectionState,
    connectedBike: ScannedBike?,
    onConnectClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val statusColors = Tvs2ThemeTokens.status
    var frameIndex by remember { mutableIntStateOf(INITIAL_360_FRAME) }
    var dragRemainderPx by remember { mutableFloatStateOf(0f) }
    var stageWidthPx by remember { mutableIntStateOf(900) }

    // Decode active frame immediately from cache (or background on first load) and prefetch neighbors.
    val currentBitmap by produceState<ImageBitmap?>(
        initialValue = Raider360FrameCache.getOrNull(frameIndex),
        key1 = frameIndex,
    ) {
        value = Raider360FrameCache.getOrNull(frameIndex) ?: withContext(Dispatchers.IO) {
            Raider360FrameCache.loadSync(context, frameIndex)
        }
    }

    LaunchedEffect(frameIndex) {
        withContext(Dispatchers.IO) {
            for (delta in 1..10) {
                Raider360FrameCache.loadSync(context, frameIndex + delta)
                Raider360FrameCache.loadSync(context, frameIndex - delta)
            }
        }
    }

    val isReady = bleState == BleConnectionState.READY
    val borderColor = if (isReady) statusColors.bezelBorderActive else statusColors.hairline

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = Color.White,
        border = BorderStroke(1.5.dp, borderColor),
        shadowElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top OEM Header Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(statusColors.raiderRed, CircleShape),
                        )
                        Text(
                            text = "TVS RAIDER 125",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "360° Studio • $riderName",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isReady) statusColors.positiveContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.BluetoothConnected,
                            contentDescription = null,
                            tint = if (isReady) statusColors.positive else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = when (bleState) {
                                BleConnectionState.READY -> connectedBike?.name ?: "Linked"
                                BleConnectionState.CONNECTING, BleConnectionState.DISCOVERING -> "Linking"
                                BleConnectionState.SCANNING -> "Scanning"
                                BleConnectionState.DISCONNECTED -> "Standby"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isReady) statusColors.positive else MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // Full 72-frame 360° Interactive Turntable Stage (No angle buttons)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFFF3F4F6))
                    .onSizeChanged { stageWidthPx = it.width.coerceAtLeast(300) }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = { dragRemainderPx = 0f },
                            onDragCancel = { dragRemainderPx = 0f },
                        ) { _, dragAmount ->
                            dragRemainderPx += dragAmount
                            val pxPerStep = (stageWidthPx / 60f).coerceIn(8f, 20f)
                            val steps = (dragRemainderPx / pxPerStep).toInt()
                            if (steps != 0) {
                                dragRemainderPx -= steps * pxPerStep
                                frameIndex = (((frameIndex - steps) % TOTAL_360_FRAMES) + TOTAL_360_FRAMES) % TOTAL_360_FRAMES
                            }
                        }
                    }
                    .semantics {
                        contentDescription = "Interactive 360 degree TVS Raider 125 view. Drag horizontally to rotate."
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = currentBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Subtle 360° drag hint chip
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, statusColors.hairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Drag 360°",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!isReady) {
                Button(
                    onClick = onConnectClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.BluetoothConnected,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Connect to TVS Raider",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
