package com.tvs2.nav.features

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.CallLog
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class PhoneStatusSnapshot(
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val signalBars: Int = 4,
    val networkTypeCode: Int = 4,
    val networkLabel: String = "4G",
    val missedCallsCount: Int = 0,
)

/**
 * Observes reactive phone battery, cellular/WiFi network quality, and unread missed call count
 * for cyclic `0x5B 0x4A` keepalive synchronization with the TVS Raider cluster.
 */
class DeviceStatusProvider(private val context: Context) {

    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _status = MutableStateFlow(readImmediateSnapshot())
    val status: StateFlow<PhoneStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var started = false
    @Volatile
    private var latestDisplayInfo: TelephonyDisplayInfo? = null
    private var signalCallback: Any? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val statusExtra = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = statusExtra == BatteryManager.BATTERY_STATUS_CHARGING ||
                statusExtra == BatteryManager.BATTERY_STATUS_FULL
            val pct = if (level >= 0) ((level * 100) / scale).coerceIn(0, 100) else _status.value.batteryPercent
            _status.value = _status.value.copy(batteryPercent = pct, isCharging = charging)
        }
    }

    fun start() {
        if (started) return
        started = true
        runCatching {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(batteryReceiver, filter)
            }
            sticky?.let { batteryReceiver.onReceive(context, it) }
        }

        val netCb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                refreshNetwork()
            }

            override fun onLost(network: Network) {
                refreshNetwork()
            }
        }
        networkCallback = netCb
        runCatching { connectivityManager?.registerDefaultNetworkCallback(netCb) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val cb = object : TelephonyCallback(),
                    TelephonyCallback.SignalStrengthsListener,
                    TelephonyCallback.DisplayInfoListener {
                    override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                        refreshNetwork()
                    }

                    override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                        latestDisplayInfo = telephonyDisplayInfo
                        refreshNetwork()
                    }
                }
                signalCallback = cb
                telephonyManager?.registerTelephonyCallback(context.mainExecutor, cb)
            }
        }
        refreshNow()
    }

    fun refreshNow(): PhoneStatusSnapshot {
        val snap = readImmediateSnapshot()
        _status.value = snap
        return snap
    }

    private fun refreshNetwork() {
        val (bars, code, label) = readNetworkMetrics()
        _status.value = _status.value.copy(
            signalBars = bars,
            networkTypeCode = code,
            networkLabel = label,
        )
    }

    private fun readImmediateSnapshot(): PhoneStatusSnapshot {
        val battPct = runCatching {
            batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?.takeIf { it in 0..100 }
        }.getOrNull() ?: 100
        val (bars, netCode, netLabel) = readNetworkMetrics()
        val missed = readUnreadMissedCalls()
        return PhoneStatusSnapshot(
            batteryPercent = battPct,
            signalBars = bars,
            networkTypeCode = netCode,
            networkLabel = netLabel,
            missedCallsCount = missed,
        )
    }

    private fun readNetworkMetrics(): Triple<Int, Int, String> {
        val simAbsent = runCatching {
            val state = telephonyManager?.simState
            state == TelephonyManager.SIM_STATE_ABSENT || state == TelephonyManager.SIM_STATE_NOT_READY
        }.getOrDefault(false)
        if (simAbsent) {
            return Triple(0, 0, "No SIM")
        }

        val cellBars = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { telephonyManager?.signalStrength?.level?.coerceIn(0, 4) }.getOrNull() ?: 0
        } else {
            0
        }

        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED

        if (hasPhoneState) {
            val display = latestDisplayInfo
            val overrideType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && display != null) {
                display.overrideNetworkType
            } else {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                (overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
                    overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED)
            ) {
                return Triple(cellBars, 5, "5G")
            }

            val dataType = runCatching {
                telephonyManager?.dataNetworkType?.takeIf { it != TelephonyManager.NETWORK_TYPE_UNKNOWN }
                    ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        telephonyManager?.voiceNetworkType
                    } else {
                        null
                    }
            }.getOrNull()

            val (code, label) = mapCellularNetworkType(dataType)
            return Triple(cellBars, code, label)
        }

        return Triple(cellBars, 0, "No Perm")
    }

    /**
     * Exact equivalent of `BluetoothUtil.getNetworkType(telephonyManager)`:
     * returns `5` (5G NR), `4` (4G LTE), `3` (3G/EDGE/HSPA), or `0` (None).
     */
    private fun mapCellularNetworkType(networkType: Int?): Pair<Int, String> = when (networkType) {
        TelephonyManager.NETWORK_TYPE_NR -> 5 to "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> 4 to "4G"
        TelephonyManager.NETWORK_TYPE_EDGE,
        TelephonyManager.NETWORK_TYPE_UMTS,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSPAP,
        TelephonyManager.NETWORK_TYPE_GSM,
        -> 3 to "3G"
        else -> 0 to "Offline"
    }

    private fun readUnreadMissedCalls(): Int {
        val hasCallLog = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCallLog) return 0

        return runCatching {
            val cursor = context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls._ID),
                "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.IS_READ} = ?",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString(), "0"),
                null,
            )
            (cursor?.use { it.count } ?: 0).coerceIn(0, 99)
        }.getOrDefault(0)
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { context.unregisterReceiver(batteryReceiver) }
        networkCallback?.let { runCatching { connectivityManager?.unregisterNetworkCallback(it) } }
        networkCallback = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (signalCallback as? TelephonyCallback)?.let { cb ->
                runCatching { telephonyManager?.unregisterTelephonyCallback(cb) }
            }
        }
        signalCallback = null
    }
}
