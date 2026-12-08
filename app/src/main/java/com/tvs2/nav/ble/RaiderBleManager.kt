package com.tvs2.nav.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.tvs2.nav.features.TvsSettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class ScannedBike(
    val name: String,
    val address: String,
    val rssi: Int,
)

enum class BleConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    DISCOVERING,
    READY,
}

data class BleHexLogEntry(
    val timestamp: String,
    val direction: String,
    val hex: String,
    val note: String = "",
    val id: Long = nextId.incrementAndGet(),
) {
    companion object {
        private val nextId = AtomicLong(0L)
    }
}

/**
 * Direct Android BLE GATT client talking to the TVS Raider instrument cluster (`TVS2032415`,
 * service `5456534D-5647-5341-5342-454E544F5251`, write `00005352-...`, notify `00005354-...`).
 *
 * Matches `com.tvsm.connect` (`BleEngine` + `NtorqBleHelper`):
 * 1. Serialized GATT bring-up: `requestMtu(512)` -> `discoverServices()` -> CCCD notification enable -> `READY`
 * 2. Initial Rider Name (`0x5B 0x52`) + 2000 ms cyclic telemetry (`0x5B 0x4A`) keepalive
 * 3. Navigation pair (`0x5B 0x4F`, 400 ms delay, `0x5A 0x4E`)
 * 4. Wire XOR-`0xED` payload encryption via [RaiderHandshakeProtocol.encryptDataRaider] on all 20-byte TX frames
 */
@SuppressLint("MissingPermission")
class RaiderBleManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionState = MutableStateFlow(BleConnectionState.DISCONNECTED)
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _connectedDevice = MutableStateFlow<ScannedBike?>(null)
    val connectedDevice: StateFlow<ScannedBike?> = _connectedDevice.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<ScannedBike>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedBike>> = _scannedDevices.asStateFlow()

    private val _clusterDetection = MutableStateFlow(ClusterDetectionState())
    val clusterDetection: StateFlow<ClusterDetectionState> = _clusterDetection.asStateFlow()

    private val _telemetryState = MutableStateFlow(RaiderTelemetryState())
    val telemetryState: StateFlow<RaiderTelemetryState> = _telemetryState.asStateFlow()

    private val _musicCommands = MutableSharedFlow<ClusterMusicCommand>(extraBufferCapacity = 16)
    val musicCommands: SharedFlow<ClusterMusicCommand> = _musicCommands.asSharedFlow()

    private val _switchActions = MutableSharedFlow<ClusterSwitchAction>(extraBufferCapacity = 16)
    val switchActions: SharedFlow<ClusterSwitchAction> = _switchActions.asSharedFlow()

    private val _hexLogs = MutableStateFlow<List<BleHexLogEntry>>(emptyList())
    val hexLogs: StateFlow<List<BleHexLogEntry>> = _hexLogs.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    data class KeepaliveDynamicFields(
        val riderName: String = RaiderHandshakeProtocol.DEFAULT_RIDER_NAME,
        val batteryPercent: Int = 100,
        val signalBars: Int = 4,
        val networkType: Int = 4,
        val temperatureC: Int = 0,
        val overSpeedLimitKmh: Int = RaiderHandshakeProtocol.DEFAULT_OVERSPEED_KMH,
        val missedCalls: Int = 0,
        val callerState: Int = 0,
    )

    @Volatile
    var keepaliveProvider: (() -> KeepaliveDynamicFields)? = null

    @Volatile
    private var lastNavTxMs: Long = 0L

    private val writeMutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var readChar: BluetoothGattCharacteristic? = null
    private var pendingWriteAck: CompletableDeferred<Int>? = null
    private var pendingCccdAck: CompletableDeferred<Int>? = null
    private var mtuFallbackJob: Job? = null
    private var keepaliveJob: Job? = null
    private var companionProbeJob: Job? = null
    private val discoveryLock = Any()
    @Volatile
    private var servicesDiscoveryStarted = false
    private var scanJob: Job? = null
    private var activeScanCallback: ScanCallback? = null
    private var settingsRepo: TvsSettingsRepository? = null
    @Volatile
    private var manualDisconnectCooldownUntilMs: Long = 0L

    fun bindSettingsRepository(repo: TvsSettingsRepository) {
        settingsRepo = repo
        // Purge any legacy auto-remembered non-default bike so only explicit Default Bike is stored.
        prefs.edit().remove(KEY_LAST_MAC).remove(KEY_LAST_NAME).apply()
        syncBackgroundAutoConnect()
    }

    fun defaultBikeAddress(): String? = settingsRepo?.settings?.value?.defaultBikeMac
    fun defaultBikeName(): String? = settingsRepo?.settings?.value?.defaultBikeName
    fun isAutoConnectEnabled(): Boolean = settingsRepo?.settings?.value?.autoConnectDefaultBike ?: true

    fun savedBikeAddress(): String? = defaultBikeAddress()
    fun savedBikeName(): String? = defaultBikeName()

    fun setDefaultBike(mac: String, name: String) {
        manualDisconnectCooldownUntilMs = 0L
        settingsRepo?.setDefaultBike(mac, name)
        syncBackgroundAutoConnect()
    }

    fun clearDefaultBike() {
        val oldMac = defaultBikeAddress()
        if (!oldMac.isNullOrBlank()) {
            stopCompanionPresence(oldMac)
        }
        settingsRepo?.setDefaultBike(null, null)
        syncBackgroundAutoConnect()
    }

    fun setAutoConnectEnabled(enabled: Boolean) {
        settingsRepo?.setAutoConnectEnabled(enabled)
        if (enabled) {
            manualDisconnectCooldownUntilMs = 0L
        } else {
            companionProbeJob?.cancel()
        }
        syncBackgroundAutoConnect()
    }

    fun stopAllBackgroundBleWork() {
        companionProbeJob?.cancel()
        stopScan()
        val scanner = adapter?.bluetoothLeScanner
        val pendingIntent = buildAutoConnectPendingIntent()
        if (scanner != null && hasBleScanConnectPermissions()) {
            runCatching { scanner.stopScan(pendingIntent) }
        }
        defaultBikeAddress()?.let { stopCompanionPresence(it) }
        appendLog("SYS", "", "All background BLE scans stopped (battery saver)")
    }

    fun hasBleScanConnectPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun isCompanionAssociated(mac: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
            ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(mac, ignoreCase = true) }
            } else {
                @Suppress("DEPRECATION")
                cdm.associations.any { it.equals(mac, ignoreCase = true) }
            }
        }.getOrDefault(false)
    }

    fun requestCompanionAssociation(
        mac: String,
        onChooserIntent: (IntentSender) -> Unit,
        onAlreadyAssociated: () -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
            ?: return
        if (isCompanionAssociated(mac)) {
            syncCompanionPresence(mac, enable = true)
            onAlreadyAssociated()
            return
        }
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setDeviceAddress(mac).build())
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(true)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                onChooserIntent(intentSender)
            }

            @Deprecated("Deprecated in API 33")
            override fun onDeviceFound(chooserLauncher: IntentSender) {
                onChooserIntent(chooserLauncher)
            }

            override fun onFailure(error: CharSequence?) {
                appendLog("ERR", "", "Companion setup failed: $error")
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.associate(request, context.mainExecutor, callback)
            } else {
                cdm.associate(request, callback, Handler(Looper.getMainLooper()))
            }
        }
    }

    private fun syncCompanionPresence(mac: String, enable: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!isCompanionAssociated(mac)) return
        val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager ?: return
        runCatching {
            if (enable) {
                cdm.startObservingDevicePresence(mac)
                appendLog("SYS", "", "OS Companion presence armed for $mac")
            } else {
                cdm.stopObservingDevicePresence(mac)
            }
        }
    }

    private fun stopCompanionPresence(mac: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager ?: return
        runCatching { cdm.stopObservingDevicePresence(mac) }
    }

    /**
     * Registers or stops OS-native background auto-connect (zero polling loops):
     * - API 31+: `CompanionDeviceManager.startObservingDevicePresence` when associated
     * - Hardware-filtered BLE `PendingIntent` scan (`SCAN_MODE_LOW_POWER`) as universal wakeup hook
     */
    fun syncBackgroundAutoConnect() {
        val scanner = adapter?.bluetoothLeScanner
        val pendingIntent = buildAutoConnectPendingIntent()
        if (scanner != null && hasBleScanConnectPermissions()) {
            runCatching { scanner.stopScan(pendingIntent) }
        }

        val s = settingsRepo?.settings?.value ?: return
        val defaultMac = s.defaultBikeMac?.takeIf { it.isNotBlank() }
        if (!s.backgroundServicesEnabled || !s.autoConnectDefaultBike || defaultMac == null) {
            defaultMac?.let { stopCompanionPresence(it) }
            appendLog("SYS", "", "Default bike auto-connect OFF")
            return
        }
        if (adapter?.isEnabled != true || !hasBleScanConnectPermissions()) {
            return
        }

        syncCompanionPresence(defaultMac, enable = true)

        if (scanner != null) {
            val filters = listOf(
                ScanFilter.Builder().setDeviceAddress(defaultMac).build(),
            )
            val scanSettings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .build()

            runCatching {
                scanner.startScan(filters, scanSettings, pendingIntent)
                appendLog("SYS", "", "Hardware auto-connect armed for ${s.defaultBikeName ?: defaultMac}")
            }.onFailure { err ->
                appendLog("ERR", "", "Auto-connect scan arm failed: ${err.message}")
            }
        }
    }

    fun connectDefaultBikeIfReady(reason: String, observedMac: String? = null): Boolean {
        val s = settingsRepo?.settings?.value ?: return false
        val targetMac = s.defaultBikeMac?.takeIf { it.isNotBlank() } ?: return false
        if (!s.backgroundServicesEnabled || !s.autoConnectDefaultBike) return false
        if (observedMac != null && !observedMac.equals(targetMac, ignoreCase = true)) return false
        if (System.currentTimeMillis() < manualDisconnectCooldownUntilMs) return false
        if (!isBluetoothEnabled() || !hasBleScanConnectPermissions()) return false
        if (_connectionState.value != BleConnectionState.DISCONNECTED &&
            _connectionState.value != BleConnectionState.SCANNING
        ) {
            return false
        }

        // If triggered without an advertisement hit (e.g., app launch or BT turned ON), perform a single
        // short 3s hardware-filtered probe rather than running a continuous background polling loop.
        if (observedMac == null) {
            companionProbeJob?.cancel()
            companionProbeJob = scope.launch {
                probeDefaultBikeOnce(targetMac, reason)
            }
            return true
        }

        appendLog("SYS", "", "Auto-connecting default bike ($reason)")
        connect(targetMac, s.defaultBikeName, isUserInitiated = false)
        return true
    }

    private suspend fun probeDefaultBikeOnce(targetMac: String, reason: String) {
        val scanner = adapter?.bluetoothLeScanner ?: return
        var found = false
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (found) return
                if (result.device?.address.equals(targetMac, ignoreCase = true)) {
                    found = true
                    runCatching { scanner.stopScan(this) }
                    connectDefaultBikeIfReady(reason, targetMac)
                }
            }
        }
        val filter = ScanFilter.Builder().setDeviceAddress(targetMac).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val started = runCatching {
            scanner.startScan(listOf(filter), settings, cb)
            true
        }.getOrDefault(false)
        if (!started) return
        delay(3_000L)
        if (!found) {
            runCatching { scanner.stopScan(cb) }
        }
    }

    private fun buildAutoConnectPendingIntent(): PendingIntent {
        val intent = Intent(context, BleAutoConnectReceiver::class.java).apply {
            action = BleAutoConnectReceiver.ACTION_BLE_SCAN_FOUND
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, REQ_BLE_AUTOCONNECT, intent, flags)
    }

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun startScan(timeoutMs: Long = 10_000L) {
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _lastError.value = "Bluetooth is turned off"
            return
        }
        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            _lastError.value = "BLE scanner unavailable"
            return
        }

        stopScan()
        _lastError.value = null
        _scannedDevices.value = emptyList()
        if (_connectionState.value == BleConnectionState.DISCONNECTED) {
            _connectionState.value = BleConnectionState.SCANNING
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = (result.scanRecord?.deviceName ?: device.name ?: "").trim()
                val hasTvsService = result.scanRecord?.serviceUuids?.any {
                    it.uuid == RaiderBleProtocol.SERVICE_UUID
                } == true
                if (!hasTvsService && !name.startsWith("TVS", ignoreCase = true)) {
                    return
                }
                val entry = ScannedBike(
                    name = name.ifEmpty { "TVS Cluster" },
                    address = device.address,
                    rssi = result.rssi,
                )
                val updated = _scannedDevices.value
                    .filterNot { it.address == entry.address }
                    .plus(entry)
                    .sortedByDescending { it.rssi }
                _scannedDevices.value = updated
            }

            override fun onScanFailed(errorCode: Int) {
                _lastError.value = "BLE scan failed (code $errorCode)"
                if (_connectionState.value == BleConnectionState.SCANNING) {
                    _connectionState.value = BleConnectionState.DISCONNECTED
                }
            }
        }
        activeScanCallback = callback

        val serviceFilter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(RaiderBleProtocol.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        runCatching {
            // Try filtered + unfiltered fallback (some TVS clusters advertise name without 128-bit UUID in ADV_IND)
            scanner.startScan(emptyList(), settings, callback)
        }.onFailure {
            _lastError.value = "Scan error: ${it.message}"
        }

        scanJob = scope.launch {
            delay(timeoutMs)
            stopScan()
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        val cb = activeScanCallback ?: return
        activeScanCallback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
        if (_connectionState.value == BleConnectionState.SCANNING) {
            _connectionState.value = BleConnectionState.DISCONNECTED
        }
    }

    fun connect(address: String, displayName: String? = null, isUserInitiated: Boolean = true) {
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _lastError.value = "Bluetooth is turned off"
            return
        }
        if (isUserInitiated) {
            manualDisconnectCooldownUntilMs = 0L
        }
        stopScan()
        disconnectInternal(keepError = false)

        val device = runCatching { btAdapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            _lastError.value = "Invalid bike MAC address: $address"
            return
        }

        val resolvedName = (displayName ?: device.name ?: defaultBikeName() ?: "TVS Raider").trim()

        _connectedDevice.value = ScannedBike(resolvedName, address, 0)
        _connectionState.value = BleConnectionState.CONNECTING
        appendLog("SYS", "", "Connecting to $resolvedName ($address)")

        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun connectSavedBike(): Boolean {
        val mac = defaultBikeAddress() ?: return false
        connect(mac, defaultBikeName(), isUserInitiated = true)
        return true
    }

    fun disconnect() {
        manualDisconnectCooldownUntilMs = System.currentTimeMillis() + MANUAL_DISCONNECT_HOLD_MS
        disconnectInternal(keepError = false)
    }

    private fun disconnectInternal(keepError: Boolean) {
        stopScan()
        keepaliveJob?.cancel()
        keepaliveJob = null
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        synchronized(discoveryLock) { servicesDiscoveryStarted = false }
        writeChar = null
        readChar = null
        pendingWriteAck?.cancel()
        pendingWriteAck = null
        pendingCccdAck?.cancel()
        pendingCccdAck = null
        runCatching {
            gatt?.disconnect()
            gatt?.close()
        }
        gatt = null
        _connectionState.value = BleConnectionState.DISCONNECTED
        if (!keepError) _lastError.value = null
    }

    /**
     * Sends a navigation update pair (`0x5B 0x4F` instruction packet, 400 ms delay,
     * `0x5A 0x4E` control packet) serialized behind [writeMutex].
     */
    suspend fun sendNavigationPair(
        instructionPacket: ByteArray,
        controlPacket: ByteArray,
        note: String = "",
    ): Boolean = writeMutex.withLock {
        val currentGatt = gatt
        val targetChar = writeChar
        if (currentGatt == null || targetChar == null || _connectionState.value != BleConnectionState.READY) {
            return@withLock false
        }

        val ok1 = writeCharacteristicBlocking(currentGatt, targetChar, instructionPacket, "TX 5B4F $note")
        if (!ok1) return@withLock false

        delay(RaiderBleProtocol.PACKET_PAIR_DELAY_MS)

        if (_connectionState.value != BleConnectionState.READY) return@withLock false
        val ok2 = writeCharacteristicBlocking(currentGatt, targetChar, controlPacket, "TX 5A4E $note")
        if (ok2) {
            lastNavTxMs = System.currentTimeMillis()
        }
        ok2
    }

    /**
     * Sends a single 20-byte feature frame (`0x5B 0x43`, `0x5B 0x9C`, `0x5B 0x53`,
     * `0x5B 0x60/62/65`, `0x5B 0x4C`, `0x5B 0x5D`, `0x5B 0x52`) serialized behind [writeMutex].
     */
    suspend fun sendFeaturePacket(
        payload: ByteArray,
        note: String,
    ): Boolean = writeMutex.withLock {
        val currentGatt = gatt
        val targetChar = writeChar
        if (currentGatt == null || targetChar == null || _connectionState.value != BleConnectionState.READY) {
            return@withLock false
        }
        writeCharacteristicBlocking(currentGatt, targetChar, payload, note)
    }

    private suspend fun writeCharacteristicBlocking(
        currentGatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray,
        label: String,
    ): Boolean {
        val supportsWithResponse =
            (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        val writeType = if (supportsWithResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }

        val wirePayload = RaiderHandshakeProtocol.prepareWirePayload(payload)
        val deferred = CompletableDeferred<Int>()
        pendingWriteAck = deferred

        val initiated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            currentGatt.writeCharacteristic(characteristic, wirePayload, writeType) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = writeType
            @Suppress("DEPRECATION")
            characteristic.value = wirePayload
            @Suppress("DEPRECATION")
            currentGatt.writeCharacteristic(characteristic)
        }

        appendLog("TX", wirePayload.toHexSpaced(), label)
        if (!initiated) {
            pendingWriteAck = null
            _lastError.value = "Failed to initiate GATT write"
            return false
        }

        val status = withTimeoutOrNull(2500L) { deferred.await() }
        if (pendingWriteAck === deferred) pendingWriteAck = null
        return status == BluetoothGatt.GATT_SUCCESS
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                appendLog("ERR", "", "GATT state error status=$status newState=$newState")
                _lastError.value = "BLE disconnected (status $status)"
                disconnectInternal(keepError = true)
                return
            }
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _connectionState.value = BleConnectionState.DISCOVERING
                    synchronized(discoveryLock) { servicesDiscoveryStarted = false }
                    mtuFallbackJob?.cancel()
                    appendLog("SYS", "", "Connected, requesting MTU 512 before service discovery")
                    val mtuRequested = runCatching { gatt.requestMtu(512) }.getOrDefault(false)
                    if (!mtuRequested) {
                        startServiceDiscoveryOnce(gatt)
                    } else {
                        mtuFallbackJob = scope.launch {
                            delay(600L)
                            if (gatt === this@RaiderBleManager.gatt) {
                                startServiceDiscoveryOnce(gatt)
                            }
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    appendLog("SYS", "", "Disconnected cleanly")
                    disconnectInternal(keepError = true)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuFallbackJob?.cancel()
            mtuFallbackJob = null
            appendLog("SYS", "", "MTU negotiated=$mtu status=$status")
            if (gatt === this@RaiderBleManager.gatt) {
                startServiceDiscoveryOnce(gatt)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _lastError.value = "Service discovery failed ($status)"
                disconnectInternal(keepError = true)
                return
            }
            val service = gatt.getService(RaiderBleProtocol.SERVICE_UUID)
            if (service == null) {
                _lastError.value = "TVS Ntorq/Raider BLE service not found on device"
                appendLog("ERR", "", "Missing service ${RaiderBleProtocol.SERVICE_UUID}")
                disconnectInternal(keepError = true)
                return
            }

            val writer = service.getCharacteristic(RaiderBleProtocol.WRITE_CHAR_UUID)
            val reader = service.getCharacteristic(RaiderBleProtocol.READ_CHAR_UUID)
            if (writer == null) {
                _lastError.value = "Write characteristic 0x5352 not found"
                disconnectInternal(keepError = true)
                return
            }

            writeChar = writer
            readChar = reader
            val cccdDeferred = if (reader != null) enableNotifications(gatt, reader) else null

            scope.launch {
                if (cccdDeferred != null) {
                    val cccdStatus = withTimeoutOrNull(1200L) { cccdDeferred.await() }
                    if (pendingCccdAck === cccdDeferred) pendingCccdAck = null
                    appendLog("SYS", "", "CCCD notify enabled (status=$cccdStatus)")
                }
                if (gatt !== this@RaiderBleManager.gatt || writeChar !== writer) return@launch
                _connectionState.value = BleConnectionState.READY
                appendLog("SYS", "", "TVS Raider BLE link READY — starting cluster handshake")
                startHandshakeAndKeepalive()
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (descriptor.uuid == RaiderBleProtocol.CCCD_UUID) {
                pendingCccdAck?.complete(status)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            pendingWriteAck?.complete(status)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleClusterNotification(value)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleClusterNotification(value)
        }
    }

    private fun handleClusterNotification(value: ByteArray) {
        val hex = value.toHexSpaced()
        val parsed = RaiderBleProtocol.parseClusterFrame(value, _clusterDetection.value)
        if (parsed.changed) {
            _clusterDetection.value = parsed.state
        }
        val telemResult = RaiderTelemetryParser.parseFrame(value, _telemetryState.value)
        _telemetryState.value = telemResult.telemetry
        telemResult.musicCommand?.let { _musicCommands.tryEmit(it) }
        telemResult.switchAction?.let { _switchActions.tryEmit(it) }
        val tag = telemResult.note ?: parsed.note ?: "Notify"
        appendLog("RX", hex, tag)
    }

    private fun startServiceDiscoveryOnce(targetGatt: BluetoothGatt) {
        val shouldStart = synchronized(discoveryLock) {
            if (servicesDiscoveryStarted) {
                false
            } else {
                servicesDiscoveryStarted = true
                true
            }
        }
        if (shouldStart) {
            val started = runCatching { targetGatt.discoverServices() }.getOrDefault(false)
            appendLog("SYS", "", "Service discovery started=$started")
            if (!started) {
                _lastError.value = "Failed to start GATT service discovery"
                disconnectInternal(keepError = true)
            }
        }
    }

    private fun startHandshakeAndKeepalive() {
        keepaliveJob?.cancel()
        keepaliveJob = scope.launch {
            val initialFields = keepaliveProvider?.invoke()
            val riderName = initialFields?.riderName ?: RaiderHandshakeProtocol.DEFAULT_RIDER_NAME
            val riderOk = writeMutex.withLock {
                val currentGatt = gatt
                val targetChar = writeChar
                if (currentGatt != null && targetChar != null && _connectionState.value == BleConnectionState.READY) {
                    val riderPkt = RaiderHandshakeProtocol.buildRiderNamePacket(riderName)
                    writeCharacteristicBlocking(currentGatt, targetChar, riderPkt, "TX 5B52 RiderName")
                } else {
                    false
                }
            }
            appendLog("SYS", "", "Handshake RiderName sent=$riderOk")
            delay(100L)

            while (_connectionState.value == BleConnectionState.READY && gatt != null) {
                val sinceNav = System.currentTimeMillis() - lastNavTxMs
                if (sinceNav in 0L until 350L) {
                    delay(350L - sinceNav)
                }
                writeMutex.withLock {
                    val currentGatt = gatt
                    val targetChar = writeChar
                    if (currentGatt != null && targetChar != null && _connectionState.value == BleConnectionState.READY) {
                        val fields = keepaliveProvider?.invoke()
                        val batt = fields?.batteryPercent ?: readBatteryPercent()
                        val sig = fields?.signalBars ?: readSignalBars()
                        val keepalivePkt = RaiderHandshakeProtocol.buildMobileDataPacket(
                            batteryPercent = batt,
                            signalBars = sig,
                            networkType = fields?.networkType ?: 4,
                            temperatureC = fields?.temperatureC ?: 0,
                            overSpeedLimitKmh = fields?.overSpeedLimitKmh
                                ?: RaiderHandshakeProtocol.DEFAULT_OVERSPEED_KMH,
                            missedCalls = fields?.missedCalls ?: 0,
                            callerState = fields?.callerState ?: 0,
                        )
                        writeCharacteristicBlocking(currentGatt, targetChar, keepalivePkt, "TX 5B4A Status")
                    }
                }
                delay(RaiderHandshakeProtocol.KEEPALIVE_INTERVAL_MS)
            }
        }
    }

    private fun readBatteryPercent(): Int = runCatching {
        batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
            ?: 100
    }.getOrDefault(100)

    private fun readSignalBars(): Int = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            telephonyManager?.signalStrength?.level?.coerceIn(0, 4) ?: 0
        } else {
            0
        }
    }.getOrDefault(0)

    private fun enableNotifications(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ): CompletableDeferred<Int>? {
        gatt.setCharacteristicNotification(characteristic, true)
        val cccd = characteristic.getDescriptor(RaiderBleProtocol.CCCD_UUID) ?: return null
        val deferred = CompletableDeferred<Int>()
        pendingCccdAck = deferred
        val initiated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(cccd)
        }
        if (!initiated) {
            pendingCccdAck = null
            return null
        }
        return deferred
    }

    private fun appendLog(direction: String, hex: String, note: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val entry = BleHexLogEntry(ts, direction, hex, note)
        _hexLogs.value = (listOf(entry) + _hexLogs.value).take(MAX_LOG_ENTRIES)
    }

    companion object {
        private const val PREFS_NAME = "tvs2_ble_prefs"
        private const val KEY_LAST_MAC = "last_bike_mac"
        private const val KEY_LAST_NAME = "last_bike_name"
        private const val MAX_LOG_ENTRIES = 80
        private const val REQ_BLE_AUTOCONNECT = 4401
        private const val MANUAL_DISCONNECT_HOLD_MS = 30_000L
    }
}

fun ByteArray.toHexSpaced(): String = joinToString(" ") { "%02X".format(it) }
