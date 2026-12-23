package com.pixelbridge.wear.data

/**
 * Domain models for v1 (Calls and Messages only) plus clean diagnostic logging.
 */
data class ActiveCall(
    val notificationUid: Long,
    val callerName: String,
    val subtitle: String,
    val positiveLabel: String,
    val negativeLabel: String,
    val canAnswer: Boolean,
    val canDecline: Boolean,
    val receivedAtMs: Long
)

data class BridgeMessage(
    val notificationUid: Long,
    val appIdentifier: String,
    val appDisplayName: String,
    val sender: String,
    val body: String,
    val receivedAtMs: Long,
    val isMissedCall: Boolean = false
)

data class DiscoveredPhone(
    val name: String,
    val address: String,
    val rssi: Int,
    val advertisesBridgeService: Boolean
)

data class BridgeLogEntry(
    val timestampMs: Long,
    val message: String
)

data class BridgePreferences(
    val autoCallLink: Boolean = true,
    val fitnessEnabled: Boolean = false,
    val callsEnabled: Boolean = true,
    val messagesEnabled: Boolean = true,
    val allowAllSocialApps: Boolean = true,
    val heartbeatIntervalSeconds: Int = 20
)

object AppLabelMapper {
    fun displayName(bundleId: String): String = if (bundleId.startsWith("com.pixelbridge.ios")) "PixelBridge" else if (bundleId.equals("com.microsoft.Office.Outlook", true)) "Outlook" else when (bundleId) {
        "com.apple.MobileSMS" -> "Messages"
        "com.apple.mobilephone" -> "Phone"
        "net.whatsapp.WhatsApp", "net.whatsapp.WhatsAppSMB" -> "WhatsApp"
        "ph.telegra.Telegraph" -> "Telegram"
        "org.thoughtcrime.securesms" -> "Signal"
        "com.facebook.Messenger" -> "Messenger"
        "com.burbn.instagram" -> "Instagram"
        "com.apple.facetime" -> "FaceTime"
        else -> bundleId.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            .ifBlank { "iPhone" }
    }
}
