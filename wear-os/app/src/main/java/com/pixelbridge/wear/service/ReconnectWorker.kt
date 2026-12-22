package com.pixelbridge.wear.service

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pixelbridge.wear.ble.LinkPhase
import com.pixelbridge.wear.data.BridgeStore
import java.util.concurrent.TimeUnit

/**
 * 15-minute WorkManager watchdog ensuring the bridge service restarts after aggressive Doze kills.
 */
class ReconnectWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val saved = BridgeStore.getPairedDeviceAddress(applicationContext)
        if (!saved.isNullOrBlank()) {
            val phase = BridgeStore.linkHealth.value.phase
            if (phase != LinkPhase.CONNECTED && phase != LinkPhase.CONNECTING && phase != LinkPhase.SUBSCRIBING) {
                try {
                    ContextCompat.startForegroundService(
                        applicationContext,
                        BridgeForegroundService.startIntent(applicationContext)
                    )
                } catch (_: Throwable) {
                    // Android 12+ background FGS restrictions may occasionally block launch until next wake.
                }
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "pixelbridge_watchdog"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReconnectWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
