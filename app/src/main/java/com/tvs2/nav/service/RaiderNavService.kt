package com.tvs2.nav.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tvs2.nav.MainActivity
import com.tvs2.nav.Tvs2Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground Service keeping the BLE GATT connection (`TVS2032415`) and navigation
 * forwarding alive even when the phone screen is off / throttled on ColorOS (`RMX5107`).
 */
class RaiderNavService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        val initial = buildNotification(
            title = "tvs2.0 Bike Bridge Ready",
            text = "Waiting for navigation or bike BLE connection",
        )

        val startedForeground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val fgsType = computeAllowedForegroundType(this)
                if (fgsType == 0) {
                    Log.w(TAG, "Skipping RaiderNavService foreground start: runtime BLE/Location perms missing")
                    stopSelf()
                    return
                }
                startForeground(NOTIFICATION_ID, initial, fgsType)
            } else {
                startForeground(NOTIFICATION_ID, initial)
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Unable to enter foreground (${err.javaClass.simpleName}): ${err.message}")
            stopSelf()
        }.getOrDefault(false)

        if (!startedForeground) return

        val container = (application as Tvs2Application).container
        collectorJob = scope.launch {
            combine(
                container.bleManager.connectionState,
                container.bleManager.connectedDevice,
                container.coordinator.liveState,
            ) { conn, bike, nav ->
                Triple(conn, bike, nav)
            }.collect { (conn, bike, nav) ->
                val bikeTag = bike?.name?.ifBlank { "TVS Raider" } ?: "No bike"
                val title = if (nav.isNavigating) {
                    "${formatMeters(nav.distanceToNextTurnMeters)} · ${nav.instructionText}"
                } else {
                    "tvs2.0 ($bikeTag: ${conn.name})"
                }
                val text = if (nav.isNavigating) {
                    "Bike: ${conn.name} · Total ${formatMeters(nav.totalDistanceMeters)} · ${nav.etaMinutes} min"
                } else {
                    "Ready for WhatsApp / Google Maps shares"
                }
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(NOTIFICATION_ID, buildNotification(title, text))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_NAV) {
            val container = (application as Tvs2Application).container
            container.coordinator.stopNavigation()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, RaiderNavService::class.java).apply {
            action = ACTION_STOP_NAV
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, "Stop Nav", stopPending)
            .build()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "TVS Raider Navigation Bridge",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps BLE turn-by-turn streaming active to TVS Raider cluster"
        }
        manager.createNotificationChannel(channel)
    }

    private fun formatMeters(meters: Int): String =
        if (meters >= 1000) String.format("%.1f km", meters / 1000.0) else "$meters m"

    companion object {
        private const val TAG = "RaiderNavService"
        const val CHANNEL_ID = "tvs2_raider_nav_channel"
        const val NOTIFICATION_ID = 2032
        const val ACTION_STOP_NAV = "com.tvs2.nav.ACTION_STOP_NAV"

        fun computeAllowedForegroundType(context: Context): Int {
            var flags = 0
            val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            if (hasBt && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                flags = flags or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }

            val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (hasLoc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                flags = flags or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            return flags
        }

        fun ensureStarted(context: Context): Boolean {
            val container = (context.applicationContext as? Tvs2Application)?.container
            if (container?.settingsRepo?.settings?.value?.backgroundServicesEnabled == false) {
                return false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && computeAllowedForegroundType(context) == 0) {
                return false
            }
            return runCatching {
                val intent = Intent(context, RaiderNavService::class.java)
                context.startForegroundService(intent)
                true
            }.onFailure { err ->
                Log.w(TAG, "startForegroundService skipped: ${err.message}")
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, RaiderNavService::class.java))
            }
        }
    }
}
