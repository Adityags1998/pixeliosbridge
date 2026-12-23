package com.pixelbridge.wear.ble

import java.util.UUID

/**
 * Shared GATT UUID constants matching protocol/ble-protocol.md and iOS BridgeUuids.swift.
 */
object BridgeUuids {
    val AMS_SERVICE = UUID.fromString("89D3502B-0F36-433A-8EF4-C502AD55F8DC")
    val AMS_REMOTE = UUID.fromString("9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2")
    // Standard Client Characteristic Configuration Descriptor (CCCD)
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Generic Attribute Service (0x1801) & Service Changed (0x2A05)
    // ANCS spec requires watching Service Changed so iOS ANCS re-publication triggers rediscovery.
    val GENERIC_ATTRIBUTE_SERVICE: UUID = UUID.fromString("00001801-0000-1000-8000-00805f9b34fb")
    val SERVICE_CHANGED_CHAR: UUID = UUID.fromString("00002a05-0000-1000-8000-00805f9b34fb")

    // Apple Notification Center Service (ANCS) — hosted natively by iOS once encrypted/bonded
    val ANCS_SERVICE: UUID = UUID.fromString("7905F431-B5CE-4E99-A40F-4B1E122D00D0")
    val ANCS_NOTIFICATION_SOURCE: UUID = UUID.fromString("9FBF120D-6301-42D9-8C58-25E699A21DBD")
    val ANCS_CONTROL_POINT: UUID = UUID.fromString("69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9")
    val ANCS_DATA_SOURCE: UUID = UUID.fromString("22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB")

    // PixelBridge custom control service — hosted by the iOS companion app
    val BRIDGE_SERVICE: UUID = UUID.fromString("A8F00001-6E2B-4C9A-9D4E-51B7C3010001")
    val BRIDGE_CONTROL_CHAR: UUID = UUID.fromString("A8F00002-6E2B-4C9A-9D4E-51B7C3010001")
    val BRIDGE_CAPABILITIES_CHAR: UUID = UUID.fromString("A8F00003-6E2B-4C9A-9D4E-51B7C3010001")
    val BRIDGE_BOND_TRIGGER_CHAR: UUID = UUID.fromString("A8F00004-6E2B-4C9A-9D4E-51B7C3010001")
}
