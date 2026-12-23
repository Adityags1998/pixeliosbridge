package com.pixelbridge.wear

import com.pixelbridge.wear.ble.AncsDataSourceAssembler
import com.pixelbridge.wear.ble.AncsProtocol
import com.pixelbridge.wear.ble.BridgeFrameCodec
import com.pixelbridge.wear.ble.ReconnectBackoff
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class AncsProtocolTest {

    @Test fun companionPreferencesAndTestAlerts() {
        val flags = BridgeFrameCodec.parseCapabilities(byteArrayOf(1, 18, 0, 0, 0))!!
        assertTrue(flags.messagesEnabled)
        assertFalse(flags.callsEnabled)
        assertTrue(AncsProtocol.acceptsMessage(AncsProtocol.CategoryId.OTHER, "com.pixelbridge.ios", false))
        assertFalse(AncsProtocol.acceptsMessage(AncsProtocol.CategoryId.OTHER, "com.example", true))
    }

    @Test fun rejectsTrailingFrameData() {
        val valid = BridgeFrameCodec.encode(BridgeFrameCodec.Opcode.CONFIG_UPDATE, 0, byteArrayOf(1,3,0,0,0))
        assertNotNull(BridgeFrameCodec.decode(valid))
        assertNull(BridgeFrameCodec.decode(valid + byteArrayOf(0)))
    }

    @Test fun outlookCategoryRouting() {
        for (category in listOf(AncsProtocol.CategoryId.EMAIL, AncsProtocol.CategoryId.SCHEDULE,
            AncsProtocol.CategoryId.OTHER, AncsProtocol.CategoryId.BUSINESS_AND_FINANCE, AncsProtocol.CategoryId.SOCIAL)) {
            val event = AncsProtocol.NotificationEvent(AncsProtocol.EventId.ADDED, 0, category, 1, 4L)
            assertTrue(AncsProtocol.shouldFetchAttributes(event))
            assertFalse(AncsProtocol.shouldFetchAttributes(event, messagesEnabled = false))
            assertTrue(AncsProtocol.acceptsMessage(category, "com.microsoft.Office.Outlook", false))
            if (category != AncsProtocol.CategoryId.SOCIAL)
                assertFalse(AncsProtocol.acceptsMessage(category, "other.mail", true))
        }
    }

    @Test fun fitnessWireFormat() {
        val payload = BridgeFrameCodec.fitnessPayload(1700000000L, 1234, -1)
        val frame = BridgeFrameCodec.encode(BridgeFrameCodec.Opcode.HEALTH_SYNC, 1, payload)
        assertArrayEquals(byteArrayOf(1,48,1,0,12,0,-15,83,101,-46,4,0,0,-1,-1,-1,-1), frame)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyFitnessRejected() { BridgeFrameCodec.fitnessPayload(1, -1, -1) }

    @Test
    fun parseNotificationSource_incomingCallWithActions() {
        val packet = byteArrayOf(
            0x00, // EventID: Added
            0x1A, // Flags: Important (0x02) | Positive (0x08) | Negative (0x10)
            0x01, // CategoryID: IncomingCall
            0x01, // CategoryCount: 1
            0x34, 0x12, 0x00, 0x00 // NotificationUID: 0x00001234 LE
        )
        val event = AncsProtocol.parseNotificationSource(packet)
        assertNotNull(event)
        assertEquals(AncsProtocol.EventId.ADDED, event!!.eventId)
        assertEquals(AncsProtocol.CategoryId.INCOMING_CALL, event.categoryId)
        assertEquals(0x1234L, event.notificationUid)
        assertTrue(event.isImportant)
        assertTrue(event.hasPositiveAction)
        assertTrue(event.hasNegativeAction)
        assertFalse(event.isSilent)
        assertTrue(AncsProtocol.shouldFetchAttributes(event))
    }

    @Test
    fun shouldFetchAttributes_filtersOutNonCallsAndMessagesInV1() {
        val newsEvent = AncsProtocol.NotificationEvent(
            eventId = AncsProtocol.EventId.ADDED,
            flags = 0,
            categoryId = AncsProtocol.CategoryId.NEWS,
            categoryCount = 1,
            notificationUid = 10L
        )
        assertFalse(AncsProtocol.shouldFetchAttributes(newsEvent))

        val socialEvent = newsEvent.copy(categoryId = AncsProtocol.CategoryId.SOCIAL)
        assertTrue(AncsProtocol.shouldFetchAttributes(socialEvent, callsEnabled = false, messagesEnabled = true))
        assertFalse(AncsProtocol.shouldFetchAttributes(socialEvent, callsEnabled = true, messagesEnabled = false))

        val removedCall = newsEvent.copy(
            eventId = AncsProtocol.EventId.REMOVED,
            categoryId = AncsProtocol.CategoryId.INCOMING_CALL
        )
        assertFalse(AncsProtocol.shouldFetchAttributes(removedCall))
    }

    @Test
    fun buildPerformActionCommand_encodesLittleEndianUid() {
        val cmd = AncsProtocol.buildPerformActionCommand(0x01020304L, AncsProtocol.ActionId.POSITIVE)
        assertArrayEquals(byteArrayOf(0x02, 0x04, 0x03, 0x02, 0x01, 0x00), cmd)

        val decline = AncsProtocol.buildPerformActionCommand(42L, AncsProtocol.ActionId.NEGATIVE)
        assertArrayEquals(byteArrayOf(0x02, 42, 0x00, 0x00, 0x00, 0x01), decline)
    }

    @Test
    fun buildGetNotificationAttributesCommand_respectsMaxLengthRules() {
        val cmd = AncsProtocol.buildGetNotificationAttributesCommand(
            notificationUid = 7L,
            attributes = listOf(
                AncsProtocol.AttributeId.APP_IDENTIFIER to 0, // no max length
                AncsProtocol.AttributeId.TITLE to 64          // 2-byte LE max length
            )
        )
        assertArrayEquals(
            byteArrayOf(
                0x00,                   // CommandIDGetNotificationAttributes
                0x07, 0x00, 0x00, 0x00, // UID = 7 LE
                0x00,                   // AppIdentifier (no len bytes)
                0x01, 0x40, 0x00        // Title, maxLen = 64 LE
            ),
            cmd
        )
    }

    @Test
    fun dataSourceAssembler_reassemblesSplitMtuFragments() {
        val uid = 99L
        val full = buildDataSourceResponse(
            uid = uid,
            entries = listOf(
                AncsProtocol.AttributeId.APP_IDENTIFIER to "com.apple.MobileSMS",
                AncsProtocol.AttributeId.TITLE to "Maya",
                AncsProtocol.AttributeId.MESSAGE to "Hey! Calling you in 5 minutes — ready?"
            )
        )

        val assembler = AncsDataSourceAssembler()
        assembler.beginRequest(uid, attributeCount = 3)

        // Split aggressively into 20-byte ATT MTU chunks
        var result: AncsProtocol.NotificationAttributes? = null
        var offset = 0
        while (offset < full.size) {
            val end = minOf(offset + 20, full.size)
            val chunk = full.copyOfRange(offset, end)
            result = assembler.appendFragment(chunk)
            if (end < full.size) {
                assertNull("Should not complete before final fragment", result)
            }
            offset = end
        }

        assertNotNull(result)
        assertEquals(uid, result!!.notificationUid)
        assertEquals("com.apple.MobileSMS", result.appIdentifier)
        assertEquals("Maya", result.title)
        assertEquals("Hey! Calling you in 5 minutes — ready?", result.message)
    }

    @Test
    fun bridgeFrameCodec_roundTripsPingAndPong() {
        val pingBytes = BridgeFrameCodec.encodePing(sequence = 0x1234, watchBatteryPercent = 82)
        val decoded = BridgeFrameCodec.decode(pingBytes)
        assertNotNull(decoded)
        assertEquals(BridgeFrameCodec.PROTOCOL_VERSION, decoded!!.version)
        assertEquals(BridgeFrameCodec.Opcode.PING, decoded.opcode)
        assertEquals(0x1234, decoded.sequence)
        assertEquals(82, decoded.payload[0].toInt() and 0xFF)

        val pongFrame = BridgeFrameCodec.encode(
            BridgeFrameCodec.Opcode.PONG,
            sequence = 0x1234,
            payload = byteArrayOf(67, 1) // 67% charging
        )
        val decodedPong = BridgeFrameCodec.decode(pongFrame)
        val pong = BridgeFrameCodec.parsePong(decodedPong!!.payload)
        assertEquals(67, pong?.phoneBatteryPercent)
        assertEquals(true, pong?.isCharging)
    }

    @Test
    fun reconnectBackoff_growsExponentiallyAndCaps() {
        val backoff = ReconnectBackoff(initialDelayMs = 2_000L, maxDelayMs = 30_000L)
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(8_000L, backoff.nextDelayMs())
        assertEquals(16_000L, backoff.nextDelayMs())
        assertEquals(30_000L, backoff.nextDelayMs())
        assertEquals(30_000L, backoff.nextDelayMs())
        backoff.reset()
        assertEquals(2_000L, backoff.nextDelayMs())
    }

    private fun buildDataSourceResponse(
        uid: Long,
        entries: List<Pair<AncsProtocol.AttributeId, String>>
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00) // CommandIDGetNotificationAttributes
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(uid.toInt()).array())
        for ((attr, text) in entries) {
            val raw = text.toByteArray(StandardCharsets.UTF_8)
            out.write(attr.value)
            out.write(raw.size and 0xFF)
            out.write((raw.size shr 8) and 0xFF)
            out.write(raw)
        }
        return out.toByteArray()
    }
}
