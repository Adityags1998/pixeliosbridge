package com.pixelbridge.wear.service

import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import com.pixelbridge.wear.ble.AncsDataSourceAssembler
import com.pixelbridge.wear.ble.AncsProtocol
import com.pixelbridge.wear.ble.BridgeFrameCodec
import com.pixelbridge.wear.ble.BridgeUuids
import com.pixelbridge.wear.ble.GattCommandQueue
import com.pixelbridge.wear.ble.LinkPhase
import com.pixelbridge.wear.ble.ReconnectBackoff
import com.pixelbridge.wear.data.ActiveCall
import com.pixelbridge.wear.data.AppLabelMapper
import com.pixelbridge.wear.data.BridgeMessage
import com.pixelbridge.wear.data.BridgeStore
import com.pixelbridge.wear.data.DiscoveredPhone
import com.pixelbridge.wear.notifications.WatchNotifier
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent Wear OS foreground service maintaining an encrypted BLE + ANCS link with an iPhone.
 *
 * Anti-drop mechanisms:
 * 1. Serialized [GattCommandQueue] prevents Android GATT Error 133 races.
 * 2. Persistent bonding resolves Apple's rotating BLE Resolvable Private Addresses (RPAs).
 * 3. `autoConnect = true` offloads reconnection to the Bluetooth controller for bonded devices.
 * 4. Periodic 20s heartbeat PING keeps Wear OS from tearing down idle GATT connections (~30s).
 * 5. Service Changed (0x2A05) monitoring re-discovers ANCS whenever iOS republishes it.
 * 6. Bounded exponential backoff handles transient controller errors gracefully.
 * 7. WorkManager [ReconnectWorker] + [BridgeCompanionService] restart if Doze kills the process.
 */
@SuppressLint("MissingPermission")
class BridgeForegroundService : Service() {

    companion object {
        private const val TAG = "PixelBridgeService"
        private const val SCAN_TIMEOUT_MS = 25_000L

        const val ACTION_START = "com.pixelbridge.wear.START"
        const val ACTION_START_SCAN = "com.pixelbridge.wear.START_SCAN"
        const val ACTION_STOP_SCAN = "com.pixelbridge.wear.STOP_SCAN"
        const val ACTION_CONNECT_DEVICE = "com.pixelbridge.wear.CONNECT_DEVICE"
        const val ACTION_FORCE_RECONNECT = "com.pixelbridge.wear.FORCE_RECONNECT"
        const val ACTION_DISCONNECT = "com.pixelbridge.wear.DISCONNECT"
        const val ACTION_SEND_ANCS_ACTION = "com.pixelbridge.wear.SEND_ANCS_ACTION"
        const val ACTION_CALL_LINK = "com.pixelbridge.wear.CALL_LINK"
        const val ACTION_MEDIA = "com.pixelbridge.wear.MEDIA"
        const val ACTION_PING_NOW = "com.pixelbridge.wear.PING_NOW"

        const val EXTRA_DEVICE_ADDRESS = "device_address"
        const val EXTRA_DEVICE_NAME = "device_name"
        const val EXTRA_UID = "ancs_uid"
        const val EXTRA_POSITIVE = "ancs_positive"

        fun startIntent(context: Context, action: String = ACTION_START): Intent =
            Intent(context, BridgeForegroundService::class.java).apply { this.action = action }

        fun connectDeviceIntent(context: Context, address: String, name: String): Intent =
            Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_CONNECT_DEVICE
                putExtra(EXTRA_DEVICE_ADDRESS, address)
                putExtra(EXTRA_DEVICE_NAME, name)
            }

        fun ancsActionIntent(context: Context, uid: Long, positive: Boolean): Intent =
            Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_SEND_ANCS_ACTION
                putExtra(EXTRA_UID, uid)
                putExtra(EXTRA_POSITIVE, positive)
            }
    }

    private val fitness by lazy { FitnessMonitor(this) }
    private var dataSubscribed = false
    private var fitnessCapable = false
    private var lastFitnessSend = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gattQueue = GattCommandQueue(TAG)
    private val ancsAssembler = AncsDataSourceAssembler()
    private val backoff = ReconnectBackoff()

    // Track pending ANCS attribute requests in FIFO order (serialized via gattQueue)
    private val pendingEvents = ArrayDeque<AncsProtocol.NotificationEvent>()
    private val eventByUid = ConcurrentHashMap<Long, AncsProtocol.NotificationEvent>()
    private var activeAttributeEvent: AncsProtocol.NotificationEvent? = null

    private val discoveredMap = ConcurrentHashMap<String, DiscoveredPhone>()

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var gatt: BluetoothGatt? = null
    private var isScanning = false
    private var pendingConnectAddress: String? = null
    private var heartbeatSequence = 0
    private var lastPingSentAtMs = 0L
    private var receiversRegistered = false

    private val scanTimeoutRunnable = Runnable { stopScan() }

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            val intervalMs = BridgeStore.preferences.value.heartbeatIntervalSeconds * 1000L
            sendHeartbeatPing()
            mainHandler.postDelayed(this, intervalMs)
        }
    }

    private val reconnectRunnable = Runnable {
        val address = BridgeStore.getPairedDeviceAddress(this)
        if (!address.isNullOrBlank()) {
            connectToAddress(address, autoConnect = true)
        }
    }

    private val callLink = CallLink()
    private inner class CallLink : Runnable {
        private var attempts = 0
        private var manual = false
        private var lastAttempt = -60000L
        private var result = "Idle"

        fun cancel() { mainHandler.removeCallbacks(this) }

        fun schedule(userAction: Boolean = false) {
            if (Build.VERSION.SDK_INT < 37) return
            cancel()
            attempts = 0
            manual = userAction
            mainHandler.postDelayed(this, if (manual) 0L else 3000L)
        }

        fun authorized(address: String): Boolean = Build.VERSION.SDK_INT >= 37 && runCatching {
            getSystemService(android.companion.CompanionDeviceManager::class.java).myAssociations.any {
                it.deviceMacAddress?.toString().equals(address, ignoreCase = true)
            }
        }.getOrDefault(false)

        fun report(message: String) {
            result = message
            BridgeStore.addLog("Call link: $message")
            if (manual) android.widget.Toast.makeText(this@BridgeForegroundService, message,
                android.widget.Toast.LENGTH_SHORT).show()
        }

        override fun run() {
            val address = BridgeStore.getPairedDeviceAddress(this@BridgeForegroundService) ?: return
            val prefs = BridgeStore.preferences.value
            if (!manual && (!prefs.autoCallLink || !prefs.callsEnabled ||
                !BridgeStore.linkHealth.value.phoneCallsAllowed)) return
            val adapter = bluetoothAdapter ?: return
            if (!adapter.isEnabled) return
            val device = adapter.getRemoteDevice(address)
            if (device.bondState != BluetoothDevice.BOND_BONDED) return report("Pair iPhone first")
            if (!authorized(address)) return report("Companion approval needed")
            // HFP client status is watch-wide. Never displace another active headset link.
            when (runCatching { adapter.getProfileConnectionState(16) }.getOrNull()) {
                BluetoothProfile.STATE_CONNECTED -> return report("Hands-free connected")
                BluetoothProfile.STATE_CONNECTING -> return report("Hands-free connecting")
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (!manual && now - lastAttempt < 15000L) return
            lastAttempt = now
            // Public BluetoothDevice.connect() arrived in API 37. Keep the API 35 build compatible.
            val status = runCatching {
                BluetoothDevice::class.java.getMethod("connect").invoke(device) as Int
            }.getOrNull()
            report(when (status) {
                0 -> "Call connection requested"
                null -> "Profile connection unavailable"
                else -> "Profile request failed ($status)"
            })
            attempts++
            if (!manual && status == 0 && attempts < 2) mainHandler.postDelayed(this, 20000L)
        }

        fun diagnostic() = result
    }

    // Android restricts service dumps to DUMP callers. Expose only the selected bonded phone
    // for an explicit companion setup request on watches without the association UI.
    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>?) {
        val address = BridgeStore.getPairedDeviceAddress(this) ?: return
        if (args?.contains("call-link-setup") == true &&
            bluetoothAdapter?.getRemoteDevice(address)?.bondState == BluetoothDevice.BOND_BONDED) {
            writer.println("BondedPhone=$address")
        }
        writer.println("CallLinkAuthorized=" + callLink.authorized(address))
        writer.println("CallLinkStatus=" + callLink.diagnostic())
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_OFF -> {
                            BridgeStore.addLog("Bluetooth turned off")
                            stopHeartbeat()
                            closeGatt()
                            updatePhase(LinkPhase.BLUETOOTH_OFF)
                        }
                        BluetoothAdapter.STATE_ON -> {
                            BridgeStore.addLog("Bluetooth turned on — resuming")
                            val saved = BridgeStore.getPairedDeviceAddress(this@BridgeForegroundService)
                            if (!saved.isNullOrBlank()) {
                                connectToAddress(saved, autoConnect = true)
                            } else {
                                updatePhase(LinkPhase.UNPAIRED)
                            }
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = getParcelableDevice(intent) ?: return
                    if (Build.VERSION.SDK_INT >= 37 &&
                        intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, -1) == BluetoothDevice.TRANSPORT_BREDR &&
                        device.address == gatt?.device?.address && BridgeStore.linkHealth.value.ancsReady) {
                        callLink.schedule()
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = getParcelableDevice(intent) ?: return
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val saved = BridgeStore.getPairedDeviceAddress(this@BridgeForegroundService)
                    if (device.address != saved && device.address != pendingConnectAddress) return

                    when (bondState) {
                        BluetoothDevice.BOND_BONDING -> {
                            BridgeStore.addLog("Pairing with ${device.name ?: device.address}...")
                            updatePhase(LinkPhase.PAIRING)
                        }
                        BluetoothDevice.BOND_BONDED -> {
                            BridgeStore.addLog("Bonded with ${device.name ?: device.address}")
                            mainHandler.postDelayed({
                                val currentGatt = gatt
                                if (currentGatt != null && currentGatt.device.address == device.address) {
                                    currentGatt.discoverServices()
                                } else {
                                    connectToAddress(device.address, autoConnect = false)
                                }
                            }, 500L)
                        }
                        BluetoothDevice.BOND_NONE -> {
                            BridgeStore.addLog("Bond cleared or rejected for ${device.address}")
                        }
                    }
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val advUuids = result.scanRecord?.serviceUuids.orEmpty()
            val hasBridgeUuid = advUuids.contains(ParcelUuid(BridgeUuids.BRIDGE_SERVICE))
            val name = result.scanRecord?.deviceName ?: device.name ?: "BLE Device"

            // Show PixelBridge iPhones first, plus named devices so users can still pair if iOS app is backgrounded
            if (!hasBridgeUuid && (device.name.isNullOrBlank() && result.scanRecord?.deviceName.isNullOrBlank())) {
                return
            }

            discoveredMap[device.address] = DiscoveredPhone(
                name = name,
                address = device.address,
                rssi = result.rssi,
                advertisesBridgeService = hasBridgeUuid
            )
            BridgeStore.setDiscoveredPhones(discoveredMap.values.toList())
        }

        override fun onScanFailed(errorCode: Int) {
            BridgeStore.addLog("BLE scan failed (code=$errorCode)")
            isScanning = false
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            mainHandler.post {
                if (gatt !== this@BridgeForegroundService.gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    backoff.reset()
                    BridgeStore.addLog("BLE connected to ${gatt.device.name ?: gatt.device.address}")
                    BridgeStore.updateLinkHealth {
                        it.copy(
                            phase = LinkPhase.SUBSCRIBING,
                            connectedSinceMs = System.currentTimeMillis(),
                            lastError = null
                        )
                    }
                    WatchNotifier.updateServiceNotification(this@BridgeForegroundService, "Syncing with iPhone...")

                    gattQueue.clear()
                    gattQueue.enqueue("requestMtu") { gatt.requestMtu(247) }
                    // Give bonded iOS links a brief window to settle encryption before discovery
                    mainHandler.postDelayed({ if (gatt === this@BridgeForegroundService.gatt) gatt.discoverServices() }, 400L)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    clearCompanion()
                    stopHeartbeat()
                    gattQueue.clear()
                    ancsAssembler.reset()
                    pendingEvents.clear()
                    activeAttributeEvent = null
                    WatchNotifier.cancelCallNotification(this@BridgeForegroundService)
                    BridgeStore.setActiveCall(null)

                    val saved = BridgeStore.getPairedDeviceAddress(this@BridgeForegroundService)
                    val errText = if (status != BluetoothGatt.GATT_SUCCESS) "GATT status $status" else null
                    BridgeStore.addLog("Disconnected${errText?.let { " ($it)" } ?: ""}")

                    if (saved != null && gatt.device.address == saved) {
                        val delayMs = backoff.nextDelayMs()
                        BridgeStore.updateLinkHealth {
                            it.copy(
                                phase = LinkPhase.RECONNECTING,
                                ancsReady = false,
                                controlChannelReady = false,
                                connectedSinceMs = null,
                                reconnectCount = it.reconnectCount + 1,
                                lastError = errText
                            )
                        }
                        WatchNotifier.updateServiceNotification(
                            this@BridgeForegroundService,
                            "Reconnecting (${delayMs / 1000}s)..."
                        )
                        scheduleReconnect(delayMs)
                    } else {
                        updatePhase(LinkPhase.UNPAIRED)
                    }
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            BridgeStore.addLog("MTU negotiated: $mtu (status=$status)")
            gattQueue.completed("requestMtu")
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            mainHandler.post {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    BridgeStore.addLog("Service discovery failed (status=$status)")
                    return@post
                }

                if (gatt !== this@BridgeForegroundService.gatt) return@post
                dataSubscribed = false
                val bridgeService = gatt.getService(BridgeUuids.BRIDGE_SERVICE)
                val ancsService = gatt.getService(BridgeUuids.ANCS_SERVICE)
                val gattService = gatt.getService(BridgeUuids.GENERIC_ATTRIBUTE_SERVICE)

                BridgeStore.addLog(
                    "Services: Bridge=${bridgeService != null}, ANCS=${ancsService != null}"
                )

                // Step 1: Read encrypted Bond Trigger char on PixelBridge iOS app to force pairing dialog
                bridgeService?.getCharacteristic(BridgeUuids.BRIDGE_BOND_TRIGGER_CHAR)?.let { trigger ->
                    gattQueue.enqueue("readBondTrigger") { gatt.readCharacteristic(trigger) }
                }

                // Step 2: Subscribe to Service Changed (0x2A05) per ANCS spec
                gattService?.getCharacteristic(BridgeUuids.SERVICE_CHANGED_CHAR)?.let { sc ->
                    enqueueEnableNotification(gatt, sc, indication = true, label = "subServiceChanged")
                }

                // Step 3: Subscribe to ANCS Data Source FIRST, then Notification Source
                val dataSource = ancsService?.getCharacteristic(BridgeUuids.ANCS_DATA_SOURCE)
                val notifSource = ancsService?.getCharacteristic(BridgeUuids.ANCS_NOTIFICATION_SOURCE)
                if (dataSource != null && notifSource != null) {
                    enqueueEnableNotification(gatt, dataSource, indication = false, label = "subAncsData")
                    enqueueEnableNotification(gatt, notifSource, indication = false, label = "subAncsNotif")
                } else {
                    BridgeStore.addLog("ANCS not exposed yet — enable Share System Notifications on iPhone")
                    BridgeStore.updateLinkHealth {
                        it.copy(
                            phase = LinkPhase.PAIRING,
                            ancsReady = false,
                            lastError = "Enable Share System Notifications on iPhone"
                        )
                    }
                    // Ensure bonding is initiated if unpaired
                    if (gatt.device.bondState == BluetoothDevice.BOND_NONE) {
                        gatt.device.createBond()
                    }
                }

                // Step 4: Subscribe to PixelBridge Control/Heartbeat & read Capabilities
                bridgeService?.getCharacteristic(BridgeUuids.BRIDGE_CONTROL_CHAR)?.let { ctrl ->
                    enqueueEnableNotification(gatt, ctrl, indication = false, label = "subBridgeControl")
                }
                bridgeService?.getCharacteristic(BridgeUuids.BRIDGE_CAPABILITIES_CHAR)?.let { caps ->
                    gattQueue.enqueue("readCapabilities") { gatt.readCharacteristic(caps) }
                }
                BridgeStore.updateLinkHealth { it.copy(mediaCommands = emptySet()) }
                gatt.getService(BridgeUuids.AMS_SERVICE)?.getCharacteristic(BridgeUuids.AMS_REMOTE)?.let {
                    enqueueEnableNotification(gatt, it, false, "mediaCommands")
                }
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            val charUuid = descriptor.characteristic.uuid
            mainHandler.post {
                if (gatt !== this@BridgeForegroundService.gatt) return@post
                if (charUuid == BridgeUuids.ANCS_DATA_SOURCE) dataSubscribed = status == BluetoothGatt.GATT_SUCCESS
                if (charUuid == BridgeUuids.ANCS_NOTIFICATION_SOURCE && (!dataSubscribed || status != BluetoothGatt.GATT_SUCCESS)) {
                    BridgeStore.updateLinkHealth { it.copy(ancsReady = false, phase = LinkPhase.PAIRING,
                        lastError = "Notification setup incomplete. Tap to reconnect.") }
                }
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    when (charUuid) {
                        BridgeUuids.ANCS_NOTIFICATION_SOURCE -> if (dataSubscribed) {
                            callLink.schedule()
                            BridgeStore.addLog("ANCS ready — receiving Calls & Messages")
                            BridgeStore.updateLinkHealth {
                                it.copy(
                                    phase = LinkPhase.CONNECTED,
                                    ancsReady = true,
                                    lastError = null
                                )
                            }
                            WatchNotifier.updateServiceNotification(
                                this@BridgeForegroundService,
                                "Connected to iPhone (Calls & Messages)"
                            )
                        }
                        BridgeUuids.BRIDGE_CONTROL_CHAR -> {
                            BridgeStore.addLog("PixelBridge keepalive channel active")
                            BridgeStore.updateLinkHealth {
                                it.copy(
                                    controlChannelReady = true,
                                    phase = if (it.ancsReady) LinkPhase.CONNECTED else it.phase
                                )
                            }
                            startHeartbeat()
                        }
                    }
                } else {
                    BridgeStore.addLog("Descriptor write error ($status) for $charUuid")
                    if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION ||
                        status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION
                    ) {
                        BridgeStore.addLog("Auth required — initiating BLE pairing")
                        gatt.device.createBond()
                    }
                }
                gattQueue.completed("descriptor:$charUuid")
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                handleCharacteristicRead(characteristic.uuid, characteristic.value, status)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            handleCharacteristicRead(characteristic.uuid, value, status)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            mainHandler.post {
                if (gatt !== this@BridgeForegroundService.gatt) return@post
                if (characteristic.uuid == BridgeUuids.ANCS_CONTROL_POINT && status != BluetoothGatt.GATT_SUCCESS) {
                    BridgeStore.addLog("ANCS Control Point write failed ($status)")
                    ancsAssembler.reset()
                    activeAttributeEvent = null
                    processNextPendingEvent()
                }
                gattQueue.completed("write:${characteristic.uuid}")
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                handleCharacteristicChanged(gatt, characteristic.uuid, characteristic.value ?: return)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleCharacteristicChanged(gatt, characteristic.uuid, value)
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                BridgeStore.updateLinkHealth { it.copy(rssi = rssi) }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        BridgeStore.loadFromPrefs(this)
        WatchNotifier.ensureChannels(this)
        bluetoothAdapter = (getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

        if (!receiversRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            registerReceiver(bluetoothReceiver, filter)
            receiversRegistered = true
        }

        promoteToForeground("Initializing PixelBridge...")
        ReconnectWorker.schedule(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        fitness.refresh()
        if (!fitness.permitted()) BridgeStore.updateLinkHealth { it.copy(fitnessAck = false) }
        val action = intent?.action ?: ACTION_START
        when (action) {
            ACTION_START -> {
                val saved = BridgeStore.getPairedDeviceAddress(this)
                if (bluetoothAdapter?.isEnabled != true) {
                    updatePhase(LinkPhase.BLUETOOTH_OFF)
                } else if (!saved.isNullOrBlank() && gatt == null) {
                    connectToAddress(saved, autoConnect = true)
                } else if (saved.isNullOrBlank()) {
                    updatePhase(LinkPhase.UNPAIRED)
                }
            }
            ACTION_START_SCAN -> startScan()
            ACTION_STOP_SCAN -> stopScan()
            ACTION_CONNECT_DEVICE -> {
                val address = intent?.getStringExtra(EXTRA_DEVICE_ADDRESS)
                val name = intent?.getStringExtra(EXTRA_DEVICE_NAME) ?: "iPhone"
                if (!address.isNullOrBlank()) {
                    stopScan()
                    pendingConnectAddress = address
                    if (address != BridgeStore.getPairedDeviceAddress(this)) disableFitness()
                    BridgeStore.savePairedDevice(this, address, name)
                    connectToAddress(address, autoConnect = false)
                }
            }
            ACTION_FORCE_RECONNECT -> {
                val saved = BridgeStore.getPairedDeviceAddress(this)
                if (!saved.isNullOrBlank()) {
                    BridgeStore.addLog("Manual reconnect requested")
                    backoff.reset()
                    closeGatt()
                    connectToAddress(saved, autoConnect = false)
                }
            }
            ACTION_DISCONNECT -> {
                stopHeartbeat()
                mainHandler.removeCallbacks(reconnectRunnable)
                closeGatt()
                disableFitness()
                BridgeStore.clearPairedDevice(this)
                WatchNotifier.cancelCallNotification(this)
                WatchNotifier.updateServiceNotification(this, "Not paired")
            }
            ACTION_SEND_ANCS_ACTION -> {
                val uid = intent?.getLongExtra(EXTRA_UID, -1L) ?: -1L
                val positive = intent?.getBooleanExtra(EXTRA_POSITIVE, false) ?: false
                if (uid >= 0L && BridgeStore.activeCall.value?.notificationUid == uid) {
                    sendAncsAction(
                        uid,
                        if (positive) AncsProtocol.ActionId.POSITIVE else AncsProtocol.ActionId.NEGATIVE
                    )
                    WatchNotifier.cancelCallNotification(this)
                    BridgeStore.removeByUid(uid)
                }
            }
            ACTION_CALL_LINK -> callLink.schedule(userAction = true)
            ACTION_MEDIA -> {
                val cmd = intent?.getIntExtra("command", -1) ?: -1
                val link = gatt
                val remote = link?.getService(BridgeUuids.AMS_SERVICE)?.getCharacteristic(BridgeUuids.AMS_REMOTE)
                if (link != null && remote != null && cmd in 2..6 && cmd in BridgeStore.linkHealth.value.mediaCommands) {
                    enqueueWriteCharacteristic(link, remote, byteArrayOf(cmd.toByte()),
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT, "media:$cmd")
                }
            }
            ACTION_PING_NOW -> sendHeartbeatPing()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        fitness.stop()
        stopScan()
        stopHeartbeat()
        mainHandler.removeCallbacks(reconnectRunnable)
        closeGatt()
        if (receiversRegistered) {
            try {
                unregisterReceiver(bluetoothReceiver)
            } catch (_: IllegalArgumentException) {
            }
            receiversRegistered = false
        }
        super.onDestroy()
    }

    private fun promoteToForeground(statusText: String) {
        val notification = WatchNotifier.buildServiceNotification(this, statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                WatchNotifier.SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(WatchNotifier.SERVICE_NOTIFICATION_ID, notification)
        }
    }

    private fun startScan() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            updatePhase(LinkPhase.BLUETOOTH_OFF)
            return
        }
        if (isScanning) return

        discoveredMap.clear()
        // Seed with already-bonded devices so users can pick a manually paired iPhone immediately
        try {
            adapter.bondedDevices?.forEach { bonded ->
                discoveredMap[bonded.address] = DiscoveredPhone(
                    name = bonded.name ?: "Paired Device",
                    address = bonded.address,
                    rssi = 0,
                    advertisesBridgeService = false
                )
            }
            BridgeStore.setDiscoveredPhones(discoveredMap.values.toList())
        } catch (se: SecurityException) {
            updatePhase(LinkPhase.PERMISSION_NEEDED)
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            BridgeStore.addLog("BLE scanner unavailable")
            return
        }

        val settings = ScanSettings.Builder()
            // Wear OS throttles LOW_LATENCY aggressively; LOW_POWER avoids silent scan kills.
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()

        try {
            scanner.startScan(null, settings, scanCallback)
            isScanning = true
            updatePhase(LinkPhase.SCANNING)
            BridgeStore.addLog("Scanning for iPhone (low-power mode)...")
            mainHandler.removeCallbacks(scanTimeoutRunnable)
            mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
        } catch (e: Throwable) {
            BridgeStore.addLog("Scan start failed: ${e.message}")
            isScanning = false
        }
    }

    private fun stopScan() {
        mainHandler.removeCallbacks(scanTimeoutRunnable)
        if (!isScanning) return
        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Throwable) {
        }
        isScanning = false
        if (BridgeStore.linkHealth.value.phase == LinkPhase.SCANNING) {
            val saved = BridgeStore.getPairedDeviceAddress(this)
            updatePhase(if (saved.isNullOrBlank()) LinkPhase.UNPAIRED else LinkPhase.RECONNECTING)
        }
    }

    private fun connectToAddress(address: String, autoConnect: Boolean) {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) {
            updatePhase(LinkPhase.BLUETOOTH_OFF)
            return
        }
        mainHandler.removeCallbacks(reconnectRunnable)
        closeGatt()

        try {
            val device = adapter.getRemoteDevice(address)
            updatePhase(if (autoConnect) LinkPhase.RECONNECTING else LinkPhase.CONNECTING)
            BridgeStore.addLog("Connecting to ${device.name ?: address} (auto=$autoConnect)")
            gatt = device.connectGatt(this, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Throwable) {
            BridgeStore.addLog("connectGatt failed: ${e.message}")
            scheduleReconnect(backoff.nextDelayMs())
        }
    }

    private fun scheduleReconnect(delayMs: Long) {
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun disableFitness() {
        BridgeStore.updatePreferences(this) { it.copy(fitnessEnabled = false) }
        fitness.stop()
    }

    private fun clearCompanion() {
        callLink.cancel()
        fitnessCapable = false
        lastFitnessSend = 0L
        BridgeStore.updateLinkHealth { it.copy(mediaCommands = emptySet(), phoneCallsAllowed = true,
            phoneMessagesAllowed = true, controlChannelReady = false, lastHeartbeatMs = null,
            lastRttMs = null, phoneBatteryPercent = null, fitnessAck = false, ancsReady = false) }
    }

    private fun closeGatt() {
        stopHeartbeat()
        clearCompanion()
        fitnessCapable = false
        lastFitnessSend = 0L
        mainHandler.removeCallbacks(attributeTimeout)
        activeAttributeEvent = null
        pendingEvents.clear()
        eventByUid.clear()
        ancsAssembler.reset()
        gattQueue.clear()
        val old = gatt
        gatt = null
        if (old != null) {
            try {
                old.disconnect()
            } catch (_: Throwable) {
            }
            try {
                old.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleCharacteristicRead(uuid: java.util.UUID, value: ByteArray?, status: Int) {
        mainHandler.post {
            if (uuid == BridgeUuids.BRIDGE_BOND_TRIGGER_CHAR &&
                (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION ||
                    status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION)
            ) {
                BridgeStore.addLog("Bond trigger requested pairing")
                gatt?.device?.createBond()
            } else if (uuid == BridgeUuids.BRIDGE_CAPABILITIES_CHAR &&
                status == BluetoothGatt.GATT_SUCCESS && value != null
            ) {
                BridgeFrameCodec.parseCapabilities(value)?.let { caps ->
                    applyCapabilities(caps)
                    BridgeStore.addLog(
                        "iPhone app v${caps.version} (calls=${caps.callsEnabled}, msgs=${caps.messagesEnabled})"
                    )
                }
            }
            gattQueue.completed("read:$uuid")
        }
    }

    private fun handleCharacteristicChanged(
        gatt: BluetoothGatt,
        uuid: java.util.UUID,
        value: ByteArray
    ) {
        mainHandler.post {
            if (gatt !== this@BridgeForegroundService.gatt) return@post
            when (uuid) {
                BridgeUuids.AMS_REMOTE -> BridgeStore.updateLinkHealth {
                    it.copy(mediaCommands = value.map { byte -> byte.toInt() }.toSet())
                }
                BridgeUuids.SERVICE_CHANGED_CHAR -> {
                    BridgeStore.addLog("iOS services changed — rediscovering ANCS")
                    gatt.discoverServices()
                }
                BridgeUuids.ANCS_NOTIFICATION_SOURCE -> onAncsNotificationEvent(value)
                BridgeUuids.ANCS_DATA_SOURCE -> onAncsDataFragment(value)
                BridgeUuids.BRIDGE_CONTROL_CHAR -> onBridgeControlFrame(value)
            }
        }
    }

    private fun onAncsNotificationEvent(bytes: ByteArray) {
        val event = AncsProtocol.parseNotificationSource(bytes) ?: return

        if (event.eventId == AncsProtocol.EventId.REMOVED) {
            pendingEvents.removeIf { it.notificationUid == event.notificationUid }
            val prev = eventByUid.remove(event.notificationUid)
            WatchNotifier.cancelMessage(this, event.notificationUid)
            if (prev?.categoryId == AncsProtocol.CategoryId.INCOMING_CALL &&
                BridgeStore.activeCall.value?.notificationUid == event.notificationUid) {
                WatchNotifier.cancelCallNotification(this)
            }
            BridgeStore.removeByUid(event.notificationUid)
            return
        }

        // Ignore pre-existing backlog on reconnect so watch doesn't buzz for old messages
        if (event.isPreExisting && event.categoryId != AncsProtocol.CategoryId.INCOMING_CALL) {
            return
        }

        val prefs = BridgeStore.preferences.value
        if (!AncsProtocol.shouldFetchAttributes(event, prefs.callsEnabled && BridgeStore.linkHealth.value.phoneCallsAllowed,
            prefs.messagesEnabled && BridgeStore.linkHealth.value.phoneMessagesAllowed)) {
            return
        }

        eventByUid[event.notificationUid] = event
        pendingEvents.removeIf { it.notificationUid == event.notificationUid }
        if (event.categoryId == AncsProtocol.CategoryId.INCOMING_CALL) pendingEvents.addFirst(event)
        else pendingEvents.addLast(event)
        if (activeAttributeEvent == null) {
            processNextPendingEvent()
        }
    }

    private val attributeTimeout = Runnable {
        if (activeAttributeEvent != null) {
            BridgeStore.addLog("Notification details timed out")
            activeAttributeEvent = null
            ancsAssembler.reset()
            processNextPendingEvent()
        }
    }

    private fun processNextPendingEvent() {
        mainHandler.removeCallbacks(attributeTimeout)
        val currentGatt = gatt ?: return
        val next = pendingEvents.pollFirst() ?: run {
            activeAttributeEvent = null
            return
        }
        val controlPoint = currentGatt
            .getService(BridgeUuids.ANCS_SERVICE)
            ?.getCharacteristic(BridgeUuids.ANCS_CONTROL_POINT)
            ?: return

        activeAttributeEvent = next
        mainHandler.postDelayed(attributeTimeout, 12000L)
        ancsAssembler.beginRequest(next.notificationUid, AncsProtocol.DEFAULT_REQUESTED_ATTRIBUTES.size)
        val cmd = AncsProtocol.buildGetNotificationAttributesCommand(next.notificationUid)
        enqueueWriteCharacteristic(
            currentGatt,
            controlPoint,
            cmd,
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            "getAncsAttrs:${next.notificationUid}"
        )
    }

    private fun onAncsDataFragment(fragment: ByteArray) {
        val active = activeAttributeEvent ?: return
        val attrs = ancsAssembler.appendFragment(fragment) ?: return
        if (attrs.notificationUid != active.notificationUid) return
        val event = eventByUid[attrs.notificationUid]?.takeIf { it === active }
        activeAttributeEvent = null

        val link = BridgeStore.linkHealth.value
        if (event != null && AncsProtocol.shouldFetchAttributes(event,
            BridgeStore.preferences.value.callsEnabled && link.phoneCallsAllowed,
            BridgeStore.preferences.value.messagesEnabled && link.phoneMessagesAllowed)) {
            val now = System.currentTimeMillis()
            val prefs = BridgeStore.preferences.value

            when {
                event.categoryId == AncsProtocol.CategoryId.INCOMING_CALL -> {
                    val call = ActiveCall(
                        notificationUid = attrs.notificationUid,
                        callerName = attrs.title.ifBlank { "Unknown Caller" },
                        subtitle = attrs.subtitle.ifBlank { "Incoming iPhone Call" },
                        positiveLabel = attrs.positiveActionLabel,
                        negativeLabel = attrs.negativeActionLabel,
                        canAnswer = event.hasPositiveAction,
                        canDecline = event.hasNegativeAction,
                        receivedAtMs = now
                    )
                    BridgeStore.setActiveCall(call)
                    WatchNotifier.showIncomingCall(this, call)
                    BridgeStore.addLog("Incoming call: ${call.callerName}")
                }
                event.categoryId == AncsProtocol.CategoryId.MISSED_CALL ||
                    event.categoryId == AncsProtocol.CategoryId.VOICEMAIL -> {
                    val msg = BridgeMessage(
                        notificationUid = attrs.notificationUid,
                        appIdentifier = attrs.appIdentifier,
                        appDisplayName = if (event.categoryId == AncsProtocol.CategoryId.VOICEMAIL) "Voicemail" else "Missed Call",
                        sender = attrs.title.ifBlank { "Unknown" },
                        body = attrs.message.ifBlank { attrs.subtitle },
                        receivedAtMs = now,
                        isMissedCall = true
                    )
                    BridgeStore.upsertMessage(msg)
                    WatchNotifier.showMessage(this, msg)
                    BridgeStore.addLog("${msg.appDisplayName}: ${msg.sender}")
                }
                prefs.messagesEnabled && AncsProtocol.acceptsMessage(event.categoryId,
                    attrs.appIdentifier, prefs.allowAllSocialApps) -> {
                    run {
                        val msg = BridgeMessage(
                            notificationUid = attrs.notificationUid,
                            appIdentifier = attrs.appIdentifier,
                            appDisplayName = AppLabelMapper.displayName(attrs.appIdentifier),
                            sender = attrs.title.ifBlank { AppLabelMapper.displayName(attrs.appIdentifier) },
                            body = listOf(attrs.subtitle, attrs.message)
                                .filter { it.isNotBlank() }.distinct().joinToString("\n"),
                            receivedAtMs = now
                        )
                        BridgeStore.upsertMessage(msg)
                        WatchNotifier.showMessage(this, msg)
                        BridgeStore.addLog("Message (${msg.appDisplayName}) from ${msg.sender}")
                    }
                }
            }
        }

        // Process next queued ANCS event if any arrived while assembling this one
        processNextPendingEvent()
    }

    private fun applyCapabilities(caps: BridgeFrameCodec.Capabilities) {
        if (caps.version != BridgeFrameCodec.PROTOCOL_VERSION) return
        fitnessCapable = caps.featureMask and BridgeFrameCodec.FeatureFlag.HEALTH_SYNC != 0
        BridgeStore.updateLinkHealth { it.copy(phoneCallsAllowed = caps.callsEnabled,
            phoneMessagesAllowed = caps.messagesEnabled) }
    }

    private fun onBridgeControlFrame(bytes: ByteArray) {
        val frame = BridgeFrameCodec.decode(bytes) ?: return
        if (frame.version != BridgeFrameCodec.PROTOCOL_VERSION) return
        when (frame.opcode) {
            BridgeFrameCodec.Opcode.HEALTH_SYNC -> if (frame.payload.contentEquals(byteArrayOf(1))) {
                BridgeStore.updateLinkHealth { it.copy(fitnessAck = true) }
            }
            BridgeFrameCodec.Opcode.PONG -> {
                val now = System.currentTimeMillis()
                val rtt = if (lastPingSentAtMs > 0L) (now - lastPingSentAtMs).coerceAtLeast(0L) else null
                if (frame.payload.size == 7)
                    BridgeFrameCodec.parseCapabilities(frame.payload.copyOfRange(2, 7))?.let(::applyCapabilities)
                val pong = BridgeFrameCodec.parsePong(frame.payload)
                BridgeStore.updateLinkHealth {
                    it.copy(
                        lastHeartbeatMs = now,
                        lastRttMs = rtt,
                        phoneBatteryPercent = pong?.phoneBatteryPercent ?: it.phoneBatteryPercent,
                        phoneCharging = pong?.isCharging ?: it.phoneCharging
                    )
                }
            }
            BridgeFrameCodec.Opcode.CONFIG_UPDATE -> {
                BridgeFrameCodec.parseCapabilities(frame.payload)?.let(::applyCapabilities)
            }
        }
    }

    private fun sendAncsAction(uid: Long, actionId: AncsProtocol.ActionId) {
        val currentGatt = gatt ?: return
        val cp = currentGatt
            .getService(BridgeUuids.ANCS_SERVICE)
            ?.getCharacteristic(BridgeUuids.ANCS_CONTROL_POINT)
            ?: return
        val cmd = AncsProtocol.buildPerformActionCommand(uid, actionId)
        enqueueWriteCharacteristic(
            currentGatt,
            cp,
            cmd,
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            "ancsAction:${actionId.name}"
        )
        BridgeStore.addLog("Sent ANCS action ${actionId.name} for UID $uid")
    }

    private fun startHeartbeat() {
        mainHandler.removeCallbacks(heartbeatRunnable)
        mainHandler.postDelayed(heartbeatRunnable, 3_000L)
    }

    private fun stopHeartbeat() {
        mainHandler.removeCallbacks(heartbeatRunnable)
    }

    private fun sendHeartbeatPing() {
        val currentGatt = gatt ?: return
        val ctrl = currentGatt
            .getService(BridgeUuids.BRIDGE_SERVICE)
            ?.getCharacteristic(BridgeUuids.BRIDGE_CONTROL_CHAR)
            ?: return
        heartbeatSequence = (heartbeatSequence + 1) and 0xFFFF
        lastPingSentAtMs = System.currentTimeMillis()
        if (fitnessCapable && currentGatt.device.address == BridgeStore.getPairedDeviceAddress(this) &&
            lastPingSentAtMs - lastFitnessSend >= 60000L) {
            fitness.sample()?.let { sample ->
                val frame = BridgeFrameCodec.encode(BridgeFrameCodec.Opcode.HEALTH_SYNC, heartbeatSequence, sample)
                gattQueue.enqueue("fitness") {
                    if (!fitness.permitted() || currentGatt !== gatt || !fitnessCapable) return@enqueue false
                    if (Build.VERSION.SDK_INT >= 33) {
                        currentGatt.writeCharacteristic(ctrl, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == 0
                    } else {
                        ctrl.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        ctrl.value = frame
                        currentGatt.writeCharacteristic(ctrl)
                    }
                }
                lastFitnessSend = lastPingSentAtMs
            }
        }
        val watchBattery = readBatteryPercent()
        val packet = BridgeFrameCodec.encodePing(heartbeatSequence, watchBattery)
        enqueueWriteCharacteristic(
            currentGatt,
            ctrl,
            packet,
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            "ping:$heartbeatSequence"
        )

    }

    private fun readBatteryPercent(): Int? {
        val bm = getSystemService(BATTERY_SERVICE) as? BatteryManager ?: return null
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (pct in 0..100) pct else null
    }

    private fun enqueueEnableNotification(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        indication: Boolean,
        label: String
    ) {
        gattQueue.enqueue(label) {
            gatt.setCharacteristicNotification(characteristic, true)
            val cccd = characteristic.getDescriptor(BridgeUuids.CCCD) ?: return@enqueue false
            val value = if (indication) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
        }
    }

    private fun enqueueWriteCharacteristic(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray,
        writeType: Int,
        label: String
    ) {
        gattQueue.enqueue(label) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(characteristic, payload, writeType) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.writeType = writeType
                @Suppress("DEPRECATION")
                characteristic.value = payload
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
        }
    }

    private fun updatePhase(phase: LinkPhase) {
        BridgeStore.updateLinkHealth { it.copy(phase = phase) }
        WatchNotifier.updateServiceNotification(this, phase.label)
    }

    @Suppress("DEPRECATION")
    private fun getParcelableDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }
}
