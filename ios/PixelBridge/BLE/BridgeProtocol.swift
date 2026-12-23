import Foundation

/// Binary frame codec matching Wear OS `BridgeFrameCodec.kt` and `protocol/ble-protocol.md`.
/// Frame format: [version:1][opcode:1][sequence:2 LE][length:1][payload:N]
enum BridgeProtocol {
    static let version: UInt8 = 0x01

    enum Opcode: UInt8 {
        case ping = 0x01
        case pong = 0x02
        case configUpdate = 0x10
        // Reserved slots for future expansion
        case quickReply = 0x20
        case healthSync = 0x30
        case mediaControl = 0x40
        case cameraShutter = 0x50
    }

    struct FeatureFlags: OptionSet {
        let rawValue: UInt32

        static let calls = FeatureFlags(rawValue: 1 << 0)
        static let messages = FeatureFlags(rawValue: 1 << 1)
        // Reserved bits for future releases
        static let allNotifications = FeatureFlags(rawValue: 1 << 2)
        static let quickReplies = FeatureFlags(rawValue: 1 << 3)
        static let healthSync = FeatureFlags(rawValue: 1 << 4)
        static let mediaControls = FeatureFlags(rawValue: 1 << 5)
    }

    struct Frame: Equatable {
        let version: UInt8
        let opcode: UInt8
        let sequence: UInt16
        let payload: Data
    }

    static func encode(opcode: Opcode, sequence: UInt16, payload: Data = Data()) -> Data {
        var data = Data(capacity: 5 + payload.count)
        data.append(version)
        data.append(opcode.rawValue)
        var seqLE = sequence.littleEndian
        withUnsafeBytes(of: &seqLE) { data.append(contentsOf: $0) }
        data.append(UInt8(min(payload.count, 240)))
        data.append(payload.prefix(240))
        return data
    }

    static func decode(_ data: Data) -> Frame? {
        guard data.count >= 5 else { return nil }
        let bytes = [UInt8](data)
        let version = bytes[0]
        let opcode = bytes[1]
        let sequence = UInt16(bytes[2]) | (UInt16(bytes[3]) << 8)
        let length = Int(bytes[4])
        guard version == Self.version, length <= 240, bytes.count == 5 + length else { return nil }
        let payload = Data(bytes[5..<(5 + length)])
        return Frame(version: version, opcode: opcode, sequence: sequence, payload: payload)
    }

    static func encodePong(sequence: UInt16, batteryPercent: Int?, isCharging: Bool, flags: FeatureFlags? = nil) -> Data {
        let batByte: UInt8
        if let pct = batteryPercent, (0...100).contains(pct) {
            batByte = UInt8(pct)
        } else {
            batByte = 0xFF
        }
        let flagsByte: UInt8 = isCharging ? 0x01 : 0x00
        var payload = Data([batByte, flagsByte])
        if let flags = flags { payload.append(encodeCapabilities(flags: flags)) }
        return encode(opcode: .pong, sequence: sequence, payload: payload)
    }

    static func encodeCapabilities(flags: FeatureFlags) -> Data {
        var data = Data(capacity: 5)
        data.append(version)
        var maskLE = flags.rawValue.littleEndian
        withUnsafeBytes(of: &maskLE) { data.append(contentsOf: $0) }
        return data
    }
}
