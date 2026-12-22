package com.pixelbridge.wear.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.pixelbridge.wear.data.BridgeStore

/**
 * Automatically resumes the iPhone connection after watch reboot or app update.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val saved = BridgeStore.getPairedDeviceAddress(context)
            if (!saved.isNullOrBlank()) {
                ContextCompat.startForegroundService(context, BridgeForegroundService.startIntent(context))
            }
            ReconnectWorker.schedule(context)
        }
    }
}
