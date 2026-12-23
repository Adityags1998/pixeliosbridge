package com.pixelbridge.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Message
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.pixelbridge.wear.service.FitnessMonitor
import com.pixelbridge.wear.service.BridgeForegroundService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Card
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.pixelbridge.wear.ble.LinkHealth
import com.pixelbridge.wear.ble.LinkPhase
import com.pixelbridge.wear.data.ActiveCall
import com.pixelbridge.wear.data.BridgeMessage
import com.pixelbridge.wear.data.BridgeLogEntry
import androidx.compose.runtime.remember
import com.pixelbridge.wear.data.BridgePreferences
import com.pixelbridge.wear.data.BridgeStore
import com.pixelbridge.wear.data.DiscoveredPhone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private object Routes {
    const val HOME = "home"
    const val PAIR = "pair"
    const val MESSAGES = "messages"
    const val SETTINGS = "settings"
    const val LOGS = "logs"
}

@Composable
fun BridgeWearApp(
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectDevice: (DiscoveredPhone) -> Unit,
    onForceReconnect: () -> Unit,
    onUnpair: () -> Unit,
    onAnswerCall: (Long) -> Unit,
    onDeclineCall: (Long) -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onUpdatePrefs: ((BridgePreferences) -> BridgePreferences) -> Unit
) {

    val activeCall by BridgeStore.activeCall.collectAsStateWithLifecycle()

    BridgeTheme {
        val ringing = activeCall
        if (ringing != null) {
            IncomingCallScreen(
                call = ringing,
                onAnswer = { onAnswerCall(ringing.notificationUid) },
                onDecline = { onDeclineCall(ringing.notificationUid) }
            )
            return@BridgeTheme
        }

        val navController = rememberSwipeDismissableNavController()
        SwipeDismissableNavHost(
            navController = navController,
            startDestination = Routes.HOME
        ) {
            composable(Routes.HOME) {
                val messages by BridgeStore.messages.collectAsStateWithLifecycle()
                val health by BridgeStore.linkHealth.collectAsStateWithLifecycle()
                HomeScreen(
                    health = health,
                    messageCount = messages.size,
                    onOpenMessages = { navController.navigate(Routes.MESSAGES) },
                    onOpenPair = {
                        onStartScan()
                        navController.navigate(Routes.PAIR)
                    },
                    onReconnect = onForceReconnect,
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                )
            }
            composable(Routes.PAIR) {
                val phones by BridgeStore.discoveredPhones.collectAsStateWithLifecycle()
                val health by BridgeStore.linkHealth.collectAsStateWithLifecycle()
                PairScreen(
                    health = health,
                    phones = phones,
                    onScan = onStartScan,
                    onStopScan = onStopScan,
                    onSelectPhone = { phone ->
                        onConnectDevice(phone)
                        navController.popBackStack()
                    }
                )
            }
            composable(Routes.MESSAGES) {
                val messages by BridgeStore.messages.collectAsStateWithLifecycle()
                MessagesScreen(
                    messages = messages,
                    onClear = { BridgeStore.clearMessages() }
                )
            }
            composable(Routes.SETTINGS) {
                val prefs by BridgeStore.preferences.collectAsStateWithLifecycle()
                val health by BridgeStore.linkHealth.collectAsStateWithLifecycle()
                SettingsScreen(
                    prefs = prefs,
                    isPaired = health.pairedDeviceAddress != null,
                    onUpdatePrefs = onUpdatePrefs,
                    onBatteryExemption = onRequestBatteryExemption,
                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                    onUnpair = {
                        onUnpair()
                        navController.popBackStack()
                    }
                )
            }
            composable(Routes.LOGS) {
                val logs by BridgeStore.logs.collectAsStateWithLifecycle()
                LogsScreen(logs = logs)
            }
        }
    }
}

@Composable
private fun IncomingCallScreen(
    call: ActiveCall,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    Scaffold(timeText = { TimeText() }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(BridgeColors.Background)
                .padding(horizontal = 18.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "iPhone Call",
                color = BridgeColors.Connected,
                style = MaterialTheme.typography.caption2,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = call.callerName,
                style = MaterialTheme.typography.title2,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (call.subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = call.subtitle,
                    color = BridgeColors.TextMuted,
                    style = MaterialTheme.typography.caption2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onDecline,
                    enabled = call.canDecline,
                    colors = ButtonDefaults.buttonColors(backgroundColor = BridgeColors.Danger),
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(Icons.Rounded.CallEnd, contentDescription = "Decline", tint = Color.White)
                }
                Button(
                    onClick = onAnswer,
                    enabled = call.canAnswer,
                    colors = ButtonDefaults.buttonColors(backgroundColor = BridgeColors.Connected),
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(Icons.Rounded.Call, contentDescription = "Answer", tint = Color.Black)
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    health: LinkHealth,
    messageCount: Int,
    onOpenMessages: () -> Unit,
    onOpenPair: () -> Unit,
    onReconnect: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val listState = rememberLazyListState()
    val statusColor = when (health.phase) {
        LinkPhase.CONNECTED -> BridgeColors.Connected
        LinkPhase.RECONNECTING, LinkPhase.PAIRING, LinkPhase.SUBSCRIBING, LinkPhase.CONNECTING ->
            BridgeColors.Warning
        LinkPhase.SCANNING -> BridgeColors.Primary
        else -> BridgeColors.TextMuted
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(lazyListState = listState) }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = health.phase.label,
                            color = statusColor,
                            style = MaterialTheme.typography.caption1,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = health.pairedDeviceName ?: "PixelBridge",
                        style = MaterialTheme.typography.title3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    CallAudioStatus()
                    Text(when {
                        health.lastHeartbeatMs != null -> "iPhone app linked"
                        health.controlChannelReady -> "Waiting for iPhone app"
                        else -> "Watch-only mode"
                    }, fontSize = 11.sp, color = BridgeColors.TextMuted)
                    if (!health.phoneCallsAllowed || !health.phoneMessagesAllowed) {
                        Text(when {
                            !health.phoneCallsAllowed && !health.phoneMessagesAllowed -> "Phone paused alerts"
                            !health.phoneCallsAllowed -> "Phone paused calls"
                            else -> "Phone paused messages"
                        }, fontSize = 11.sp, color = BridgeColors.Warning)
                    }
                    val meta = buildList {
                        health.phoneBatteryPercent?.let { add("iPhone $it%") }
                        health.lastRttMs?.let { add("${it}ms") }
                        if (health.reconnectCount > 0) add("${health.reconnectCount} retry")
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            color = BridgeColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            if (health.lastError != null) {
                item {
                    Card(
                        onClick = onReconnect,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.SyncProblem,
                                contentDescription = null,
                                tint = BridgeColors.Warning,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = health.lastError,
                                color = BridgeColors.Warning,
                                fontSize = 11.sp,
                                maxLines = 2
                            )
                        }
                    }
                }
            }

            item {
                Chip(
                    onClick = onOpenMessages,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Messages") },
                    secondaryLabel = { Text(if (messageCount == 0) "No messages yet" else "$messageCount recent") },
                    icon = { Icon(Icons.Rounded.Message, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            if (health.mediaCommands.any { it in 2..6 }) {
                item { MediaControls(health.mediaCommands) }
            }

            if (health.pairedDeviceAddress == null) {
                item {
                    Chip(
                        onClick = onOpenPair,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Pair iPhone") },
                        secondaryLabel = { Text("Scan via BLE") },
                        icon = { Icon(Icons.Rounded.BluetoothSearching, contentDescription = null) },
                        colors = ChipDefaults.primaryChipColors()
                    )
                }
            } else {
                item {
                    Chip(
                        onClick = onReconnect,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Reconnect Now") },
                        icon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                        colors = ChipDefaults.secondaryChipColors()
                    )
                }
            }

            item {
                Chip(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Settings") },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }
        }
    }
}

@Composable
private fun PairScreen(
    health: LinkHealth,
    phones: List<DiscoveredPhone>,
    onScan: () -> Unit,
    onStopScan: () -> Unit,
    onSelectPhone: (DiscoveredPhone) -> Unit
) {
    val listState = rememberLazyListState()
    val scanning = health.phase == LinkPhase.SCANNING

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(lazyListState = listState) }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = if (scanning) "Scanning..." else "Select iPhone",
                    style = MaterialTheme.typography.title3,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                )
            }
            if (scanning) {
                item {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp
                    )
                }
            }
            item {
                Chip(
                    onClick = { if (scanning) onStopScan() else onScan() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (scanning) "Stop Scan" else "Scan Again") },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }
            items(phones, key = { it.address }) { phone ->
                Chip(
                    onClick = { onSelectPhone(phone) },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            text = phone.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = if (phone.advertisesBridgeService) {
                                "PixelBridge · ${phone.rssi} dBm"
                            } else {
                                "${phone.address.takeLast(8)} · ${phone.rssi} dBm"
                            },
                            fontSize = 10.sp
                        )
                    },
                    icon = {
                        Icon(
                            if (phone.advertisesBridgeService) Icons.Rounded.CheckCircle
                            else Icons.Rounded.BluetoothSearching,
                            contentDescription = null,
                            tint = if (phone.advertisesBridgeService) BridgeColors.Connected else BridgeColors.TextMuted
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }
        }
    }
}

@Composable
private fun MessagesScreen(
    messages: List<BridgeMessage>,
    onClear: () -> Unit
) {
    val listState = rememberLazyListState()
    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(lazyListState = listState) }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = "Calls & Messages",
                    style = MaterialTheme.typography.title3,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
            }
            if (messages.isEmpty()) {
                item {
                    Text(
                        text = "Incoming iPhone texts and missed calls appear here.",
                        color = BridgeColors.TextMuted,
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            } else {
                items(messages, key = { it.notificationUid }) { msg ->
                    Card(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = msg.appDisplayName,
                                    color = if (msg.isMissedCall) BridgeColors.Danger else BridgeColors.Primary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = formatTime(msg.receivedAtMs),
                                    color = BridgeColors.TextMuted,
                                    fontSize = 10.sp
                                )
                            }
                            Text(
                                text = msg.sender.ifBlank { "iPhone" },
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (msg.body.isNotBlank()) {
                                Text(
                                    text = msg.body,
                                    color = BridgeColors.TextMuted,
                                    fontSize = 12.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                item {
                    Chip(
                        onClick = onClear,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Clear List") },
                        colors = ChipDefaults.secondaryChipColors()
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    prefs: BridgePreferences,
    isPaired: Boolean,
    onUpdatePrefs: ((BridgePreferences) -> BridgePreferences) -> Unit,
    onBatteryExemption: () -> Unit,
    onOpenLogs: () -> Unit,
    onUnpair: () -> Unit
) {
    val listState = rememberLazyListState()
    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(lazyListState = listState) }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.title3,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
            }
            if (android.os.Build.VERSION.SDK_INT >= 37 && isPaired) {
                item {
                    ToggleChip(
                        checked = prefs.autoCallLink,
                        onCheckedChange = { enabled -> onUpdatePrefs { it.copy(autoCallLink = enabled) } },
                        label = { Text("Auto call link") },
                        secondaryLabel = { Text("Reconnect hands-free", fontSize = 10.sp) },
                        toggleControl = { Icon(ToggleChipDefaults.switchIcon(prefs.autoCallLink), null) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    val context = LocalContext.current
                    Chip(
                        label = { Text("Retry call link") },
                        onClick = { context.startService(BridgeForegroundService.startIntent(context,
                            BridgeForegroundService.ACTION_CALL_LINK)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            item { FitnessToggle(prefs, isPaired, onUpdatePrefs) }
            item {
                ToggleChip(
                    checked = prefs.callsEnabled,
                    onCheckedChange = { checked -> onUpdatePrefs { it.copy(callsEnabled = checked) } },
                    label = { Text("Calls") },
                    toggleControl = {
                        Icon(
                            imageVector = ToggleChipDefaults.switchIcon(checked = prefs.callsEnabled),
                            contentDescription = null
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                ToggleChip(
                    checked = prefs.messagesEnabled,
                    onCheckedChange = { checked -> onUpdatePrefs { it.copy(messagesEnabled = checked) } },
                    label = { Text("Messages") },
                    toggleControl = {
                        Icon(
                            imageVector = ToggleChipDefaults.switchIcon(checked = prefs.messagesEnabled),
                            contentDescription = null
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                ToggleChip(
                    checked = prefs.allowAllSocialApps,
                    onCheckedChange = { checked -> onUpdatePrefs { it.copy(allowAllSocialApps = checked) } },
                    label = { Text("All Chat Apps") },
                    secondaryLabel = { Text(if (prefs.allowAllSocialApps) "WhatsApp, SMS, etc." else "Allowlist only") },
                    toggleControl = {
                        Icon(
                            imageVector = ToggleChipDefaults.switchIcon(checked = prefs.allowAllSocialApps),
                            contentDescription = null
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                Chip(
                    onClick = onBatteryExemption,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Keep Alive") },
                    secondaryLabel = { Text("Disable battery opt.") },
                    icon = { Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }
            item {
                Chip(
                    onClick = onOpenLogs,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Connection Logs") },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }
            if (isPaired) {
                item {
                    Chip(
                        onClick = onUnpair,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Unpair iPhone") },
                        colors = ChipDefaults.chipColors(backgroundColor = BridgeColors.Danger)
                    )
                }
            }
        }
    }
}

@Composable
private fun LogsScreen(logs: List<BridgeLogEntry>) {
    val listState = rememberLazyListState()
    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(lazyListState = listState) }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.Start
        ) {
            item {
                Text(
                    text = "Diagnostics",
                    style = MaterialTheme.typography.title3,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
            }
            items(logs) { line ->
                Text(
                    text = remember(line) { "${formatTime(line.timestampMs)} ${line.message}" },
                    color = BridgeColors.TextMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
    }
}

private fun formatTime(timestampMs: Long): String {
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
}

@Composable
private fun CallAudioStatus() {
    val context = LocalContext.current
    val state by produceState("Checking call profile", context) {
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        while (true) {
            // AOSP HFP client profile 16. Aggregate profile, not a per-call audio route.
            value = when (runCatching { adapter?.getProfileConnectionState(16) }.getOrNull()) {
                2 -> "Hands-free connected"
                1 -> "Hands-free connecting"
                0 -> "Hands-free offline"
                else -> "Hands-free unknown"
            }
            kotlinx.coroutines.delay(5000)
        }
    }
    Text(state, fontSize = 11.sp, color = BridgeColors.TextMuted)
}

@Composable
private fun FitnessToggle(prefs: BridgePreferences, paired: Boolean,
    update: ((BridgePreferences) -> BridgePreferences) -> Unit) {
    val context = LocalContext.current
    val status by FitnessMonitor.status.collectAsStateWithLifecycle()
    val link by BridgeStore.linkHealth.collectAsStateWithLifecycle()
    fun change(enabled: Boolean) {
        update { it.copy(fitnessEnabled = enabled) }
        androidx.core.content.ContextCompat.startForegroundService(context,
            BridgeForegroundService.startIntent(context, BridgeForegroundService.ACTION_START))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && paired) change(true)
        else android.widget.Toast.makeText(context, "Fitness sharing remains off", android.widget.Toast.LENGTH_SHORT).show()
    }
    ToggleChip(
        checked = prefs.fitnessEnabled,
        enabled = paired || prefs.fitnessEnabled,
        onCheckedChange = { if (it) permission.launch(android.Manifest.permission.ACTIVITY_RECOGNITION) else change(false) },
        label = { Text("Share fitness") },
        secondaryLabel = { Text(if (prefs.fitnessEnabled) status + if (link.fitnessAck) " · Synced" else "" else "Steps + km to iPhone", fontSize = 10.sp) },
        toggleControl = { Icon(ToggleChipDefaults.switchIcon(prefs.fitnessEnabled), contentDescription = null) },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun MediaControls(commands: Set<Int>) {
    val context = LocalContext.current
    @Composable fun control(id: Int, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
        Button(
            modifier = Modifier.size(44.dp),
            enabled = id in commands,
            onClick = {
                context.startService(BridgeForegroundService.startIntent(context, BridgeForegroundService.ACTION_MEDIA)
                    .putExtra("command", id))
            }
        ) { Icon(icon, contentDescription = label) }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("iPhone media", style = MaterialTheme.typography.caption1)
        if (commands.any { it in 2..4 }) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                control(4, "Previous track", Icons.Rounded.SkipPrevious)
                control(2, "Play or pause", Icons.Rounded.PlayArrow)
                control(3, "Next track", Icons.Rounded.SkipNext)
            }
        }
        if (5 in commands || 6 in commands) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                control(6, "Volume down", Icons.Rounded.VolumeDown)
                control(5, "Volume up", Icons.Rounded.VolumeUp)
            }
        }
    }
}
