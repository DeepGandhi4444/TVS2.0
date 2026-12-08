package com.tvs2.nav.features

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.ClusterSwitchAction
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class CallBridgeUiState(
    val callState: Int = TelephonyManager.CALL_STATE_IDLE,
    val callerLabel: String = "",
    val clusterCallerStateByte: Int = 0,
)

/**
 * Mirrors incoming phone calls to the TVS Raider cluster (`0x5B 0x43` + `0x5B 0x4A` byte `18`)
 * and handles cluster switchgear accept/reject events (`5A 10`).
 */
class CallBridgeManager(
    private val context: Context,
    private val bleManager: RaiderBleManager,
    private val settingsRepo: TvsSettingsRepository,
    private val deviceStatusProvider: DeviceStatusProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager

    private val _uiState = MutableStateFlow(CallBridgeUiState())
    val uiState: StateFlow<CallBridgeUiState> = _uiState.asStateFlow()

    private var ringRepeatJob: Job? = null
    private var endResetJob: Job? = null
    private var registered = false
    private var registeredCallback: Any? = null

    init {
        scope.launch {
            bleManager.switchActions.collect { action ->
                if (!settingsRepo.settings.value.callAlertsEnabled) return@collect
                when (action) {
                    ClusterSwitchAction.ACCEPT_CALL -> acceptRingingCall()
                    ClusterSwitchAction.REJECT_CALL -> rejectOrEndCall()
                    ClusterSwitchAction.VOICE_ASSIST -> Unit
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun syncRegistration() {
        val enabled = settingsRepo.settings.value.callAlertsEnabled
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED

        if (!enabled || !hasPhoneState) {
            unregisterListener()
            return
        }
        if (registered) return

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        handleCallStateChange(state, null)
                    }
                }
                registeredCallback = cb
                telephonyManager?.registerTelephonyCallback(context.mainExecutor, cb)
            } else {
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        handleCallStateChange(state, phoneNumber)
                    }
                }
                registeredCallback = listener
                telephonyManager?.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            }
            registered = true
        }
    }

    /**
     * Also invoked by NotificationListener when Telecom hides phone numbers on newer Android versions.
     */
    fun onIncomingCallFromNotification(title: String, text: String) {
        if (!settingsRepo.settings.value.callAlertsEnabled) return
        val candidate = title.ifBlank { text }.trim()
        if (candidate.isBlank()) return
        if (_uiState.value.callState == TelephonyManager.CALL_STATE_RINGING) {
            _uiState.value = _uiState.value.copy(callerLabel = candidate)
            sendCallerFrame(candidate)
        }
    }

    private fun handleCallStateChange(state: Int, rawNumber: String?) {
        val settings = settingsRepo.settings.value
        if (!settings.callAlertsEnabled) return

        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                if (settings.doNotDisturbEnabled) {
                    rejectOrEndCall()
                    return
                }
                endResetJob?.cancel()
                val label = resolveCallerLabel(rawNumber)
                _uiState.value = CallBridgeUiState(
                    callState = state,
                    callerLabel = label,
                    clusterCallerStateByte = 1,
                )
                startRingingBroadcast(label)
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                ringRepeatJob?.cancel()
                endResetJob?.cancel()
                _uiState.value = _uiState.value.copy(
                    callState = state,
                    clusterCallerStateByte = 0,
                )
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                val wasRinging = _uiState.value.callState == TelephonyManager.CALL_STATE_RINGING
                ringRepeatJob?.cancel()
                deviceStatusProvider.refreshNow()
                val endByte = if (wasRinging) 2 else 5
                _uiState.value = CallBridgeUiState(
                    callState = TelephonyManager.CALL_STATE_IDLE,
                    callerLabel = "",
                    clusterCallerStateByte = endByte,
                )
                endResetJob?.cancel()
                endResetJob = scope.launch {
                    delay(2500L)
                    _uiState.value = _uiState.value.copy(clusterCallerStateByte = 0)
                }
            }
        }
    }

    private fun startRingingBroadcast(label: String) {
        ringRepeatJob?.cancel()
        ringRepeatJob = scope.launch {
            while (_uiState.value.callState == TelephonyManager.CALL_STATE_RINGING) {
                if (bleManager.connectionState.value == BleConnectionState.READY) {
                    val currentLabel = _uiState.value.callerLabel.ifBlank { label }
                    sendCallerFrame(currentLabel)
                }
                delay(1800L)
            }
        }
    }

    private fun sendCallerFrame(label: String) {
        scope.launch {
            val pkt = RaiderHandshakeProtocol.buildCallerNamePacket(label)
            bleManager.sendFeaturePacket(pkt, "TX 5B43 Caller($label)")
        }
    }

    private fun resolveCallerLabel(rawNumber: String?): String {
        val number = rawNumber?.trim().orEmpty()
        if (number.isEmpty()) return _uiState.value.callerLabel.ifBlank { "Incoming Call" }

        val hasContacts = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return number

        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number),
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                    val name = if (idx >= 0) cursor.getString(idx) else null
                    name?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            } ?: number
        }.getOrDefault(number)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun acceptRingingCall() {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching { telecomManager?.acceptRingingCall() }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun rejectOrEndCall() {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        runCatching { telecomManager?.endCall() }
    }

    @Suppress("DEPRECATION")
    private fun unregisterListener() {
        if (!registered) return
        registered = false
        val cb = registeredCallback ?: return
        registeredCallback = null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cb is TelephonyCallback) {
                telephonyManager?.unregisterTelephonyCallback(cb)
            } else if (cb is PhoneStateListener) {
                telephonyManager?.listen(cb, PhoneStateListener.LISTEN_NONE)
            }
        }
    }
}
