package com.tvs2.nav.ble

import android.annotation.SuppressLint
import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.tvs2.nav.Tvs2Application
import com.tvs2.nav.service.RaiderNavService

/**
 * OS-managed Companion Device listener allowing Android's Bluetooth subsystem to wake tvs2.0
 * immediately when the associated Default Bike powers on — zero app polling required.
 */
@RequiresApi(Build.VERSION_CODES.S)
class RaiderCompanionService : CompanionDeviceService() {

    @SuppressLint("MissingPermission")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        val mac = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            associationInfo.deviceMacAddress?.toString()
        } else {
            @Suppress("DEPRECATION")
            associationInfo.deviceMacAddress?.toString()
        }
        handleDeviceAppeared(mac)
    }

    @Deprecated("Deprecated in API 33")
    override fun onDeviceAppeared(address: String) {
        handleDeviceAppeared(address)
    }

    private fun handleDeviceAppeared(mac: String?) {
        val app = applicationContext as? Tvs2Application ?: return
        val container = app.container
        val s = container.settingsRepo.settings.value
        if (!s.backgroundServicesEnabled || !s.autoConnectDefaultBike) return

        Log.i(TAG, "Companion bike appeared: $mac")
        RaiderNavService.ensureStarted(this)
        container.bleManager.connectDefaultBikeIfReady("companion_appeared", mac)
    }

    companion object {
        private const val TAG = "RaiderCompanionSvc"
    }
}
