package com.pixelbridge.wear.ble

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin implementation of Apple Notification Center Service (ANCS) v1.0 wire protocol.
 * Decoupled from Android SDK classes so it can be thoroughly verified with JVM unit tests.
 */
object AncsProtocol {

    enum class EventId(val value: Int) {
        ADDED(0),
        MODIFIED(1),
        REMOVED(2);

        companion object {
            fun fromByte(b: Byte): EventId? = entries.find { it.value == (b.toInt() and 0xFF) }
        }
    }

    object EventFlag {
        const val SILENT = 1 shl 0
        const val IMPORTANT = 1 shl 1
        const val PRE_EXISTING = 1 shl 2
        const val POSITIVE_ACTION = 1 shl 3
        const val NEGATIVE_ACTION = 1 shl 4
    }

    enum class CategoryId(val value: Int) {
        OTHER(0),
        INCOMING_CALL(1),
        MISSED_CALL(2),
        VOICEMAIL(3),
        SOCIAL(4),
        SCHEDULE(5),
        EMAIL(6),
        NEWS(7),
        HEALTH_AND_FITNESS(8),
        BUSINESS_AND_FINANCE(9),
        LOCATION(10),
        ENTERTAINMENT(11);

        val isCallCategory: Boolean
            get() = this == INCOMING_CALL || this == MISSED_CALL || this == VOICEMAIL

        companion object {
            fun fromByte(b: Byte): CategoryId =
                entries.find { it.value == (b.toInt() and 0xFF) } ?: OTHER
        }
    }

    enum class AttributeId(val value: Int, val hasMaxLength: Boolean) {
        APP_IDENTIFIER(0, false),
        TITLE(1, true),
        SUBTITLE(2, true),
        MESSAGE(3, true),
        MESSAGE_SIZE(4, false),
        DATE(5, false),
        POSITIVE_ACTION_LABEL(6, false),
        NEGATIVE_ACTION_LABEL(7, false);

        companion object {
            fun fromByte(b: Byte): AttributeId? = entries.find { it.value == (b.toInt() and 0xFF) }
        }
    }

    enum class ActionId(val value: Byte) {
        POSITIVE(0x00), // Answer incoming call / open primary action
        NEGATIVE(0x01)  // Decline incoming call / dismiss notification
    }

    private const val CMD_GET_NOTIFICATION_ATTRIBUTES: Byte = 0x00
    private const val CMD_PERFORM_NOTIFICATION_ACTION: Byte = 0x02

    val DEFAULT_REQUESTED_ATTRIBUTES: List<Pair<AttributeId, Int>> = listOf(
        AttributeId.APP_IDENTIFIER to 0,
        AttributeId.TITLE to 96,
        AttributeId.SUBTITLE to 64,
        AttributeId.MESSAGE to 256,
        AttributeId.DATE to 0,
        AttributeId.POSITIVE_ACTION_LABEL to 0,
        AttributeId.NEGATIVE_ACTION_LABEL to 0
    )

    val DEFAULT_MESSAGING_APPS: Set<String> = setOf(
        "com.apple.MobileSMS",
        "net.whatsapp.WhatsApp",
        "net.whatsapp.WhatsAppSMB",
        "ph.telegra.Telegraph",
        "org.thoughtcrime.securesms",
        "com.facebook.Messenger",
        "com.burbn.instagram"
    )

    data class NotificationEvent(
        val eventId: EventId,
        val flags: Int,
        val categoryId: CategoryId,
        val categoryCount: Int,
        val notificationUid: Long
    ) {
        val isSilent: Boolean get() = (flags and EventFlag.SILENT) != 0
        val isImportant: Boolean get() = (flags and EventFlag.IMPORTANT) != 0
        val isPreExisting: Boolean get() = (flags and EventFlag.PRE_EXISTING) != 0
        val hasPositiveAction: Boolean get() = (flags and EventFlag.POSITIVE_ACTION) != 0
        val hasNegativeAction: Boolean get() = (flags and EventFlag.NEGATIVE_ACTION) != 0
    }

    data class NotificationAttributes(
        val notificationUid: Long,
        val appIdentifier: String = "",
        val title: String = "",
        val subtitle: String = "",
        val message: String = "",
        val date: String = "",
        val positiveActionLabel: String = "",
        val negativeActionLabel: String = ""
    )

    /**
     * Parses an 8-byte ANCS Notification Source packet (little-endian).
     */
    fun parseNotificationSource(bytes: ByteArray): NotificationEvent? {
        if (bytes.size < 8) return null
        val eventId = EventId.fromByte(bytes[0]) ?: return null
        val flags = bytes[1].toInt() and 0xFF
        val category = CategoryId.fromByte(bytes[2])
        val count = bytes[3].toInt() and 0xFF
        val uid = ByteBuffer.wrap(bytes, 4, 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .int.toLong() and 0xFFFFFFFFL
        return NotificationEvent(
            eventId = eventId,
            flags = flags,
            categoryId = category,
            categoryCount = count,
            notificationUid = uid
        )
    }

    /**
     * Builds a Control Point command requesting attributes for [notificationUid].
     */
    fun buildGetNotificationAttributesCommand(
        notificationUid: Long,
        attributes: List<Pair<AttributeId, Int>> = DEFAULT_REQUESTED_ATTRIBUTES
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(CMD_GET_NOTIFICATION_ATTRIBUTES.toInt())
        val uidBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        uidBuf.putInt((notificationUid and 0xFFFFFFFFL).toInt())
        out.write(uidBuf.array())

        for ((attr, maxLen) in attributes) {
            out.write(attr.value)
            if (attr.hasMaxLength) {
                val lenBuf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
                lenBuf.putShort((maxLen and 0xFFFF).toShort())
                out.write(lenBuf.array())
            }
        }
        return out.toByteArray()
    }

    /**
     * Builds a Control Point command performing Answer/Decline/Dismiss on [notificationUid].
     */
    fun buildPerformActionCommand(notificationUid: Long, actionId: ActionId): ByteArray {
        val buf = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(CMD_PERFORM_NOTIFICATION_ACTION)
        buf.putInt((notificationUid and 0xFFFFFFFFL).toInt())
        buf.put(actionId.value)
        return buf.array()
    }

    /**
     * v1 Scope Filter: fast pre-filter on Notification Source category before querying Data Source.
     */
    private val messageCategories = setOf(CategoryId.SOCIAL, CategoryId.EMAIL,
        CategoryId.SCHEDULE, CategoryId.OTHER, CategoryId.BUSINESS_AND_FINANCE)

    fun acceptsMessage(category: CategoryId, bundle: String, allSocial: Boolean): Boolean =
        category in messageCategories && (bundle.startsWith("com.pixelbridge.ios") || bundle.equals("com.microsoft.Office.Outlook", true) ||
            (category == CategoryId.SOCIAL && isAllowedMessageApp(bundle, allSocial)))

    fun shouldFetchAttributes(
        event: NotificationEvent,
        callsEnabled: Boolean = true,
        messagesEnabled: Boolean = true
    ): Boolean {
        if (event.eventId == EventId.REMOVED) return false
        return when {
            event.categoryId.isCallCategory -> callsEnabled
            event.categoryId in messageCategories -> messagesEnabled
            else -> false
        }
    }

    /**
     * Second-stage filter using the fetched app identifier.
     */
    fun isAllowedMessageApp(
        appIdentifier: String,
        allowAllSocialApps: Boolean,
        allowedApps: Set<String> = DEFAULT_MESSAGING_APPS
    ): Boolean {
        if (allowAllSocialApps) return true
        return appIdentifier in allowedApps
    }
}

/**
 * Reassembles multi-fragment ANCS Data Source notifications into complete [AncsProtocol.NotificationAttributes].
 *
 * Responses to GetNotificationAttributes are streamed across multiple BLE notifications whenever
 * the serialized attributes exceed the negotiated ATT MTU. Call [beginRequest] before writing to
 * the Control Point, then feed every Data Source packet into [appendFragment].
 */
class AncsDataSourceAssembler {
    private var buffer = ByteArrayOutputStream()
    private var expectedCount = 0
    private var activeUid: Long? = null

    fun beginRequest(notificationUid: Long, attributeCount: Int) {
        buffer.reset()
        activeUid = notificationUid
        expectedCount = attributeCount
    }

    fun reset() {
        buffer.reset()
        activeUid = null
        expectedCount = 0
    }

    /**
     * Appends a raw GATT Data Source notification fragment.
     * Returns the parsed [AncsProtocol.NotificationAttributes] once all expected attribute tuples
     * have arrived, or `null` if more fragments are still needed.
     */
    fun appendFragment(fragment: ByteArray): AncsProtocol.NotificationAttributes? {
        if (fragment.isEmpty()) return null
        buffer.write(fragment)
        val data = buffer.toByteArray()

        // Need at least 1 byte commandId + 4 bytes UID
        if (data.size < 5) return null
        if (data[0] != 0x00.toByte()) {
            // Unexpected response command ID; clear buffer to resynchronize.
            reset()
            return null
        }

        val uid = ByteBuffer.wrap(data, 1, 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .int.toLong() and 0xFFFFFFFFL

        if (activeUid != null && uid != activeUid) {
            buffer.reset()
            return null
        }

        val targetAttrCount = if (expectedCount > 0) {
            expectedCount
        } else {
            AncsProtocol.DEFAULT_REQUESTED_ATTRIBUTES.size
        }

        var cursor = 5
        val values = mutableMapOf<AncsProtocol.AttributeId, String>()
        var parsedCount = 0

        while (parsedCount < targetAttrCount) {
            // Need 1 byte attrId + 2 bytes uint16 LE length
            if (cursor + 3 > data.size) return null
            val attrId = AncsProtocol.AttributeId.fromByte(data[cursor])
            val length = ((data[cursor + 1].toInt() and 0xFF) or
                ((data[cursor + 2].toInt() and 0xFF) shl 8))
            cursor += 3

            if (cursor + length > data.size) return null
            val text = String(data, cursor, length, StandardCharsets.UTF_8)
            cursor += length

            if (attrId != null) {
                values[attrId] = text
            }
            parsedCount++
        }

        reset()
        return AncsProtocol.NotificationAttributes(
            notificationUid = uid,
            appIdentifier = values[AncsProtocol.AttributeId.APP_IDENTIFIER].orEmpty(),
            title = values[AncsProtocol.AttributeId.TITLE].orEmpty(),
            subtitle = values[AncsProtocol.AttributeId.SUBTITLE].orEmpty(),
            message = values[AncsProtocol.AttributeId.MESSAGE].orEmpty(),
            date = values[AncsProtocol.AttributeId.DATE].orEmpty(),
            positiveActionLabel = values[AncsProtocol.AttributeId.POSITIVE_ACTION_LABEL].orEmpty(),
            negativeActionLabel = values[AncsProtocol.AttributeId.NEGATIVE_ACTION_LABEL].orEmpty()
        )
    }
}
