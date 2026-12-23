package com.pixelbridge.wear.ble

import kotlin.math.min

/**
 * Explicit connection lifecycle state for the iPhone ↔ Pixel Watch 2 BLE/ANCS link.
 */
enum class LinkPhase(val label: String) {
    UNPAIRED("Not Paired"),
    SCANNING("Scanning"),
    CONNECTING("Connecting"),
    PAIRING("Pairing"),
    SUBSCRIBING("Subscribing ANCS"),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting"),
    BLUETOOTH_OFF("Bluetooth Off"),
    PERMISSION_NEEDED("Permission Needed")
}

data class LinkHealth(
    val phase: LinkPhase = LinkPhase.UNPAIRED,
    val pairedDeviceName: String? = null,
    val pairedDeviceAddress: String? = null,
    val mediaCommands: Set<Int> = emptySet(),
    val phoneCallsAllowed: Boolean = true,
    val phoneMessagesAllowed: Boolean = true,
    val fitnessAck: Boolean = false,
    val ancsReady: Boolean = false,
    val controlChannelReady: Boolean = false,
    val connectedSinceMs: Long? = null,
    val lastHeartbeatMs: Long? = null,
    val lastRttMs: Long? = null,
    val phoneBatteryPercent: Int? = null,
    val phoneCharging: Boolean = false,
    val reconnectCount: Int = 0,
    val lastError: String? = null,
    val rssi: Int? = null
)

/**
 * Bounded exponential backoff for transient BLE disconnects before re-arming autoConnect.
 */
class ReconnectBackoff(
    private val initialDelayMs: Long = 2_000L,
    private val maxDelayMs: Long = 30_000L
) {
    private var attempts = 0

    fun nextDelayMs(): Long {
        val shifted = if (attempts >= 5) maxDelayMs else initialDelayMs shl attempts
        attempts++
        return min(shifted, maxDelayMs)
    }

    fun currentAttempt(): Int = attempts

    fun reset() {
        attempts = 0
    }
}
