package com.pixelbridge.wear.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Framed binary protocol for the custom PixelBridge Control Characteristic (A8F00002-...).
 * Format: [version:1][opcode:1][sequence:2 LE][length:1][payload:N]
 */
object BridgeFrameCodec {
    const val PROTOCOL_VERSION: Int = 0x01
    const val MAX_PAYLOAD_LENGTH: Int = 240

    object Opcode {
        const val PING: Int = 0x01
        const val PONG: Int = 0x02
        const val CONFIG_UPDATE: Int = 0x10
        // Reserved expansion opcodes (protocol/ble-protocol.md)
        const val QUICK_REPLY: Int = 0x20
        const val HEALTH_SYNC: Int = 0x30
        const val MEDIA_CONTROL: Int = 0x40
        const val CAMERA_SHUTTER: Int = 0x50
    }

    object FeatureFlag {
        const val CALLS: Int = 1 shl 0
        const val MESSAGES: Int = 1 shl 1
        const val ALL_NOTIFICATIONS: Int = 1 shl 2
        const val QUICK_REPLIES: Int = 1 shl 3
        const val HEALTH_SYNC: Int = 1 shl 4
        const val MEDIA_CONTROLS: Int = 1 shl 5
    }

    data class Frame(
        val version: Int,
        val opcode: Int,
        val sequence: Int,
        val payload: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Frame) return false
            return version == other.version &&
                opcode == other.opcode &&
                sequence == other.sequence &&
                payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = version
            result = 31 * result + opcode
            result = 31 * result + sequence
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    data class Capabilities(
        val version: Int,
        val featureMask: Int
    ) {
        val callsEnabled: Boolean get() = (featureMask and FeatureFlag.CALLS) != 0
        val messagesEnabled: Boolean get() = (featureMask and FeatureFlag.MESSAGES) != 0
    }

    data class PongPayload(
        val phoneBatteryPercent: Int?, // null if unknown (0xFF)
        val isCharging: Boolean
    )

    fun encode(opcode: Int, sequence: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= MAX_PAYLOAD_LENGTH) { "Payload exceeds $MAX_PAYLOAD_LENGTH bytes" }
        val buf = ByteBuffer.allocate(5 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PROTOCOL_VERSION.toByte())
        buf.put(opcode.toByte())
        buf.putShort((sequence and 0xFFFF).toShort())
        buf.put(payload.size.toByte())
        buf.put(payload)
        return buf.array()
    }

    fun decode(bytes: ByteArray): Frame? {
        if (bytes.size < 5) return null
        val version = bytes[0].toInt() and 0xFF
        val opcode = bytes[1].toInt() and 0xFF
        val sequence = (bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)
        val length = bytes[4].toInt() and 0xFF
        if (length > MAX_PAYLOAD_LENGTH || bytes.size != 5 + length) return null
        val payload = bytes.copyOfRange(5, 5 + length)
        return Frame(version, opcode, sequence, payload)
    }

    fun fitnessPayload(epochSeconds: Long, steps: Int, metres: Int): ByteArray {
        require(epochSeconds in 1..0xffffffffL && steps >= -1 && metres >= -1 && (steps >= 0 || metres >= 0))
        return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(epochSeconds.toInt()).putInt(steps).putInt(metres).array()
    }

    fun encodePing(sequence: Int, watchBatteryPercent: Int?): ByteArray {
        val batteryByte = (watchBatteryPercent?.coerceIn(0, 100) ?: 0xFF).toByte()
        return encode(Opcode.PING, sequence, byteArrayOf(batteryByte))
    }

    fun parsePong(payload: ByteArray): PongPayload? {
        if (payload.isEmpty()) return null
        val rawBat = payload[0].toInt() and 0xFF
        val bat = if (rawBat in 0..100) rawBat else null
        val charging = payload.size >= 2 && (payload[1].toInt() and 0x01) != 0
        return PongPayload(bat, charging)
    }

    fun parseCapabilities(bytes: ByteArray): Capabilities? {
        if (bytes.size < 5) return null
        val version = bytes[0].toInt() and 0xFF
        val mask = ByteBuffer.wrap(bytes, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return Capabilities(version, mask)
    }
}
