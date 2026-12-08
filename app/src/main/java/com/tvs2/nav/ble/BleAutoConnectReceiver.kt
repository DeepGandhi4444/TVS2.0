package com.tvs2.nav.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.tvs2.nav.Tvs2Application
import com.tvs2.nav.service.RaiderNavService

/**
 * Handles seamless Default Bike auto-connection events:
 * 1. OS-level `BluetoothLeScanner` PendingIntent callback when the marked Default Bike advertises.
 * 2. System Bluetooth adapter `STATE_ON` transitions.
 * 3. Device boot / app upgrade to re-arm background BLE scanning & location geofences.
 */
class BleAutoConnectReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? Tvs2Application ?: return
        val container = app.container
        val settings = container.settingsRepo.settings.value
        val action = intent?.action ?: return

        if (!settings.backgroundServicesEnabled) {
            return
        }

        when (action) {
            ACTION_BLE_SCAN_FOUND -> {
                val results = IntentCompat.getParcelableArrayListExtra(
                    intent,
                    BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT,
                    ScanResult::class.java,
                )
                val targetMac = container.settingsRepo.settings.value.defaultBikeMac ?: return
                val matched = results?.any {
                    it.device?.address.equals(targetMac, ignoreCase = true)
                } == true
                if (!matched) return

                RaiderNavService.ensureStarted(context)
                container.bleManager.connectDefaultBikeIfReady("bg_ble_scan", targetMac)
            }

            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (state == BluetoothAdapter.STATE_ON) {
                    container.bleManager.syncBackgroundAutoConnect()
                    container.bleManager.connectDefaultBikeIfReady("bt_turned_on")
                }
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                container.bleManager.syncBackgroundAutoConnect()
                container.reminderEngine.reregisterAllGeofences()
            }
        }
    }

    companion object {
        const val ACTION_BLE_SCAN_FOUND = "com.tvs2.nav.ACTION_BLE_SCAN_FOUND"
    }
}
