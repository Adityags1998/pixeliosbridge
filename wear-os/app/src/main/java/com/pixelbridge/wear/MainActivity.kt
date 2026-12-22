package com.pixelbridge.wear

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.pixelbridge.wear.ble.LinkPhase
import com.pixelbridge.wear.data.BridgeStore
import com.pixelbridge.wear.service.BridgeForegroundService
import com.pixelbridge.wear.ui.BridgeWearApp

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            startBridgeService(BridgeForegroundService.ACTION_START)
        } else {
            BridgeStore.updateLinkHealth { it.copy(phase = LinkPhase.PERMISSION_NEEDED) }
            BridgeStore.addLog("Grant Nearby Devices & Notification permissions")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BridgeStore.loadFromPrefs(this)
        ensurePermissionsAndStart()

        setContent {
            BridgeWearApp(
                onStartScan = { startBridgeService(BridgeForegroundService.ACTION_START_SCAN) },
                onStopScan = { startBridgeService(BridgeForegroundService.ACTION_STOP_SCAN) },
                onConnectDevice = { phone ->
                    ContextCompat.startForegroundService(
                        this,
                        BridgeForegroundService.connectDeviceIntent(this, phone.address, phone.name)
                    )
                },
                onForceReconnect = { startBridgeService(BridgeForegroundService.ACTION_FORCE_RECONNECT) },
                onUnpair = { startBridgeService(BridgeForegroundService.ACTION_DISCONNECT) },
                onAnswerCall = { uid ->
                    startService(BridgeForegroundService.ancsActionIntent(this, uid, positive = true))
                },
                onDeclineCall = { uid ->
                    startService(BridgeForegroundService.ancsActionIntent(this, uid, positive = false))
                },
                onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
                onUpdatePrefs = { transform ->
                    BridgeStore.updatePreferences(this, transform)
                }
            )
        }
    }

    private fun ensurePermissionsAndStart() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isEmpty()) {
            startBridgeService(BridgeForegroundService.ACTION_START)
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startBridgeService(action: String) {
        try {
            ContextCompat.startForegroundService(
                this,
                BridgeForegroundService.startIntent(this, action)
            )
        } catch (e: Throwable) {
            BridgeStore.addLog("Service start failed: ${e.message}")
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } else {
            BridgeStore.addLog("Battery optimization already disabled")
        }
    }
}
