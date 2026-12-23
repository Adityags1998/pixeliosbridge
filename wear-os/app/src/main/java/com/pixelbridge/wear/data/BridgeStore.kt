package com.pixelbridge.wear.data

import android.content.Context
import com.pixelbridge.wear.ble.LinkHealth
import com.pixelbridge.wear.ble.LinkPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared singleton reactive store connecting [com.pixelbridge.wear.service.BridgeForegroundService]
 * with the Wear OS Compose UI. Persists the bonded iPhone address and user filters.
 */
object BridgeStore {
    private const val PREFS_NAME = "pixelbridge_prefs"
    private const val KEY_DEVICE_ADDRESS = "paired_address"
    private const val KEY_DEVICE_NAME = "paired_name"
    private const val KEY_CALLS_ENABLED = "calls_enabled"
    private const val KEY_MESSAGES_ENABLED = "messages_enabled"
    private const val KEY_ALLOW_ALL_SOCIAL = "allow_all_social"
    private const val KEY_HEARTBEAT_SEC = "heartbeat_sec"

    private const val MAX_MESSAGES = 40
    private const val MAX_LOGS = 60

    private val _linkHealth = MutableStateFlow(LinkHealth())
    val linkHealth: StateFlow<LinkHealth> = _linkHealth.asStateFlow()

    private val _activeCall = MutableStateFlow<ActiveCall?>(null)
    val activeCall: StateFlow<ActiveCall?> = _activeCall.asStateFlow()

    private val _messages = MutableStateFlow<List<BridgeMessage>>(emptyList())
    val messages: StateFlow<List<BridgeMessage>> = _messages.asStateFlow()

    private val _discoveredPhones = MutableStateFlow<List<DiscoveredPhone>>(emptyList())
    val discoveredPhones: StateFlow<List<DiscoveredPhone>> = _discoveredPhones.asStateFlow()

    private val _logs = MutableStateFlow<List<BridgeLogEntry>>(emptyList())
    val logs: StateFlow<List<BridgeLogEntry>> = _logs.asStateFlow()

    private val _preferences = MutableStateFlow(BridgePreferences())
    val preferences: StateFlow<BridgePreferences> = _preferences.asStateFlow()

    fun loadFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val address = prefs.getString(KEY_DEVICE_ADDRESS, null)
        val name = prefs.getString(KEY_DEVICE_NAME, null)
        _preferences.value = BridgePreferences(
            autoCallLink = prefs.getBoolean("autoCallLink", true),
            fitnessEnabled = prefs.getBoolean("fitness", false),
            callsEnabled = prefs.getBoolean(KEY_CALLS_ENABLED, true),
            messagesEnabled = prefs.getBoolean(KEY_MESSAGES_ENABLED, true),
            allowAllSocialApps = prefs.getBoolean(KEY_ALLOW_ALL_SOCIAL, true),
            heartbeatIntervalSeconds = prefs.getInt(KEY_HEARTBEAT_SEC, 20).coerceIn(10, 60)
        )
        if (!address.isNullOrBlank()) {
            _linkHealth.update {
                it.copy(
                    pairedDeviceAddress = address,
                    pairedDeviceName = name ?: "iPhone",
                    phase = if (it.phase == LinkPhase.UNPAIRED) LinkPhase.RECONNECTING else it.phase
                )
            }
        }
    }

    fun savePairedDevice(context: Context, address: String, name: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_DEVICE_ADDRESS, address)
            .putString(KEY_DEVICE_NAME, name)
            .apply()
        _linkHealth.update {
            it.copy(pairedDeviceAddress = address, pairedDeviceName = name)
        }
        addLog("Saved paired device: $name ($address)")
    }

    fun clearPairedDevice(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_DEVICE_ADDRESS)
            .remove(KEY_DEVICE_NAME)
            .apply()
        _activeCall.value = null
        _linkHealth.value = LinkHealth(phase = LinkPhase.UNPAIRED)
        addLog("Cleared paired device")
    }

    fun getPairedDeviceAddress(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DEVICE_ADDRESS, null)

    fun updatePreferences(context: Context, transform: (BridgePreferences) -> BridgePreferences) {
        val next = transform(_preferences.value)
        _preferences.value = next
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("autoCallLink", next.autoCallLink)
            .putBoolean("fitness", next.fitnessEnabled)
            .putBoolean(KEY_CALLS_ENABLED, next.callsEnabled)
            .putBoolean(KEY_MESSAGES_ENABLED, next.messagesEnabled)
            .putBoolean(KEY_ALLOW_ALL_SOCIAL, next.allowAllSocialApps)
            .putInt(KEY_HEARTBEAT_SEC, next.heartbeatIntervalSeconds)
            .apply()
    }

    fun updateLinkHealth(transform: (LinkHealth) -> LinkHealth) {
        _linkHealth.update(transform)
    }

    fun setActiveCall(call: ActiveCall?) {
        _activeCall.value = call
    }

    fun upsertMessage(message: BridgeMessage) {
        _messages.update { current ->
            val filtered = current.filterNot { it.notificationUid == message.notificationUid }
            (listOf(message) + filtered).take(MAX_MESSAGES)
        }
    }

    fun removeByUid(uid: Long) {
        _messages.update { list -> list.filterNot { it.notificationUid == uid } }
        if (_activeCall.value?.notificationUid == uid) {
            _activeCall.value = null
        }
    }

    fun clearMessages() {
        _messages.value = emptyList()
    }

    fun setDiscoveredPhones(devices: List<DiscoveredPhone>) {
        _discoveredPhones.value = devices.sortedWith(
            compareByDescending<DiscoveredPhone> { it.advertisesBridgeService }
                .thenByDescending { it.rssi }
        )
    }

    fun clearDiscoveredPhones() {
        _discoveredPhones.value = emptyList()
    }

    fun addLog(message: String) {
        val entry = BridgeLogEntry(System.currentTimeMillis(), message)
        _logs.update { (listOf(entry) + it).take(MAX_LOGS) }
    }
}
