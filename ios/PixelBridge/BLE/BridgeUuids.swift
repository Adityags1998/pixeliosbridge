import CoreBluetooth

/// Shared GATT UUIDs matching `protocol/ble-protocol.md` and Wear OS `BridgeUuids.kt`.
enum BridgeUuids {
    static let restoreIdentifier = "com.pixelbridge.ios.peripheral.restore"

    static let service = CBUUID(string: "A8F00001-6E2B-4C9A-9D4E-51B7C3010001")
    static let controlCharacteristic = CBUUID(string: "A8F00002-6E2B-4C9A-9D4E-51B7C3010001")
    static let capabilitiesCharacteristic = CBUUID(string: "A8F00003-6E2B-4C9A-9D4E-51B7C3010001")
    static let bondTriggerCharacteristic = CBUUID(string: "A8F00004-6E2B-4C9A-9D4E-51B7C3010001")
}
