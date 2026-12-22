package com.pixelbridge.wear.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.os.Build
import androidx.core.content.ContextCompat
import com.pixelbridge.wear.data.BridgeStore

/**
 * Lets Wear OS wake [BridgeForegroundService] automatically when the bonded iPhone returns
 * into Bluetooth range — even if the app process was stopped by Doze.
 */
class BridgeCompanionService : CompanionDeviceService() {

    override fun onDeviceAppeared(address: String) {
        super.onDeviceAppeared(address)
        handleAppeared(address)
    }

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        super.onDeviceAppeared(associationInfo)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            handleAppeared(associationInfo.deviceMacAddress?.toString() ?: return)
        }
    }

    override fun onDeviceDisappeared(address: String) {
        super.onDeviceDisappeared(address)
        BridgeStore.addLog("Companion iPhone out of range ($address)")
    }

    private fun handleAppeared(address: String) {
        val saved = BridgeStore.getPairedDeviceAddress(this)
        if (saved == null || saved.equals(address, ignoreCase = true)) {
            BridgeStore.addLog("Companion iPhone appeared ($address) — waking bridge")
            ContextCompat.startForegroundService(this, BridgeForegroundService.startIntent(this))
        }
    }
}
